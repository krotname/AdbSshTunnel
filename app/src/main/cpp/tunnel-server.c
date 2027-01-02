/* A fresh native image keeps the Android runtime out of the SSH daemon. */
#ifndef TUNNEL_PORT_TEST
#include "jni-dropbear.c"
#include "tunnel-vpn.h"
#endif
#include <limits.h>
#include "tunnel-receipt.h"

static int tunnel_port(const char *value) {
    if (!value || !*value) return 0;
    char *end = NULL;
    errno = 0;
    long parsed = strtol(value, &end, 10);
    return !errno && end && !*end && parsed >= 1 && parsed <= 65535;
}

static int tunnel_configure_ports(const char *adb, const char *control) {
    const char *vpn = getenv("TUNNEL_VPN_IP");
    const char *mode = getenv("TUNNEL_STATUS_ONLY");
    if (!vpn && mode && strcmp(mode, "1") == 0) {
        /* Only the app API (release or debug), never an alternate ADB destination. */
        if (strcmp(adb, "0") != 0 ||
            (strcmp(control, "19192") != 0 && strcmp(control, "19194") != 0)) return 0;
    } else if (!(vpn && *vpn && strcmp(adb, "0") == 0) && !tunnel_port(adb)) {
        return 0;
    }
    if (!tunnel_port(control)) return 0;
    return setenv("ADB_TUNNEL_PORT", adb, 1) == 0 &&
           setenv("CONTROL_TUNNEL_PORT", control, 1) == 0;
}

/* Snapshot the original -p list before Dropbear parses or truncates it. */
static int tunnel_configure_listeners(int argc, char **argv, const char *adb) {
    if (getenv("TUNNEL_VPN_IP")) return 1;
    const char *marker = getenv("TUNNEL_PHYSICAL_READY");
    char expected[4096];
    size_t used = 0;
    int count = 0;
    for (int i = 1; i < argc; ++i) {
        if (strncmp(argv[i], "-p", 2) != 0) continue;
        if (argv[i][2] || ++i >= argc) return 0;
        const char *spec = argv[i];
        size_t length = strlen(spec);
        if (!length || strchr(spec, ',') || length >= sizeof(expected) - used) return 0;
        memcpy(expected + used, spec, length);
        used += length;
        expected[used++] = ',';
        ++count;
    }
    if (!count) return 0;
    expected[used - 1] = 0;
    /* The isolated guest has exactly one local listener and never serves status-only. */
    if (!marker) return count == 1 && strcmp(adb, "0") != 0 &&
        (!strcmp(expected, "127.0.0.1:19191") || !strcmp(expected, "127.0.0.1:19193"));
    return *marker && count >= 2 &&
           tunnel_prepare_physical(expected, count, getenv("TUNNEL_WIFI_HANDLES"));
}

static int tunnel_configure_server(int argc, char **argv) {
    if (argc < 9) goto invalid;
    char *end = NULL;
    errno = 0;
    long parent = strtol(argv[1], &end, 10);
    if (errno || !end || *end || parent <= 1 || parent > INT_MAX) goto invalid;
    adb_tunnel_bind_parent((pid_t) parent);

    if (tunnel_configure_ports(argv[5], argv[6]) &&
        tunnel_configure_listeners(argc - 7, argv + 7, argv[5])) return 1;

invalid:
    if (!getenv("TUNNEL_VPN_IP"))
        tunnel_write_receipt(getenv("TUNNEL_PHYSICAL_READY"), 'C');
    return 0;
}

#ifndef TUNNEL_PORT_TEST
int main(int argc, char **argv) {
    if (!tunnel_configure_server(argc, argv)) return 125;
    lib_path = argv[2];
    conf_path = argv[3];
    sshd4a_home_path = argv[4];
    sshd4a_shell_exe = "/system/bin/false";
    env_var_list = "";
    enable_service_shell_access = JNI_FALSE;
    enable_public_key_auth = JNI_TRUE;
    enable_single_use_passwords = JNI_FALSE;
    dropbear_main(argc - 7, argv + 7, NULL);
    return 0;
}
#endif
