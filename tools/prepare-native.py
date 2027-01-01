"""Prepare the pinned Sshd4a backend with only the tunnel server target."""
from pathlib import Path
import re
import subprocess
import shutil

ROOT = Path(__file__).resolve().parents[1]
PIN = "bb2d4ad2757ade43c4d11d18fa30c4e8aa415b82"
source = ROOT / "vendor" / "Sshd4a"
if subprocess.check_output(["git", "-C", str(source), "rev-parse", "HEAD"], text=True).strip() != PIN:
    raise SystemExit("Unexpected upstream revision")
# Match Dropbear's ifndef_wrapper.sh without requiring a Unix shell on Windows.
# The upstream CMake target expects this generated header before compilation.
dropbear = source / "app/src/main/cpp/dropbear"
defaults = (dropbear / "src/default_options.h").read_text()
guarded = re.sub(
    r"^( *#define ([^ \n]+) .*)$",
    lambda match: f"#ifndef {match.group(2)}\n{match.group(1)}\n#endif",
    defaults,
    flags=re.MULTILINE,
)
if guarded == defaults:
    raise SystemExit("Dropbear default option definitions changed upstream")
(dropbear / "src/default_options_guard.h").write_text(guarded)
cmake = (source / "app/CMakeLists.txt").read_text()
cmake = cmake.replace("cmake_minimum_required(VERSION 4.1.2)", "cmake_minimum_required(VERSION 3.22.1)")
cmake = cmake[:cmake.index("# build scp executable")]
# dev also builds rsync compression libraries. They are outside this product's
# forwarding-only backend and must not pull unused submodules into our build.
start = cmake.index('add_library(zstd_lib ')
end = cmake.index('# build dropbear', start)
cmake = cmake[:start] + cmake[end:]
cmake = cmake.replace("src/main/cpp", "${CMAKE_CURRENT_LIST_DIR}/Sshd4a/app/src/main/cpp")
cmake += "\ntarget_compile_definitions(dropbear PRIVATE DROPBEAR_SVR_REMOTETCPFWD=0 DROPBEAR_SVR_LOCALSTREAMFWD=0 DROPBEAR_SVR_REMOTESTREAMFWD=0 DROPBEAR_SVR_AGENTFWD=0 DROPBEAR_X11FWD=0)\n"
(ROOT / "vendor/native.cmake").write_text(cmake)
# Keep Curve25519 compiled for the hybrid implementations, but advertise only
# hybrid KEX. Disabling DROPBEAR_CURVE25519 would also break their primitives.
algorithms = dropbear / 'src/common-algo.c'
text = algorithms.read_text()
prefix = 'algo_type sshkex[] = {\n'
start = text.index(prefix) + len(prefix)
end = text.index('#if DROPBEAR_KEXGUESS2', start)
hybrids = '''#if !DROPBEAR_MLKEM768 || !DROPBEAR_SNTRUP761
#error ADB SSH Tunnel requires hybrid post-quantum key exchange
#endif
\t{"mlkem768x25519-sha256", 0, &kex_mlkem768, 1, NULL},
\t{"sntrup761x25519-sha512", 0, &kex_sntrup761, 1, NULL},
\t{"sntrup761x25519-sha512@openssh.com", 0, &kex_sntrup761, 1, NULL},
'''
algorithms.write_text(text[:start] + hybrids + text[end:])
options = dropbear / 'src/localoptions.h'
text = options.read_text()
text, count = re.subn(r'^#define DEFAULT_RECV_WINDOW .*$',
                      '#define DEFAULT_RECV_WINDOW (4*1024*1024)', text,
                      flags=re.MULTILINE)
if count != 1:
    raise SystemExit('Dropbear receive window changed upstream')
options.write_text(text)
# Only direct TCP channels are registered. Session requests are rejected by
# Dropbear's existing unknown-channel path, before allocating session state.
channel = source / "app/src/main/cpp/dropbear/src/svr-session.c"
text = channel.read_text()
needle = "\t&svrchansess,"
marker = "\t/* ADB SSH Tunnel: no session channels. */"
if marker not in text:
    if text.count(needle) != 1:
        raise SystemExit("Session channel table changed upstream")
    channel.write_text(text.replace(needle, marker, 1))
# Android restricts /proc enumeration, so Java cannot find all forked sessions.
# Bind both native generations to their actual parent before doing any work.
jni = source / "app/src/main/cpp/jni-dropbear.c"
shutil.copyfile(ROOT / "tools/tunnel-parent.h", jni.parent / "tunnel-parent.h")
text = jni.read_text()
if '#include "tunnel-parent.h"' not in text:
    needle = "    pid_t pid = fork();\n    if (pid == 0) {\n        /* child */"
    if text.count(needle) != 1:
        raise SystemExit("JNI server fork changed upstream")
    text = '#include "tunnel-parent.h"\n' + text.replace(
        needle,
        "    pid_t tunnel_parent = getpid();\n    pid_t pid = fork();\n"
        "    if (pid == 0) {\n        adb_tunnel_bind_parent(tunnel_parent);\n        /* child */",
        1,
    )
    jni.write_text(text)
# Set only the server child's environment; forwarding channels cannot change it.
text = jni.read_text()
env_needle = "        env_var_list = from_java_string(env, j_env_var_list);"
if "/* Tunnel target environment */" not in text:
    if text.count(env_needle) != 1:
        raise SystemExit("JNI environment setup changed upstream")
    jni.write_text(text.replace(env_needle, env_needle + "\n        sshd4a_set_env(); /* Tunnel target environment */", 1))
forward = dropbear / "src/svr-tcpfwd.c"
text = forward.read_text()
shutil.copyfile(ROOT / "tools/tunnel-target.h", jni.parent / "tunnel-target.h")
shutil.copyfile(ROOT / "tools/tunnel-forward.h", jni.parent / "tunnel-forward.h")
if '#include "../../tunnel-target.h"' not in text:
    needle = "    snprintf(portstring, sizeof(portstring), \"%u\", destport);"
    host_needle = "    destport = buf_getint(ses.payload);"
    if text.count(needle) != 1 or text.count(host_needle) != 1:
        raise SystemExit("Direct forwarding target changed upstream")
    text = '#include "../../tunnel-target.h"\n' + text.replace(
        host_needle, "    unsigned int tunnel_host_len = len;\n" + host_needle, 1,
    ).replace(needle,
        '    unsigned int tunnel_requested = destport;\n'
        '    destport = adb_tunnel_target(desthost, tunnel_host_len, tunnel_requested, getenv("ADB_TUNNEL_PORT"));\n'
        '    if (!destport) destport = control_tunnel_target(desthost, tunnel_host_len, tunnel_requested, getenv("CONTROL_TUNNEL_PORT"));\n'
        '    if (!destport) goto out;\n' + needle, 1)
    forward.write_text(text)

# Tag the validated ADB destination before the control fallback. Only actual
# channel data counts. Neither opening a tunnel nor SSH keepalives reach these
# hooks. One hook per direction, before buffering / after a successful read.
def patch_once(path, needle, replacement):
    original = path.read_text()
    if original.count(replacement) == 1:
        return
    if original.count(needle) != 1:
        raise SystemExit(f"Unexpected forwarding hook in {path.name}: {needle!r}")
    path.write_text(original.replace(needle, replacement, 1))


common = dropbear / "src/common-channel.c"
patch_once(dropbear / "src/channel.h", "struct Channel {",
           "struct Channel {\n\tint tunnel_adb;")
patch_once(common, "\tnewchan->type = type;",
           "\tnewchan->type = type;\n\tnewchan->tunnel_adb = 0;")
# Support a working tree prepared by the previous version.
if "adb_forward_started();" in text:
    forward.write_text(text.replace('#include "../../tunnel-forward.h"\n', '')
                       .replace('\n    if (destport) adb_forward_started();', ''))
target = '    destport = adb_tunnel_target(desthost, tunnel_host_len, tunnel_requested, getenv("ADB_TUNNEL_PORT"));'
patch_once(forward, target, target + '\n    channel->tunnel_adb = destport != 0;')
# The target header is the first include, also in previously prepared trees.
patch_once(forward, '#include "../../tunnel-target.h"',
           '#ifndef _GNU_SOURCE\n#define _GNU_SOURCE\n#endif\n#include "../../tunnel-target.h"')
patch_once(common, '#include "channel.h"', '#include "channel.h"\n#include "../../tunnel-forward.h"')
patch_once(common, '\tconsumed = datalen;',
           '\tadb_forward_data(channel->tunnel_adb, datalen);\n\tconsumed = datalen;')
patch_once(common, '\tbuf_incrwritepos(ses.writepayload, len);',
           '\tadb_forward_data(channel->tunnel_adb, len);\n\tbuf_incrwritepos(ses.writepayload, len);')

server = dropbear / "src/svr-main.c"
text = server.read_text()
if '#include "../../tunnel-parent.h"' not in text:
    fork_needle = "\t\t\tfork_ret = fork();"
    child_needle = "#if !DEBUG_NOFORK\n\t\t\t\tif (setsid() < 0) {"
    if text.count(fork_needle) != 1 or text.count(child_needle) != 1:
        raise SystemExit("Dropbear connection fork changed upstream")
    text = '#include "../../tunnel-parent.h"\n' + text.replace(
        fork_needle, "\t\t\tpid_t tunnel_parent = getpid();\n" + fork_needle, 1,
    ).replace(
        child_needle,
        "#if !DEBUG_NOFORK\n\t\t\t\tadb_tunnel_bind_parent(tunnel_parent);\n\t\t\t\tif (setsid() < 0) {",
        1,
    )
    server.write_text(text)
# Keep unrelated bind() calls, including forwarding clients, unchanged.
shutil.copyfile(ROOT / "tools/tunnel-vpn.h", jni.parent / "tunnel-vpn.h")
netio = dropbear / "src/netio.c"
for unit in (netio, server):
    patch_once(unit, '#include "runopts.h"', '#include "runopts.h"\n#include "../../tunnel-vpn.h"')
patch_once(netio, 'if (bind(sock, res->ai_addr, res->ai_addrlen) < 0)',
           'if (tunnel_listener_bind(sock, res->ai_addr, res->ai_addrlen) < 0)')
ready = 'listensockcount = listensockets(listensocks, MAX_LISTEN_ADDR, &maxsock);'
patch_once(server, ready, ready + '\n\ttunnel_verify_listeners(listensocks, listensockcount);')
print("Prepared tunnel-only JNI from", PIN)
