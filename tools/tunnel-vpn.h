#ifndef ADB_TUNNEL_VPN_H
#define ADB_TUNNEL_VPN_H
#include <arpa/inet.h>
#include <errno.h>
#include <fcntl.h>
#include <net/if.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <unistd.h>

/* Applied only to Dropbear listeners. Outgoing adbd and API sockets stay local. */
static inline int tunnel_vpn_role(const struct sockaddr *sa, socklen_t size,
                                  const char *ip, const char *port) {
    struct in_addr expected;
    if (!ip || !port || !sa || size < sizeof(struct sockaddr_in) ||
            sa->sa_family != AF_INET || inet_pton(AF_INET, ip, &expected) != 1) return -1;
    const struct sockaddr_in *v4 = (const struct sockaddr_in *)sa;
    if (!v4->sin_port || ntohs(v4->sin_port) != strtoul(port, NULL, 10)) return -1;
    if (v4->sin_addr.s_addr == htonl(INADDR_LOOPBACK)) return 0;
    unsigned int first = ntohl(expected.s_addr) >> 24;
    return first && first != 127 && first < 224 &&
            v4->sin_addr.s_addr == expected.s_addr ? 1 : -1;
}

static inline int tunnel_vpn_device(int fd, int configure) {
#ifdef SO_BINDTODEVICE
    const char *name = getenv("TUNNEL_VPN_DEVICE");
    const char *index = getenv("TUNNEL_VPN_INDEX");
    char actual[IF_NAMESIZE] = {0};
    socklen_t size = sizeof(actual);
    if (!name || !*name || strlen(name) >= sizeof(actual) || !index) return 0;
    unsigned int expected = if_nametoindex(name);
    if (!expected || expected != strtoul(index, NULL, 10)) return 0;
    if (configure && setsockopt(fd, SOL_SOCKET, SO_BINDTODEVICE, name, strlen(name) + 1)) return 0;
    return !getsockopt(fd, SOL_SOCKET, SO_BINDTODEVICE, actual, &size) &&
        size > 0 && size <= sizeof(actual) && actual[size - 1] == '\0' &&
        !strcmp(actual, name) && if_nametoindex(actual) == expected;
#else
    (void)fd;
    (void)configure;
    return 0;
#endif
}

static inline int tunnel_listener_bind(int fd, const struct sockaddr *sa, socklen_t size) {
    const char *ip = getenv("TUNNEL_VPN_IP");
    if (ip) {
        int role = tunnel_vpn_role(sa, size, ip, getenv("TUNNEL_VPN_PORT"));
        if (role < 0 || (role && !tunnel_vpn_device(fd, 1))) {
            errno = EACCES;
            return -1;
        }
    }
    return bind(fd, sa, size);
}

/* A successful loopback banner alone cannot establish VPN readiness. */
static inline void tunnel_verify_listeners(const int *sockets, int count) {
    const char *ip = getenv("TUNNEL_VPN_IP");
    if (!ip) return;
    const char *marker = getenv("TUNNEL_VPN_READY");
    if (!marker || count != 2) _exit(125);
    int seen = 0;
    for (int i = 0; i < count; i++) {
        struct sockaddr_storage addr;
        socklen_t length = sizeof(addr);
        int listening = 0;
        socklen_t len = sizeof(listening);
        if (getsockname(sockets[i], (struct sockaddr *)&addr, &length) ||
            getsockopt(sockets[i], SOL_SOCKET, SO_ACCEPTCONN, &listening, &len) ||
            !listening) _exit(125);
        int role = tunnel_vpn_role((struct sockaddr *)&addr, length, ip, getenv("TUNNEL_VPN_PORT"));
        if (role < 0 || (role && !tunnel_vpn_device(sockets[i], 0))) _exit(125);
        seen |= 1 << role;
    }
    if (seen != 3) _exit(125);
    int file = open(marker, O_WRONLY | O_NOFOLLOW | O_CLOEXEC);
    if (file < 0 || write(file, "1", 1) != 1 || close(file)) _exit(125);
}
#endif
