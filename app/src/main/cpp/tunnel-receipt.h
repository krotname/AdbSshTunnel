#ifndef ADB_TUNNEL_RECEIPT_H
#define ADB_TUNNEL_RECEIPT_H

#include <fcntl.h>
#include <sys/file.h>
#include <sys/stat.h>
#include <unistd.h>

/* One private, pre-created receipt per launch. Never recreate or replace it. */
static inline int tunnel_write_receipt(const char *path, char code) {
    if (!path || !*path) return 0;
    int fd = open(path, O_WRONLY | O_NOFOLLOW | O_CLOEXEC | O_NONBLOCK | O_NOCTTY);
    if (fd < 0) return 0;
    const char bytes[2] = {code == '1' ? '1' : '!', code};
    const ssize_t count = code == '1' ? 1 : 2;
    struct stat st;
    int ok = flock(fd, LOCK_EX | LOCK_NB) == 0 && fstat(fd, &st) == 0 &&
             S_ISREG(st.st_mode) && st.st_uid == geteuid() && st.st_nlink == 1 &&
             !(st.st_mode & (S_IWGRP | S_IWOTH)) && st.st_size == 0 &&
             write(fd, bytes, (size_t)count) == count;
    return close(fd) == 0 && ok;
}
#endif
