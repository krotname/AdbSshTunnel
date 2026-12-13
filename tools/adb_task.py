#!/usr/bin/env python3
"""Run one non-interactive ADB command over an existing local SSH forward."""
from __future__ import annotations

import argparse
import re
import secrets
import shlex
import subprocess
import sys
import threading


def target(value: str) -> str:
    if not re.fullmatch(r"127\.0\.0\.1:[1-9][0-9]{0,4}", value) or int(value.split(":")[1]) > 65535:
        raise argparse.ArgumentTypeError("use the local SSH forward 127.0.0.1:PORT")
    return value


def probe(adb, address):
    """Check the live transport, including a stale local adb-server entry."""
    for attempt in range(2):
        try:
            if attempt:
                subprocess.run([adb, "connect", address], capture_output=True, timeout=10)
            p = subprocess.run([adb, "-s", address, "shell", "-T", "-n", "getprop ro.serialno"],
                               capture_output=True, timeout=10)
            if p.returncode == 0 and p.stdout.strip():
                return p.stdout.strip()
        except subprocess.TimeoutExpired:
            continue
    return None


def keep_active(client, done):
    # A separate, short-lived stdin stream avoids mixing pulses with the task.
    # The remote reader exits at EOF, including if this helper disappears.
    if done.wait(3):
        return
    try:
        with subprocess.Popen(client + ["shell", "-T", "while read -r line; do :; done"],
                              stdin=subprocess.PIPE, stdout=subprocess.DEVNULL) as stream:
            try:
                while not done.is_set():
                    stream.stdin.write(b".\n")
                    stream.stdin.flush()
                    if done.wait(3):
                        break
            finally:
                try:
                    stream.stdin.close()
                finally:
                    try:
                        stream.wait(timeout=2)
                    except subprocess.TimeoutExpired:
                        stream.kill()
    except OSError:
        if not done.is_set():
            print("ADB activity stream lost. Completion requires a receipt.", file=sys.stderr)


def receipt(source, output, token):
    """Stream stderr, reserving just enough for a final return-code line."""
    tail = b""
    limit = len(token) + 12
    while True:
        data = source.read(8192)
        if not data:
            break
        tail += data
        if len(tail) > limit:
            output.write(tail[:-limit])
            output.flush()
            tail = tail[-limit:]
    # Windows adb can translate both newlines in the receipt to CRLF.
    # Match the same ending twice to preserve a trailing CR in command output.
    match = re.search(rb"(?P<eol>\r?\n)" + re.escape(token)
                      + rb":(?P<code>[0-9]{1,3})(?P=eol)\Z", tail)
    output.write(tail[:match.start()] if match else tail)
    output.flush()
    return int(match["code"]) if match else None


def run(adb, address, command, check=None):
    serial = probe(adb, address)
    if not serial:
        print("ADB unavailable. Check the SSH forward. Task not started.", file=sys.stderr)
        return 125
    client = [adb, "-s", address]
    token = "ADB_TASK_" + secrets.token_hex(16)
    script = ("sh -c " + shlex.quote(command) + "; rc=$?; printf '\\n" + token
              + ":%d\\n' \"$rc\" >&2; exit \"$rc\"")
    done = threading.Event()
    worker = threading.Thread(target=keep_active, args=(client, done))
    with subprocess.Popen(client + ["shell", "-T", "-n", script],
                          stderr=subprocess.PIPE, bufsize=0) as job:
        worker.start()
        try:
            result = receipt(job.stderr, sys.stderr.buffer, token.encode())
        finally:
            done.set()
            if job.poll() is None:
                try:
                    job.wait(timeout=3)
                except subprocess.TimeoutExpired:
                    job.kill()
            worker.join()
    if result is not None:
        return result
    print("No completion receipt. Outcome unknown. Task will not be repeated.", file=sys.stderr)
    if probe(adb, address) == serial:
        print("Same device reachable again.", file=sys.stderr)
        if check:
            status = subprocess.run(client + ["shell", "-T", "-n", check], timeout=30).returncode
            print(f"Separate result check exited {status}.", file=sys.stderr)
    return 125


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("-s", required=True, type=target, help="127.0.0.1:PORT of the local SSH forward")
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--check", help="optional read-only result check after a lost receipt")
    parser.add_argument("command", help="one Android shell command, without interactive input")
    args = parser.parse_args()
    try:
        return run(args.adb, args.s, args.command, args.check)
    except (OSError, subprocess.TimeoutExpired) as error:
        print(f"ADB error ({type(error).__name__}). No automatic replay.", file=sys.stderr)
        return 125


if __name__ == "__main__":
    sys.exit(main())
