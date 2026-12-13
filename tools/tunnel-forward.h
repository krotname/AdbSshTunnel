#ifndef ADB_TUNNEL_FORWARD_H
#define ADB_TUNNEL_FORWARD_H
#include <errno.h>
#include <fcntl.h>
#include <stdlib.h>
#include <time.h>
#include <unistd.h>

/* The single-threaded SSH worker coalesces both directions across its ADB
 * channels. Opening an empty private file signals IN_OPEN without writing
 * to flash. No ADB payload, endpoint or key ever enters this interface. */
static void adb_forward_data(int adb, size_t bytes) {
    static time_t last_second = (time_t)-1;
    if (!adb || bytes == 0) return;
    int saved = errno;
    struct timespec now;
    if (clock_gettime(CLOCK_BOOTTIME, &now) == 0 && now.tv_sec != last_second) {
        last_second = now.tv_sec;
        const char *path = getenv("ADB_FORWARD_MARKER");
        if (path && *path) {
            int fd = open(path, O_RDONLY | O_NOFOLLOW | O_CLOEXEC | O_NONBLOCK);
            if (fd >= 0) close(fd);
        }
    }
    errno = saved;
}
#endif
