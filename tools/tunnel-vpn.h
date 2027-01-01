#ifndef ADB_TUNNEL_VPN_H
#define ADB_TUNNEL_VPN_H
#include <arpa/inet.h>
#include <errno.h>
#include <fcntl.h>
#include <net/if.h>
#include <netinet/in.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <unistd.h>

static inline int tunnel_v6_zero(const struct in6_addr *a) {
    static const unsigned char zero[16] = {0};
    return !memcmp(a->s6_addr, zero, sizeof(zero));
}

static inline int tunnel_v6_loopback(const struct in6_addr *a) {
    for (int i = 0; i < 15; i++) if (a->s6_addr[i]) return 0;
    return a->s6_addr[15] == 1;
}

static inline int tunnel_v6_disallowed(const struct in6_addr *a) {
    static const unsigned char mapped[12] = {0,0,0,0,0,0,0,0,0,0,0xff,0xff};
    return tunnel_v6_zero(a) || tunnel_v6_loopback(a) || a->s6_addr[0] == 0xff
        || (a->s6_addr[0] == 0xfe && (a->s6_addr[1] & 0xc0) == 0x80)
        || (a->s6_addr[0] == 0xfe && (a->s6_addr[1] & 0xc0) == 0xc0)
        || !memcmp(a->s6_addr, mapped, sizeof(mapped));
}

/* Applied only to Dropbear listeners. Outgoing adbd and API sockets stay local. */
static inline int tunnel_vpn_role(const struct sockaddr *sa, socklen_t size,
                                  const char *ip, const char *port) {
    if (!ip || !port || !sa) return -1;
    struct in_addr expected4;
    struct in6_addr expected6;
    int expected_family;
    if (strchr(ip, '%') == NULL && inet_pton(AF_INET, ip, &expected4) == 1) {
        unsigned int first = ntohl(expected4.s_addr) >> 24;
        if (!first || first == 127 || first >= 224) return -1;
        expected_family = AF_INET;
    } else if (strchr(ip, '%') == NULL && inet_pton(AF_INET6, ip, &expected6) == 1
            && !tunnel_v6_disallowed(&expected6)) {
        expected_family = AF_INET6;
    } else {
        return -1;
    }
    if (sa->sa_family == AF_INET && size >= sizeof(struct sockaddr_in)) {
        const struct sockaddr_in *v4 = (const struct sockaddr_in *)sa;
        if (!v4->sin_port || ntohs(v4->sin_port) != strtoul(port, NULL, 10)) return -1;
        if (v4->sin_addr.s_addr == htonl(INADDR_LOOPBACK)) return 0;
        return expected_family == AF_INET && v4->sin_addr.s_addr == expected4.s_addr ? 1 : -1;
    }
    if (sa->sa_family == AF_INET6 && size >= sizeof(struct sockaddr_in6)) {
        const struct sockaddr_in6 *v6 = (const struct sockaddr_in6 *)sa;
        if (!v6->sin6_port || ntohs(v6->sin6_port) != strtoul(port, NULL, 10)) return -1;
        if (tunnel_v6_loopback(&v6->sin6_addr)) return 0;
        return expected_family == AF_INET6 && v6->sin6_scope_id == 0
            && !memcmp(&v6->sin6_addr, &expected6, sizeof(expected6)) ? 1 : -1;
    }
    return -1;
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

int tunnel_prepare_physical(char *specs, int count, const char *handles);
int tunnel_bind_physical(int fd, const struct sockaddr *sa, socklen_t length);
void tunnel_verify_physical(const int *sockets, int count, const char *marker);

static inline int tunnel_listener_bind(int fd, const struct sockaddr *sa, socklen_t size) {
    const char *ip = getenv("TUNNEL_VPN_IP");
    if (ip) {
        int role = tunnel_vpn_role(sa, size, ip, getenv("TUNNEL_VPN_PORT"));
        if (role < 0 || (role && !tunnel_vpn_device(fd, 1))) {
            errno = EACCES;
            return -1;
        }
    } else if (getenv("TUNNEL_PHYSICAL_READY")) {
        return tunnel_bind_physical(fd, sa, size);
    } else if (!sa || size < sizeof(struct sockaddr_in) || sa->sa_family != AF_INET ||
               ((const struct sockaddr_in *)sa)->sin_addr.s_addr != htonl(INADDR_LOOPBACK)) {
        /* Only the guest loopback may bind without a physical or VPN plan. */
        errno = EACCES;
        return -1;
    }
    return bind(fd, sa, size);
}

/* A successful loopback banner alone cannot establish VPN readiness. */
static inline void tunnel_verify_listeners(const int *sockets, int count) {
    const char *ip = getenv("TUNNEL_VPN_IP");
    if (!ip) {
        const char *physical = getenv("TUNNEL_PHYSICAL_READY");
        if (physical) tunnel_verify_physical(sockets, count, physical);
        return;
    }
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
