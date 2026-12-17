/* A fresh native image keeps the Android runtime out of the SSH daemon. */
#include "jni-dropbear.c"
#include <limits.h>

static int tunnel_port(const char *value, int *port) {
    if (!value || !*value) return 0;
    char *end = NULL;
    errno = 0;
    long parsed = strtol(value, &end, 10);
    if (errno || !end || *end || parsed < 1 || parsed > 65535) return 0;
    *port = (int) parsed;
    return 1;
}

int main(int argc, char **argv) {
    if (argc < 9) return 125;
    char *end = NULL;
    errno = 0;
    long parent = strtol(argv[1], &end, 10);
    if (errno || !end || *end || parent <= 1 || parent > INT_MAX) return 125;
    adb_tunnel_bind_parent((pid_t) parent);

    int adb_port = 0, control_port = 0;
    /* The sentinel is accepted only for the isolated, status-only launch. */
    int status_only = getenv("TUNNEL_VPN_IP") && strcmp(argv[5], "0") == 0;
    if ((!status_only && !tunnel_port(argv[5], &adb_port)) ||
        !tunnel_port(argv[6], &control_port)) return 125;
    lib_path = argv[2];
    conf_path = argv[3];
    sshd4a_home_path = argv[4];
    sshd4a_shell_exe = "/system/bin/false";
    env_var_list = "";
    enable_service_shell_access = JNI_FALSE;
    enable_public_key_auth = JNI_TRUE;
    enable_single_use_passwords = JNI_FALSE;
    if (setenv("ADB_TUNNEL_PORT", argv[5], 1) != 0) return 125;
    if (setenv("CONTROL_TUNNEL_PORT", argv[6], 1) != 0) return 125;
    dropbear_main(argc - 7, argv + 7, NULL);
    return 0;
}
