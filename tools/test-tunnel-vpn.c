#define _GNU_SOURCE
#include <stdio.h>
#include <string.h>
#include "tunnel-vpn.h"

static int failures;
#define CHECK(expr) do { if (!(expr)) { fprintf(stderr, "line %d: %s\n", __LINE__, #expr); ++failures; } } while (0)

static void ipv4_test(void) {
    struct sockaddr_in sa;
    memset(&sa, 0, sizeof(sa));
    sa.sin_family = AF_INET;
    sa.sin_port = htons(19191);
    CHECK(inet_pton(AF_INET, "10.0.0.5", &sa.sin_addr) == 1);
    CHECK(tunnel_vpn_role((struct sockaddr *)&sa, sizeof(sa), "10.0.0.5", "19191") == 1);
    CHECK(tunnel_vpn_role((struct sockaddr *)&sa, sizeof(sa), "10.0.0.6", "19191") == -1);
    CHECK(tunnel_vpn_role((struct sockaddr *)&sa, sizeof(sa), "10.0.0.5", "19192") == -1);
    CHECK(inet_pton(AF_INET, "127.0.0.1", &sa.sin_addr) == 1);
    CHECK(tunnel_vpn_role((struct sockaddr *)&sa, sizeof(sa), "10.0.0.5", "19191") == 0);
    CHECK(tunnel_vpn_role((struct sockaddr *)&sa, sizeof(sa), "2001:db8::5", "19191") == 0);
}

static void ipv6_test(void) {
    struct sockaddr_in6 sa;
    memset(&sa, 0, sizeof(sa));
    sa.sin6_family = AF_INET6;
    sa.sin6_port = htons(19191);
    CHECK(inet_pton(AF_INET6, "2001:db8::5", &sa.sin6_addr) == 1);
    CHECK(tunnel_vpn_role((struct sockaddr *)&sa, sizeof(sa), "2001:db8::5", "19191") == 1);
    CHECK(tunnel_vpn_role((struct sockaddr *)&sa, sizeof(sa), "2001:db8::6", "19191") == -1);
    CHECK(tunnel_vpn_role((struct sockaddr *)&sa, sizeof(sa), "2001:db8::5", "19192") == -1);
    /* A listener bound against another scope cannot satisfy the approval. */
    sa.sin6_scope_id = 2;
    CHECK(tunnel_vpn_role((struct sockaddr *)&sa, sizeof(sa), "2001:db8::5", "19191") == -1);
    sa.sin6_scope_id = 0;
    CHECK(inet_pton(AF_INET6, "::1", &sa.sin6_addr) == 1);
    CHECK(tunnel_vpn_role((struct sockaddr *)&sa, sizeof(sa), "2001:db8::5", "19191") == 0);
    CHECK(tunnel_vpn_role((struct sockaddr *)&sa, sizeof(sa), "10.0.0.5", "19191") == 0);
    CHECK(inet_pton(AF_INET6, "fe80::5", &sa.sin6_addr) == 1);
    CHECK(tunnel_vpn_role((struct sockaddr *)&sa, sizeof(sa), "fe80::5", "19191") == -1);
    CHECK(tunnel_vpn_role((struct sockaddr *)&sa, sizeof(sa), "2001:db8::5%wlan0", "19191") == -1);
}

int main(void) {
    ipv4_test();
    ipv6_test();
    return failures ? 1 : 0;
}
