#define _POSIX_C_SOURCE 200809L
#include "tunnel-parent.h"
#include "tunnel-target.h"
#include "tunnel-forward.h"
#include <assert.h>
#include <errno.h>
#include <poll.h>
#include <stdio.h>
#include <stdlib.h>
#include <sys/wait.h>
#include <time.h>

static int report_fd;

static int forwarding(int fd) {
    struct flock lock = {0};
    lock.l_type = F_WRLCK;
    lock.l_whence = SEEK_SET;
    lock.l_len = 1;
    assert(fcntl(fd, F_GETLK, &lock) == 0);
    return lock.l_type == F_RDLCK;
}

static void check_forward_lifetime(void) {
    char path[] = "/tmp/adb-forward-XXXXXX";
    int fd = mkstemp(path);
    assert(fd >= 0 && setenv("ADB_FORWARD_MARKER", path, 1) == 0);
    assert(!forwarding(fd));
    int ready[2];
    assert(pipe(ready) == 0);
    pid_t workers[2];
    for (int i = 0; i < 2; ++i) {
        workers[i] = fork();
        assert(workers[i] >= 0);
        if (workers[i] == 0) {
            close(fd);
            adb_forward_started();
            adb_forward_started();
            assert(write(ready[1], "R", 1) == 1);
            for (;;) pause();
        }
        struct pollfd p = { .fd = ready[0], .events = POLLIN };
        char response;
        assert(poll(&p, 1, 3000) == 1 && read(ready[0], &response, 1) == 1);
        assert(forwarding(fd));
    }
    for (int i = 0; i < 2; ++i) {
        assert(kill(workers[i], i == 0 ? SIGTERM : SIGKILL) == 0);
        assert(waitpid(workers[i], NULL, 0) == workers[i]);
        assert(forwarding(fd) == (i == 0));
    }
    close(ready[0]);
    close(ready[1]);
    close(fd);
    assert(unlink(path) == 0);
    unsetenv("ADB_FORWARD_MARKER");
    puts("Concurrent ADB forwarding lock and last worker exit passed");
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

int main(void) {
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
