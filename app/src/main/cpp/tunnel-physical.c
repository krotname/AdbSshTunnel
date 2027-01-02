/* One startup plan shared by tunnel-server, Dropbear netio and svr-main. */
#ifndef TUNNEL_PORT_TEST
#include <android/multinetwork.h>
#include "tunnel-vpn.h"
#endif
#include <stdint.h>
#include "tunnel-receipt.h"

struct tunnel_endpoint {
    struct sockaddr_storage address;
    uint64_t network;
    dev_t device;
    ino_t inode;
    int bound, seen;
};

static struct tunnel_endpoint *listeners;
static int listener_count;
static int listener_failed;

static int same_endpoint(const struct sockaddr_storage *expected,
                         const struct sockaddr *actual, socklen_t length) {
    if (!actual || length < sizeof(sa_family_t) || expected->ss_family != actual->sa_family) return 0;
    if (actual->sa_family == AF_INET && length >= sizeof(struct sockaddr_in)) {
        const struct sockaddr_in *a = (const struct sockaddr_in *)actual;
        const struct sockaddr_in *e = (const struct sockaddr_in *)expected;
        return a->sin_port == e->sin_port && a->sin_addr.s_addr == e->sin_addr.s_addr;
    }
    if (actual->sa_family == AF_INET6 && length >= sizeof(struct sockaddr_in6)) {
        const struct sockaddr_in6 *a = (const struct sockaddr_in6 *)actual;
        const struct sockaddr_in6 *e = (const struct sockaddr_in6 *)expected;
        return !a->sin6_scope_id && a->sin6_port == e->sin6_port &&
               !memcmp(&a->sin6_addr, &e->sin6_addr, sizeof(a->sin6_addr));
    }
    return 0;
}

static struct tunnel_endpoint *endpoint_for(const struct sockaddr *sa, socklen_t length) {
    for (int i = 0; i < listener_count; ++i) {
        if (same_endpoint(&listeners[i].address, sa, length)) return &listeners[i];
    }
    return NULL;
}

/* Return 2 for the app's loopback check, 1 for a physical address, 0 on error. */
static int parse_endpoint(const char *spec, struct sockaddr_storage *addr) {
    const char *colon = strrchr(spec, ':');
    if (!colon || colon == spec || !colon[1]) return 0;
    unsigned int port = 0;
    for (const char *p = colon + 1; *p; ++p) {
        if (*p < '0' || *p > '9' || p - colon > 5) return 0;
        port = port * 10 + (unsigned int)(*p - '0');
    }
    if (!port || port > 65535) return 0;
    int v6 = spec[0] == '[';
    size_t n = (size_t)(colon - spec);
    if (v6) {
        if (n < 3 || colon[-1] != ']') return 0;
        ++spec;
        n -= 2;
    }
    char host[INET6_ADDRSTRLEN];
    if (!n || n >= sizeof(host)) return 0;
    memcpy(host, spec, n);
    host[n] = 0;
    if (v6) {
        struct sockaddr_in6 *sa = (struct sockaddr_in6 *)addr;
        sa->sin6_family = AF_INET6;
        sa->sin6_port = htons(port);
        return inet_pton(AF_INET6, host, &sa->sin6_addr) == 1 && !tunnel_v6_disallowed(&sa->sin6_addr);
    }
    struct sockaddr_in *sa = (struct sockaddr_in *)addr;
    sa->sin_family = AF_INET;
    sa->sin_port = htons(port);
    if (inet_pton(AF_INET, host, &sa->sin_addr) != 1) return 0;
    if (sa->sin_addr.s_addr == htonl(INADDR_LOOPBACK)) return 2;
    unsigned int first = ntohl(sa->sin_addr.s_addr) >> 24;
    return first && first != 127 && first < 224;
}

/* Only a canonical decimal zero denotes a non-Wi-Fi transport (e.g. PAN). */
static int next_handle(const char **cursor, uint64_t *value) {
    const char *p = *cursor;
    if (!p || *p < '0' || *p > '9' || (*p == '0' && p[1] && p[1] != ',')) return 0;
    char *end;
    errno = 0;
    unsigned long long handle = strtoull(p, &end, 10);
    if (errno || (*end && *end != ',')) return 0;
    *value = (uint64_t)handle;
    *cursor = *end ? end + 1 : NULL;
    return 1;
}

int tunnel_prepare_physical(char *specs, int count, const char *handles) {
    free(listeners);
    listener_count = 0;
    listener_failed = 0;
    listeners = calloc((size_t)count, sizeof(*listeners));
    if (!listeners) return 0;
    int loopbacks = 0;
    for (char *spec = specs; spec; ) {
        char *next = strchr(spec, ',');
        if (next) *next++ = 0;
        if (listener_count >= count) return 0;
        struct tunnel_endpoint *entry = &listeners[listener_count];
        int role = parse_endpoint(spec, &entry->address);
        if (!role || endpoint_for((struct sockaddr *)&entry->address, sizeof(entry->address))) return 0;
        if (role == 2) ++loopbacks;
        else if (!next_handle(&handles, &entry->network)) return 0;
        ++listener_count;
        spec = next;
    }
    return listener_count == count && loopbacks == 1 && !handles;
}

/* Dropbear may try another endpoint. Keep the first error even if its
 * receipt was unavailable, and never report a failed plan as ready. */
static int physical_bind_failed(char code, int error) {
    if (!listener_failed) {
        listener_failed = 1;
        tunnel_write_receipt(getenv("TUNNEL_PHYSICAL_READY"), code);
    }
    errno = error;
    return -1;
}

int tunnel_bind_physical(int fd, const struct sockaddr *sa, socklen_t length) {
    struct tunnel_endpoint *entry = endpoint_for(sa, length);
    if (listener_failed || !entry || entry->bound) return physical_bind_failed('F', EACCES);
    /* No retry on an unselected socket. The listening socket must already
     * carry the selection for the TCP handshake, before accept or fork. */
    entry->bound = -1;
    if (entry->network && android_setsocknetwork(entry->network, fd) != 0) {
        int error = errno;
        return physical_bind_failed(error == EPERM || error == EACCES ? 'P' : 'N', error);
    }
    if (bind(fd, sa, length)) {
        int error = errno;
        return physical_bind_failed(error == EADDRNOTAVAIL ? 'A' : error == EADDRINUSE ? 'B' : 'F', error);
    }
    struct stat st;
    if (fstat(fd, &st)) return physical_bind_failed('F', errno);
    entry->device = st.st_dev;
    entry->inode = st.st_ino;
    entry->bound = 1;
    return 0;
}

void tunnel_verify_physical(const int *sockets, int count, const char *marker) {
    if (listener_failed) _exit(125);
    if (count < 2 || count != listener_count) goto invalid;
    for (int i = 0; i < count; ++i) {
        struct sockaddr_storage address;
        socklen_t length = sizeof(address);
        int listening = 0;
        socklen_t len = sizeof(listening);
        if (getsockname(sockets[i], (struct sockaddr *)&address, &length) ||
            getsockopt(sockets[i], SOL_SOCKET, SO_ACCEPTCONN, &listening, &len) ||
            !listening) goto invalid;
        /* Descriptor numbers may be reused. Require the very same socket
         * that passed network selection and bind, not just its address. */
        struct tunnel_endpoint *entry = endpoint_for((struct sockaddr *)&address, length);
        struct stat st;
        if (!entry || entry->seen || entry->bound != 1 || fstat(sockets[i], &st) ||
            st.st_dev != entry->device || st.st_ino != entry->inode) goto invalid;
        entry->seen = 1;
    }
    if (!tunnel_write_receipt(marker, '1')) _exit(125);
    return;

invalid:
    tunnel_write_receipt(marker, 'F');
    _exit(125);
}
