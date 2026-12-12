#ifndef ADB_TUNNEL_FORWARD_H
#define ADB_TUNNEL_FORWARD_H
#include <fcntl.h>
#include <stdlib.h>
#include <unistd.h>

/* One read lock per authenticated SSH worker. Process exit releases it even
 * on a signal. This file never contains connection details or credentials. */
static void adb_forward_started(void) {
    static int marker = -1;
    if (marker != -1) return;
    const char *path = getenv("ADB_FORWARD_MARKER");
    if (!path || !*path) return;
    int fd = open(path, O_RDWR | O_NOFOLLOW | O_CLOEXEC);
    if (fd < 0) return;
    struct flock lease = {0};
    lease.l_type = F_RDLCK;
    lease.l_whence = SEEK_SET;
    lease.l_len = 1;
    if (fcntl(fd, F_SETLKW, &lease) < 0 || pwrite(fd, "1", 1, 0) != 1) {
        close(fd);
        return;
    }
    marker = fd;
}
#endif
