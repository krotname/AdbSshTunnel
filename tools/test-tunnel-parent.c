#ifndef _GNU_SOURCE
#define _GNU_SOURCE
#endif
#define _POSIX_C_SOURCE 200809L
#include "tunnel-vpn.h"
#include "tunnel-parent.h"
#include "tunnel-target.h"
#include <sys/inotify.h>
#include <assert.h>
#include <errno.h>
#include <poll.h>
#include <stdio.h>
#include <stdlib.h>
#include <sys/wait.h>
#include <time.h>

static time_t elapsed;
static int test_clock(clockid_t id, struct timespec *now) {
    assert(id == CLOCK_BOOTTIME);
    *now = (struct timespec){ .tv_sec = elapsed };
    return 0;
}
#define clock_gettime test_clock
#include "tunnel-forward.h"
#undef clock_gettime
#define TUNNEL_PORT_TEST
/* Exercise the daemon hook with real listening sockets on the host. Only
 * substitute Android selection and the NIC addresses, never socket identity. */
#include <stdint.h>
static int selected_fd = -1, selections, bind_calls, selection_error, bind_error;
static uint64_t selected_handle;
static int android_setsocknetwork(uint64_t network, int fd) {
    struct sockaddr_in local;
    socklen_t length = sizeof(local);
    assert(getsockname(fd, (struct sockaddr *)&local, &length) == 0 && !local.sin_port);
    ++selections;
    selected_fd = fd;
    selected_handle = network;
    if (!selection_error) return 0;
    errno = selection_error;
    return -1;
}

struct test_address {
    int fd;
    struct sockaddr_storage address;
    socklen_t length;
};
static struct test_address simulated[4];
static int simulated_count;

static int test_listener_bind(int fd, const struct sockaddr *sa, socklen_t length) {
    ++bind_calls;
    if (bind_error) {
        errno = bind_error;
        return -1;
    }
    assert(simulated_count < 4);
    struct test_address *result = &simulated[simulated_count++];
    result->fd = fd;
    result->length = length;
    memcpy(&result->address, sa, length);
    struct sockaddr_in local = {.sin_family = AF_INET, .sin_addr.s_addr = htonl(INADDR_LOOPBACK)};
    return bind(fd, (struct sockaddr *)&local, sizeof(local));
}

static int test_listener_name(int fd, struct sockaddr *address, socklen_t *length) {
    for (int i = 0; i < simulated_count; ++i) {
        if (simulated[i].fd != fd) continue;
        assert(*length >= simulated[i].length);
        *length = simulated[i].length;
        memcpy(address, &simulated[i].address, *length);
        return 0;
    }
    return getsockname(fd, address, length);
}

#define bind test_listener_bind
#define getsockname test_listener_name
#include "../app/src/main/cpp/tunnel-physical.c"
#undef getsockname
#undef bind
#include "../app/src/main/cpp/tunnel-server.c"
#undef TUNNEL_PORT_TEST

static int report_fd;

static void check_signal(int watcher, int expected) {
    struct inotify_event event;
    ssize_t n = read(watcher, &event, sizeof(event));
    if (expected) assert(n == sizeof(event) && event.mask == IN_OPEN);
    else assert(n == -1 && errno == EAGAIN);
}

static void check_forward_lifetime(void) {
    char path[] = "/tmp/adb-forward-XXXXXX";
    int fd = mkstemp(path);
    assert(fd >= 0 && setenv("ADB_FORWARD_MARKER", path, 1) == 0);
    int watcher = inotify_init1(IN_CLOEXEC | IN_NONBLOCK);
    assert(watcher >= 0 && inotify_add_watch(watcher, path, IN_OPEN) >= 0);
    adb_forward_data(0, 512); /* control only */
    adb_forward_data(1, 0);
    check_signal(watcher, 0);
    int ready[2];
    assert(pipe(ready) == 0);
    pid_t workers[2];
    for (int i = 0; i < 2; ++i) {
        workers[i] = fork();
        assert(workers[i] >= 0);
        if (workers[i] == 0) {
            close(fd);
            adb_forward_data(1, 1);
            assert(write(ready[1], "R", 1) == 1);
            for (;;) pause();
        }
        struct pollfd p = { .fd = ready[0], .events = POLLIN };
        char response;
        assert(poll(&p, 1, 3000) == 1 && read(ready[0], &response, 1) == 1);
        check_signal(watcher, 1);
    }
    /* Idle workers cause no further events, including across a crash. */
    for (int i = 0; i < 2; ++i) {
        assert(kill(workers[i], i == 0 ? SIGTERM : SIGKILL) == 0);
        assert(waitpid(workers[i], NULL, 0) == workers[i]);
        check_signal(watcher, 0);
    }
    adb_forward_data(1, 1024);
    check_signal(watcher, 1);
    for (int n = 0; n < 100000; ++n) adb_forward_data(1, 16384);
    check_signal(watcher, 0);
    ++elapsed;
    adb_forward_data(1, 42);
    check_signal(watcher, 1);
    elapsed += 3600;
    adb_forward_data(0, 128);
    check_signal(watcher, 0);
    adb_forward_data(1, 1);
    check_signal(watcher, 1);
    assert(lseek(fd, 0, SEEK_END) == 0);
    close(watcher);
    close(ready[0]);
    close(ready[1]);
    close(fd);
    assert(unlink(path) == 0);
    unsetenv("ADB_FORWARD_MARKER");
    puts("ADB payload, coalescing, idle, reactivation and worker exit passed");
}

static void report(pid_t pid) {
    if (write(report_fd, &pid, sizeof(pid)) != sizeof(pid)) _exit(2);
}

static void listener(pid_t parent) {
    adb_tunnel_bind_parent(parent);
    pid_t listener_pid = getpid();
    pid_t connection = fork();
    if (connection < 0) _exit(2);
    if (connection == 0) {
        adb_tunnel_bind_parent(listener_pid);
        report(getpid());
        for (;;) pause();
    }
    report(listener_pid);
    for (;;) pause();
}

static int reaped_after_kill(pid_t pid) {
    for (int attempt = 0; attempt < 100; ++attempt) {
        int status;
        pid_t result = waitpid(pid, &status, WNOHANG);
        if (result == pid) return WIFSIGNALED(status) && WTERMSIG(status) == SIGKILL;
        if (result < 0 && errno != ECHILD) return 0;
        struct timespec delay = {0, 10000000};
        nanosleep(&delay, NULL);
    }
    kill(pid, SIGKILL);
    waitpid(pid, NULL, 0);
    return 0;
}

static int check_tree(int kill_app) {
    int pipe_fds[2];
    if (pipe(pipe_fds) != 0) return 0;
    report_fd = pipe_fds[1];
    pid_t app_parent = getpid();
    pid_t app = fork();
    if (app < 0) return 0;
    if (app == 0) {
        close(pipe_fds[0]);
        adb_tunnel_bind_parent(app_parent);
        if (kill_app) {
            pid_t owner = getpid();
            pid_t server = fork();
            if (server < 0) _exit(2);
            if (server == 0) listener(owner);
            for (;;) pause();
        }
        listener(app_parent);
    }
    close(pipe_fds[1]);
    pid_t child_pids[2] = {0, 0};
    for (int i = 0; i < 2; ++i) {
        struct pollfd fd = {pipe_fds[0], POLLIN, 0};
        if (poll(&fd, 1, 3000) <= 0 ||
            read(pipe_fds[0], &child_pids[i], sizeof(pid_t)) != sizeof(pid_t)) {
            kill(app, SIGKILL);
            waitpid(app, NULL, 0);
            close(pipe_fds[0]);
            return 0;
        }
    }
    close(pipe_fds[0]);
    kill(app, SIGKILL);
    int ok = reaped_after_kill(app);
    for (int i = 0; i < 2; ++i) {
        if (child_pids[i] != app) ok = reaped_after_kill(child_pids[i]) && ok;
    }
    return ok;
}

static int check_targets(void) {
    /* T04: the guard runs before bind(), even on retry. */
    struct sockaddr_in v4 = { .sin_family = AF_INET, .sin_port = htons(19193) };
    const char *ip = "10.31.5.9";
    const struct sockaddr *sa = (const struct sockaddr *)&v4;
    assert(tunnel_vpn_role(sa, sizeof(v4), ip, "19193") < 0);
    v4.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
    assert(tunnel_vpn_role(sa, sizeof(v4), ip, "19193") == 0);
    assert(inet_pton(AF_INET, ip, &v4.sin_addr) == 1);
    assert(tunnel_vpn_role(sa, sizeof(v4), ip, "19193") == 1);
    assert(tunnel_vpn_role(sa, sizeof(v4), "10.31.5.10", "19193") < 0);
    assert(tunnel_vpn_role(sa, sizeof(v4), ip, "19191") < 0);
    v4.sin_family = AF_INET6;
    assert(tunnel_vpn_role(sa, sizeof(v4), ip, "19193") < 0);
    /* T04/T12: test the pre-bind gate with a real socket and no external listener. */
    v4.sin_family = AF_INET;
    int fd = socket(AF_INET, SOCK_STREAM, 0);
    assert(fd >= 0);
    assert(setenv("TUNNEL_VPN_IP", ip, 1) == 0);
    assert(setenv("TUNNEL_VPN_PORT", "19193", 1) == 0);
    assert(setenv("TUNNEL_VPN_DEVICE", "lo", 1) == 0);
    assert(setenv("TUNNEL_VPN_INDEX", "0", 1) == 0);
    assert(tunnel_listener_bind(fd, sa, sizeof(v4)) == -1 && errno == EACCES);
    v4.sin_addr.s_addr = htonl(INADDR_ANY);
    assert(tunnel_listener_bind(fd, sa, sizeof(v4)) == -1 && errno == EACCES);
    socklen_t length = sizeof(v4);
    assert(!getsockname(fd, (struct sockaddr *)&v4, &length) && !v4.sin_port);
    close(fd);
    unsetenv("TUNNEL_VPN_IP");
    unsetenv("TUNNEL_VPN_PORT");
    unsetenv("TUNNEL_VPN_DEVICE");
    unsetenv("TUNNEL_VPN_INDEX");
    /* T06/T15: status-only processes have no real ADB destination. */
    if (adb_tunnel_target("127.0.0.1", 9, 5555, "0") ||
        control_tunnel_target("127.0.0.1", 9, 19192, "19194") != 19194) return 3;
    if (adb_tunnel_target("127.0.0.1", 9, 5555, "40041") != 40041 ||
        adb_tunnel_target("127.0.0.1", 9, 5555, "40173") != 40173 ||
        adb_tunnel_target("127.0.0.1", 9, 5555, "5555") != 5555) return 3;
    const char *invalid[] = {NULL, "", "0", "65536", "999999", "22x", "-22", "+22", " 22", "22\n"};
    for (size_t i = 0; i < sizeof(invalid) / sizeof(invalid[0]); ++i)
        if (adb_tunnel_target("127.0.0.1", 9, 5555, invalid[i])) return 3;
    if (adb_tunnel_target("localhost", 9, 5555, "40041") ||
        adb_tunnel_target("127.0.0.1", 10, 5555, "40041") ||
        adb_tunnel_target("127.0.0.1", 9, 40041, "40041") ||
        adb_tunnel_target("127.0.0.2", 9, 5555, "40041") ||
        adb_tunnel_target("127.0.0.1", 9, 19192, "40041") ||
        adb_tunnel_target("127.0.0.1", 9, 19191, "40041")) return 3;
    if (control_tunnel_target("127.0.0.1", 9, 19192, "19192") != 19192 ||
        control_tunnel_target("127.0.0.1", 9, 19192, "19194") != 19194) return 3;
    for (size_t i = 0; i < sizeof(invalid) / sizeof(invalid[0]); ++i)
        if (control_tunnel_target("127.0.0.1", 9, 19192, invalid[i])) return 3;
    if (control_tunnel_target("localhost", 9, 19192, "19192") ||
        control_tunnel_target("127.0.0.1", 10, 19192, "19192") ||
        control_tunnel_target("127.0.0.2", 9, 19192, "19192") ||
        control_tunnel_target("127.0.0.1", 9, 5555, "19192") ||
        control_tunnel_target("127.0.0.1", 9, 19191, "19192") ||
        control_tunnel_target("127.0.0.1", 9, 19192, "65536")) return 3;
    return 0;
}

static void check_launch_ports(void) {
    assert(unsetenv("TUNNEL_VPN_IP") == 0);
    assert(unsetenv("TUNNEL_STATUS_ONLY") == 0);
    assert(!tunnel_configure_ports("0", "19192"));
    const char *bad_flags[] = {"", "0", "01", "1 ", "true", "guest"};
    for (size_t i = 0; i < sizeof(bad_flags) / sizeof(bad_flags[0]); ++i) {
        assert(setenv("TUNNEL_STATUS_ONLY", bad_flags[i], 1) == 0);
        assert(!tunnel_configure_ports("0", "19192"));
    }

    assert(setenv("TUNNEL_STATUS_ONLY", "1", 1) == 0);
    const char *bad_adb[] = {"", "00", "+0", " 0", "0x", "5555", "41000"};
    for (size_t i = 0; i < sizeof(bad_adb) / sizeof(bad_adb[0]); ++i)
        assert(!tunnel_configure_ports(bad_adb[i], "19192"));
    const char *bad_api[] = {"", "0", "5555", "8055", "19191", "19192x", "65536"};
    for (size_t i = 0; i < sizeof(bad_api) / sizeof(bad_api[0]); ++i)
        assert(!tunnel_configure_ports("0", bad_api[i]));

    /* Replace stale destinations and exercise both stages of the Dropbear mapping. */
    assert(setenv("ADB_TUNNEL_PORT", "41000", 1) == 0);
    const char *apis[] = {"19192", "19194"};
    for (size_t i = 0; i < sizeof(apis) / sizeof(apis[0]); ++i) {
        assert(tunnel_configure_ports("0", apis[i]));
        assert(strcmp(getenv("ADB_TUNNEL_PORT"), "0") == 0);
        assert(strcmp(getenv("CONTROL_TUNNEL_PORT"), apis[i]) == 0);
        for (unsigned int requested = 0; requested <= 65535; ++requested) {
            unsigned int port = adb_tunnel_target("127.0.0.1", 9, requested, getenv("ADB_TUNNEL_PORT"));
            assert(port == 0);
            port = control_tunnel_target("127.0.0.1", 9, requested, getenv("CONTROL_TUNNEL_PORT"));
            assert(port == (requested == 19192 ? (i == 0 ? 19192u : 19194u) : 0u));
        }
    }

    assert(unsetenv("TUNNEL_STATUS_ONLY") == 0);
    assert(!tunnel_configure_ports("0", "19192"));
    assert(tunnel_configure_ports("41000", "19192"));
    assert(adb_tunnel_target("127.0.0.1", 9, 5555, getenv("ADB_TUNNEL_PORT")) == 41000);
    assert(setenv("TUNNEL_VPN_IP", "10.0.0.5", 1) == 0);
    assert(tunnel_configure_ports("0", "19194"));
    assert(!tunnel_configure_ports("0", "0"));
    assert(tunnel_configure_ports("41000", "19194"));
    assert(unsetenv("TUNNEL_VPN_IP") == 0);
    assert(unsetenv("ADB_TUNNEL_PORT") == 0);
    assert(unsetenv("CONTROL_TUNNEL_PORT") == 0);
}

static void expect_physical_receipt(const int *sockets, int count, int expected_exit) {
    pid_t child = fork();
    assert(child >= 0);
    if (!child) {
        tunnel_verify_listeners(sockets, count);
        _exit(0);
    }
    int status;
    assert(waitpid(child, &status, 0) == child);
    assert(WIFEXITED(status) && WEXITSTATUS(status) == expected_exit);
}

static void expect_record(int fd, const char *record) {
    char bytes[3];
    assert(pread(fd, bytes, sizeof(bytes), 0) == (ssize_t)strlen(record));
    assert(memcmp(bytes, record, strlen(record)) == 0);
}

static void expect_bad_listeners(int receipt, const int *sockets, int count) {
    expect_physical_receipt(sockets, count, 125);
    expect_record(receipt, "!F");
    assert(ftruncate(receipt, 0) == 0);
}

/* Exercise startup with a valid parent and ports, but no Wi-Fi handle. */
static void check_bad_plan(int receipt) {
    pid_t child = fork();
    assert(child >= 0);
    if (!child) {
        char parent[32];
        snprintf(parent, sizeof(parent), "%ld", (long)getppid());
        char *args[] = {"server", parent, "lib", "config", "home", "41000", "19192",
                        "sshd", "-p", "127.0.0.1:19191", "-p", "192.0.2.5:19191"};
        assert(unsetenv("TUNNEL_WIFI_HANDLES") == 0);
        _exit(tunnel_configure_server((int)(sizeof(args) / sizeof(*args)), args) ? 1 : 0);
    }
    int status;
    assert(waitpid(child, &status, 0) == child);
    assert(WIFEXITED(status) && WEXITSTATUS(status) == 0);
    expect_record(receipt, "!C");
    assert(ftruncate(receipt, 0) == 0);
}

static void check_receipt_safety(int receipt, const char *path) {
    char alias[PATH_MAX];
    int len = snprintf(alias, sizeof(alias), "%s.alias", path);
    assert(len > 0 && (size_t)len < sizeof(alias));
    assert(symlink(path, alias) == 0);
    assert(!tunnel_write_receipt(alias, '1'));
    assert(unlink(alias) == 0 && link(path, alias) == 0);
    assert(!tunnel_write_receipt(path, 'P'));
    assert(unlink(alias) == 0);
    assert(fchmod(receipt, 0620) == 0);
    assert(!tunnel_write_receipt(path, '1'));
    assert(fchmod(receipt, 0600) == 0);
    assert(flock(receipt, LOCK_EX | LOCK_NB) == 0);
    assert(!tunnel_write_receipt(path, 'N'));
    assert(flock(receipt, LOCK_UN) == 0);
    expect_record(receipt, "");

    assert(setenv("TUNNEL_VPN_IP", "10.0.0.5", 1) == 0);
    assert(!tunnel_configure_server(0, NULL));
    expect_record(receipt, "");
    assert(unsetenv("TUNNEL_VPN_IP") == 0);
    assert(!tunnel_configure_server(0, NULL));
    expect_record(receipt, "!C");
    assert(!tunnel_write_receipt(path, '1'));
    expect_record(receipt, "!C");
    assert(ftruncate(receipt, 0) == 0);
}

static void check_binding_errors(int receipt, char **args, int fd, const struct sockaddr_in *v4) {
    const struct { int selection, binding; const char *record; } cases[] = {
        {EPERM, 0, "!P"}, {EACCES, 0, "!P"}, {ENONET, 0, "!N"}, {EINVAL, 0, "!N"},
        {0, EADDRNOTAVAIL, "!A"}, {0, EADDRINUSE, "!B"}, {0, EACCES, "!F"}
    };
    const struct sockaddr *sa = (const struct sockaddr *)v4;
    for (size_t i = 0; i < sizeof(cases) / sizeof(*cases); ++i) {
        assert(tunnel_configure_listeners(8, args, "41000"));
        selections = bind_calls = 0;
        selection_error = cases[i].selection;
        bind_error = cases[i].binding;
        assert(tunnel_listener_bind(fd, sa, sizeof(*v4)) == -1);
        assert(errno == (selection_error ? selection_error : bind_error));
        expect_record(receipt, cases[i].record);
        selection_error = bind_error = 0;
        assert(tunnel_listener_bind(fd, sa, sizeof(*v4)) == -1);
        assert(selections == 1 && selected_handle == 1 && bind_calls == !cases[i].selection);
        expect_physical_receipt(NULL, 0, 125);
        expect_record(receipt, cases[i].record);
        assert(ftruncate(receipt, 0) == 0);
    }
    selections = bind_calls = 0;
}

static void check_physical_listeners(void) {
    char path[] = "/tmp/tunnel-ready-XXXXXX";
    int receipt = mkstemp(path);
    assert(receipt >= 0);
    char *args[] = {"sshd", "-e", "-p", "127.0.0.1:19191", "-p", "192.0.2.5:19191",
                    "-p", "[2001:db8::5]:19191"};
    assert(unsetenv("TUNNEL_PHYSICAL_READY") == 0);
    assert(tunnel_configure_listeners(4, args, "41000"));  /* isolated guest */
    assert(!tunnel_configure_listeners(4, args, "0"));
    assert(!tunnel_configure_listeners(8, args, "41000"));
    assert(setenv("TUNNEL_PHYSICAL_READY", path, 1) == 0);
    check_receipt_safety(receipt, path);
    check_bad_plan(receipt);
    assert(!tunnel_configure_listeners(4, args, "41000"));
    assert(!tunnel_configure_listeners(7, args, "0"));
    char *bad[] = {"sshd", "-p", "127.0.0.1:19191", "-p", "192.0.2.5:19191,127.0.0.1:19191"};
    assert(!tunnel_configure_listeners(5, bad, "41000"));
    assert(unsetenv("TUNNEL_WIFI_HANDLES") == 0);
    assert(!tunnel_configure_listeners(8, args, "41000"));
    const char *invalid[] = {"", "1", "1,2,3", ",1", "1,", "1,,2", "1,2,", "-1,2",
                             "+1,2", " 1,2", "0,00", "0,0x10", "1,18446744073709551616"};
    for (size_t i = 0; i < sizeof(invalid) / sizeof(*invalid); ++i) {
        assert(setenv("TUNNEL_WIFI_HANDLES", invalid[i], 1) == 0);
        assert(!tunnel_configure_listeners(8, args, "41000"));
    }
    char *duplicate[] = {"sshd", "-p", "[2001:db8::5]:19191", "-p", "127.0.0.1:19191",
                         "-p", "[2001:db8:0:0:0:0:0:5]:19191"};
    assert(setenv("TUNNEL_WIFI_HANDLES", "1,2", 1) == 0);
    assert(!tunnel_configure_listeners(7, duplicate, "41000"));

    int fd = socket(AF_INET, SOCK_STREAM, 0);
    struct sockaddr_in local = { .sin_family = AF_INET, .sin_port = htons(19191),
                                 .sin_addr.s_addr = htonl(INADDR_LOOPBACK) };
    struct sockaddr_in v4 = local;
    struct sockaddr_in6 v6 = { .sin6_family = AF_INET6, .sin6_port = htons(19191) };
    assert(fd >= 0 && inet_pton(AF_INET, "192.0.2.5", &v4.sin_addr) == 1);
    assert(inet_pton(AF_INET6, "2001:db8:0:0:0:0:0:5", &v6.sin6_addr) == 1);
    assert(unsetenv("TUNNEL_PHYSICAL_READY") == 0);
    assert(tunnel_listener_bind(fd, (struct sockaddr *)&v4, sizeof(v4)) == -1 && errno == EACCES);
    assert(setenv("TUNNEL_PHYSICAL_READY", path, 1) == 0);

    check_binding_errors(receipt, args, fd, &v4);
    assert(close(fd) == 0);

    /* Synthetic PAN has no Android network handle. Loopback can be anywhere. */
    char *pan[] = {"sshd", "-p", "192.0.2.5:19191", "-p", "127.0.0.1:19191"};
    assert(setenv("TUNNEL_WIFI_HANDLES", "0", 1) == 0);
    assert(tunnel_configure_listeners(5, pan, "41000"));
    fd = socket(AF_INET, SOCK_STREAM, 0);
    assert(fd >= 0 && tunnel_listener_bind(fd, (struct sockaddr *)&v4, sizeof(v4)) == 0);
    assert(selections == 0 && bind_calls == 1);
    int only[] = {fd, fd};
    expect_bad_listeners(receipt, only, 2);  /* bound, not listening */
    assert(listen(fd, 1) == 0);
    expect_bad_listeners(receipt, only, 1);
    assert(close(fd) == 0);

    /* Bind IPv6 first, loopback second, IPv4 last. Receipt order differs again. */
    assert(setenv("TUNNEL_WIFI_HANDLES", "4294967297,18446744073709551615", 1) == 0);
    assert(tunnel_configure_listeners(8, args, "41000"));
    assert(tunnel_configure_listeners(8, args, "0"));
    simulated_count = selections = bind_calls = 0;
    int sockets[4];
    for (int i = 0; i < 4; ++i) {
        sockets[i] = socket(AF_INET, SOCK_STREAM, 0);
        assert(sockets[i] >= 0);
    }
    v6.sin6_scope_id = 2;
    assert(tunnel_listener_bind(sockets[1], (struct sockaddr *)&v6, sizeof(v6)) == -1);
    expect_record(receipt, "!F");
    assert(ftruncate(receipt, 0) == 0);
    assert(tunnel_configure_listeners(8, args, "0"));
    v6.sin6_scope_id = 0;
    v4.sin_port = htons(19193);
    assert(tunnel_listener_bind(sockets[2], (struct sockaddr *)&v4, sizeof(v4)) == -1);
    expect_record(receipt, "!F");
    assert(ftruncate(receipt, 0) == 0);
    assert(tunnel_configure_listeners(8, args, "0"));
    v4.sin_port = htons(19191);
    assert(selections == 0 && bind_calls == 0);
    assert(tunnel_listener_bind(sockets[1], (struct sockaddr *)&v6, sizeof(v6)) == 0);
    assert(selections == 1 && selected_handle == UINT64_MAX && selected_fd == sockets[1]);
    assert(tunnel_listener_bind(sockets[0], (struct sockaddr *)&local, sizeof(local)) == 0);
    assert(selections == 1 && bind_calls == 2);
    assert(tunnel_listener_bind(sockets[2], (struct sockaddr *)&v4, sizeof(v4)) == 0);
    assert(selections == 2 && selected_handle == UINT64_C(4294967297) && selected_fd == sockets[2]);
    assert(test_listener_bind(sockets[3], (struct sockaddr *)&v4, sizeof(v4)) == 0);
    for (int i = 0; i < 4; ++i) assert(listen(sockets[i], 1) == 0);
    expect_bad_listeners(receipt, sockets, 2);  /* missing IPv4 */
    expect_bad_listeners(receipt, sockets, 4);  /* extra */
    int duplicate_fd[] = {sockets[0], sockets[1], sockets[1]};
    expect_bad_listeners(receipt, duplicate_fd, 3);
    int unselected[] = {sockets[0], sockets[1], sockets[3]};
    expect_bad_listeners(receipt, unselected, 3);  /* right address, wrong socket */
    ((struct sockaddr_in *)&simulated[2].address)->sin_port = htons(19193);
    expect_bad_listeners(receipt, sockets, 3);
    ((struct sockaddr_in *)&simulated[2].address)->sin_port = htons(19191);
    expect_record(receipt, "");
    expect_physical_receipt(sockets, 3, 0);
    expect_physical_receipt(sockets, 3, 125);  /* stale marker */
    expect_record(receipt, "1");
    assert(close(receipt) == 0 && unlink(path) == 0);
    expect_physical_receipt(sockets, 3, 125);  /* must not recreate it */
    for (int i = 0; i < 4; ++i) assert(close(sockets[i]) == 0);
    assert(unsetenv("TUNNEL_PHYSICAL_READY") == 0);
    assert(unsetenv("TUNNEL_WIFI_HANDLES") == 0);
}

int main(void) {
    check_launch_ports();
    check_physical_listeners();
    if (check_targets() != 0) return 3;
    check_forward_lifetime();
    if (prctl(PR_SET_CHILD_SUBREAPER, 1) != 0) return 2;
    if (!check_tree(0)) { fputs("Server stop left a connection alive\n", stderr); return 1; }
    if (!check_tree(1)) { fputs("App death left a server or connection alive\n", stderr); return 1; }
    pid_t child = fork();
    if (child < 0) return 2;
    if (child == 0) { adb_tunnel_bind_parent(getpid()); _exit(0); }
    int status;
    if (waitpid(child, &status, 0) != child || !WIFEXITED(status) || WEXITSTATUS(status) != 126) {
        fputs("Changed parent was accepted\n", stderr); return 1;
    }
    puts("Stable ADB and control targets, invalid destinations, server stop, app death and changed-parent checks passed");
    return 0;
}
