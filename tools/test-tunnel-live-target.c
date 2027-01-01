#ifndef _GNU_SOURCE
#define _GNU_SOURCE
#endif
#include "tunnel-target.h"
#include <assert.h>
#include <stdio.h>
#include <sys/wait.h>

#define TARGET_ENV "TUNNEL_ADB_TARGET_FILE"
#define HOST "127.0.0.1"

static char dir[] = "/tmp/tunnel-live-XXXXXX";
static char path[sizeof(dir) + 16];

static unsigned int channel(void) {
    return adb_tunnel_target(HOST, 9, 5555, getenv("ADB_TUNNEL_PORT"));
}

static void publish(const char *data, size_t size) {
    char tmp[sizeof(path)];
    snprintf(tmp, sizeof(tmp), "%s/next", dir);
    int fd = open(tmp, O_WRONLY | O_CREAT | O_EXCL, 0600);
    assert(fd >= 0);
    assert(write(fd, data, size) == (ssize_t)size);
    assert(close(fd) == 0);
    assert(rename(tmp, path) == 0);
}

/* Keep one SSH worker through two publications and revocation. */
static void test_worker(void) {
    int ask[2], reply[2];
    assert(pipe(ask) == 0 && pipe(reply) == 0);
    pid_t child = fork();
    assert(child >= 0);
    if (!child) {
        close(ask[1]);
        close(reply[0]);
        char token;
        while (read(ask[0], &token, 1) == 1) {
            unsigned int port = channel();
            assert(write(reply[1], &port, sizeof(port)) == (ssize_t)sizeof(port));
        }
        _exit(0);
    }
    close(ask[0]);
    close(reply[1]);
    const unsigned int expected[] = {1024, 65535, 0};
    for (size_t i = 0; i < sizeof(expected) / sizeof(expected[0]); ++i) {
        if (i == 1) publish("65535", 5);
        if (i == 2) assert(unlink(path) == 0);
        assert(write(ask[1], "?", 1) == 1);
        unsigned int port;
        assert(read(reply[0], &port, sizeof(port)) == (ssize_t)sizeof(port));
        assert(port == expected[i]);
    }
    close(ask[1]);
    close(reply[0]);
    int status;
    assert(waitpid(child, &status, 0) == child && WIFEXITED(status) && WEXITSTATUS(status) == 0);
}

static void test_untrusted(void) {
    struct stat st;
    assert(stat(path, &st) == 0 && adb_target_file(&st));
    st.st_uid ^= 1;
    assert(!adb_target_file(&st));
    char linkpath[sizeof(path)], alt[sizeof(path) + 16];
    snprintf(linkpath, sizeof(linkpath), "%s/link", dir);
    assert(symlink(path, linkpath) == 0);
    assert(setenv(TARGET_ENV, linkpath, 1) == 0 && !channel());
    assert(unlink(linkpath) == 0);
    assert(symlink(dir, linkpath) == 0);
    snprintf(alt, sizeof(alt), "%s/target", linkpath);
    assert(setenv(TARGET_ENV, alt, 1) == 0 && !channel());
    assert(unlink(linkpath) == 0);
    snprintf(alt, sizeof(alt), "%s/./target", dir);
    assert(setenv(TARGET_ENV, alt, 1) == 0 && !channel());
    assert(setenv(TARGET_ENV, path, 1) == 0);
    assert(link(path, linkpath) == 0 && !channel());
    assert(unlink(linkpath) == 0 && channel() == 40043);
    assert(chmod(path, 0644) == 0 && !channel());
    assert(chmod(path, 0400) == 0 && !channel());
    assert(chmod(path, 0600) == 0);
    assert(chmod(dir, 0770) == 0 && !channel());
    assert(chmod(dir, 0700) == 0 && channel() == 40043);
    assert(unlink(path) == 0);
    assert(mkfifo(path, 0600) == 0 && !channel());
    assert(unlink(path) == 0);
    assert(setenv(TARGET_ENV, dir, 1) == 0 && !channel());
    assert(setenv(TARGET_ENV, "/dev/zero", 1) == 0 && !channel());
    assert(setenv(TARGET_ENV, "", 1) == 0 && !channel());
    assert(setenv(TARGET_ENV, "target", 1) == 0 && !channel());
}

int main(void) {
    alarm(15);
    umask(0077);
    assert(mkdtemp(dir));
    snprintf(path, sizeof(path), "%s/target", dir);
    assert(unsetenv(TARGET_ENV) == 0);
    assert(setenv("ADB_TUNNEL_PORT", "40041", 1) == 0 && channel() == 40041);
    assert(adb_tunnel_target(HOST, 9, 5555, "5555") == 5555);
    assert(setenv(TARGET_ENV, path, 1) == 0 && !channel());
    publish("1024", 4);
    assert(setenv("ADB_TUNNEL_PORT", "0", 1) == 0 && !channel());
    assert(setenv("ADB_TUNNEL_PORT", "40041", 1) == 0);
    assert(!adb_tunnel_target(HOST, 9, 5555, NULL));
    assert(!adb_tunnel_target(HOST, 9, 5555, "65536"));
    assert(!adb_tunnel_target(HOST, 9, 5555, "1x"));
    assert(!adb_tunnel_target(HOST, 9, 19192, "40041"));
    assert(!adb_tunnel_target(HOST, 9, 1024, "40041"));
    assert(!adb_tunnel_target(HOST, 9, 40041, "40041"));
    assert(!adb_tunnel_target("127.0.0.2", 9, 5555, "40041"));
    assert(!adb_tunnel_target("localhost", 9, 5555, "40041"));
    assert(!adb_tunnel_target(HOST "\0x", 11, 5555, "40041"));
    assert(control_tunnel_target(HOST, 9, 19192, "19194") == 19194);
    test_worker();
    assert(!channel() && control_tunnel_target(HOST, 9, 19192, "19192") == 19192);
    const char *bad[] = {"", "0", "0000", "1023", "01024", "65536", "123456", "1024\n",
                         "1234 ", "-1234", "+1234", " 1234", "1234x", "1234\xFF", "127.0.0.1:40043"};
    for (size_t i = 0; i < sizeof(bad) / sizeof(bad[0]); ++i) {
        publish(bad[i], strlen(bad[i]));
        assert(!channel());
    }
    publish("1024\0", 5);
    assert(!channel());
    publish("40043", 5);
    test_untrusted();
    assert(rmdir(dir) == 0);
    return 0;
}
