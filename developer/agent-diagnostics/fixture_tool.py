"""Test-only process doubles. Never invoke ssh or adb."""

import json
from pathlib import Path
import socket
import sys


def ssh(mode, args):
    assert args[:3] == ["-F", "none", "-T"]
    assert "-oProxyCommand=none" in args and "-oStrictHostKeyChecking=yes" in args
    assert "-oUserKnownHostsFile=known_hosts" in args
    assert Path("known_hosts").read_text().startswith("fixture ssh-ed25519 ")
    if mode == "deny":
        sys.exit("Permission denied (publickey)")
    if mode == "moved" and args[-1] != "192.0.2.8":
        sys.exit("Connection timed out")
    if mode == "reset":
        sys.exit("Connection reset by peer")
    while block := sys.stdin.buffer.read1(65536):
        sys.stdout.buffer.write(block)
        sys.stdout.buffer.flush()


def adb(args):
    if args == ["version"]:
        print("Android Debug Bridge version 1.0.41")
        return
    assert args[:3] == ["-H", "127.0.0.1", "-P"]
    with socket.create_connection((args[1], int(args[3])), timeout=3) as client:
        client.sendall(b"TEST" + json.dumps(args[4:]).encode() + b"\n")
        with client.makefile("rb") as stream:
            print(stream.read().decode())


if __name__ == "__main__":
    if sys.argv[1] == "adb":
        adb(sys.argv[2:])
    else:
        assert sys.argv[1] == "ssh"
        ssh(sys.argv[2], sys.argv[3:])
