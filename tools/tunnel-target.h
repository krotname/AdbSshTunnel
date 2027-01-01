#ifndef ADB_TUNNEL_TARGET_H
#define ADB_TUNNEL_TARGET_H
#include <fcntl.h>
#include <limits.h>
#include <stddef.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>

static int adb_target_file(const struct stat *st) {
    return S_ISREG(st->st_mode) && st->st_uid == geteuid() &&
           (st->st_mode & 07777) == 0600 && st->st_nlink == 1 &&
           st->st_size >= 4 && st->st_size <= 5;
}

/* Walk the canonical app path without following symlinks. Android permits
 * traversal but not listing of ancestors such as /data. */
static int adb_target_open(const char *path) {
    if (path[0] != '/' || strlen(path) >= PATH_MAX) return -1;
    const int dir_flags = O_PATH | O_DIRECTORY | O_NOFOLLOW | O_CLOEXEC;
    int dir = open("/", dir_flags);
    const char *part = path + 1;
    int fd = -1;
    while (dir >= 0) {
        const char *slash = strchr(part, '/');
        size_t len = slash ? (size_t)(slash - part) : strlen(part);
        if (!len || len > NAME_MAX || (len == 1 && part[0] == '.') ||
            (len == 2 && !memcmp(part, "..", 2))) break;
        if (!slash) {
            struct stat st;
            if (fstat(dir, &st) == 0 && st.st_uid == geteuid() && !(st.st_mode & 0022) &&
                fstatat(dir, part, &st, AT_SYMLINK_NOFOLLOW) == 0 && adb_target_file(&st)) {
                fd = openat(dir, part, O_RDONLY | O_NONBLOCK | O_NOFOLLOW | O_CLOEXEC | O_NOCTTY);
            }
            break;
        }
        char name[NAME_MAX + 1];
        memcpy(name, part, len);
        name[len] = 0;
        int next = openat(dir, name, dir_flags);
        close(dir);
        dir = next;
        part = slash + 1;
    }
    if (dir >= 0) close(dir);
    return fd;
}

static unsigned int adb_target_read(const char *path) {
    int fd = adb_target_open(path);
    if (fd < 0) return 0;
    struct stat st;
    char buf[6];
    ssize_t n = -1;
    /* Validate the actual descriptor too: publication may have raced openat. */
    if (fstat(fd, &st) == 0 && adb_target_file(&st)) {
        n = read(fd, buf, sizeof(buf));
    }
    close(fd);
    if (n < 4 || n != st.st_size || buf[0] == '0') return 0;
    unsigned int port = 0;
    for (ssize_t i = 0; i < n; ++i) {
        if (buf[i] < '0' || buf[i] > '9') return 0;
        port = port * 10 + (unsigned int)(buf[i] - '0');
    }
    return port >= 1024 && port <= 65535 ? port : 0;
}

/* The SSH destination is virtual. Never use an untrusted channel's actual port. */
static unsigned int adb_tunnel_target(const char *host, unsigned int host_len,
                                     unsigned int requested, const char *target) {
    if (!host || host_len != 9 || memcmp(host, "127.0.0.1", 9) != 0 ||
        requested != 5555 || !target || !*target) return 0;
    unsigned int port = 0, length = 0;
    for (const char *p = target; *p; ++p) {
        if (*p < '0' || *p > '9' || ++length > 5) return 0;
        port = port * 10 + (unsigned int)(*p - '0');
    }
    if (!port || port > 65535) return 0;
    /* Only the server sets this per-launch path. A forked SSH worker sees
     * atomic replacements on each new channel; never revive a stale port. */
    const char *path = getenv("TUNNEL_ADB_TARGET_FILE");
    return path ? adb_target_read(path) : port;
}

/* The second allowed destination is the loopback control API, never adbd. */
static unsigned int control_tunnel_target(const char *host, unsigned int host_len,
                                         unsigned int requested, const char *target) {
    if (!host || host_len != 9 || memcmp(host, "127.0.0.1", 9) != 0 ||
        requested != 19192 || !target || !*target) return 0;
    unsigned int port = 0, length = 0;
    for (const char *p = target; *p; ++p) {
        if (*p < '0' || *p > '9' || ++length > 5) return 0;
        port = port * 10 + (unsigned int)(*p - '0');
    }
    return port > 0 && port <= 65535 ? port : 0;
}
#endif
