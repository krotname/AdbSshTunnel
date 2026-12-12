"""One foreground OpenSSH connection, carried by two consecutive pinned TLS links."""
import argparse
import asyncio
import hashlib
import hmac
import ipaddress
from pathlib import Path
import re
import secrets
import ssl
import struct
import sys


async def exchange(reader, writer):
    """Forward precisely the RFC 4253 identification and packets through NEWKEYS."""
    banner = await reader.readuntil(b"\n")
    if len(banner) > 255 or not banner.startswith(b"SSH-2.0-"):
        raise ValueError("invalid SSH identification")
    writer.write(banner)
    await writer.drain()
    budget = 512 * 1024
    init = False
    for _ in range(64):
        header = await reader.readexactly(4)
        size, = struct.unpack(">I", header)
        if not 12 <= size <= min(budget, 65536) or (size + 4) % 8:
            raise ValueError("invalid SSH packet length")
        budget -= size
        packet = await reader.readexactly(size)
        padding, kind = packet[:2]
        if not 4 <= padding <= size - 2:
            raise ValueError("invalid SSH padding")
        if kind == 20:
            init = True
        if kind == 21 and (not init or padding != size - 2):
            raise ValueError("unexpected NEWKEYS")
        writer.write(header + packet)
        await writer.drain()
        if kind == 21:
            return
    raise ValueError("SSH exchange limit")


async def copy(reader, writer):
    while data := await reader.read(32768):
        writer.write(data)
        await writer.drain()


async def duplex(left, right, *, initial):
    pump = exchange if initial else copy
    tasks = [asyncio.create_task(pump(left[0], right[1])),
             asyncio.create_task(pump(right[0], left[1]))]
    try:
        done, _ = await asyncio.wait(
            tasks, return_when=asyncio.FIRST_EXCEPTION if initial else asyncio.FIRST_COMPLETED)
        for task in done:
            task.result()
    finally:
        for task in tasks:
            task.cancel()
        await asyncio.gather(*tasks, return_exceptions=True)


async def resume(reader, writer, ticket):
    if not hmac.compare_digest(await reader.readexactly(32), ticket):
        raise ValueError("Wi-Fi confirmation failed")
    writer.write(b"\x01")
    await writer.drain()


class Gate:
    """Reject extra connections. No backlog of unverified peers for a later leg."""
    def __init__(self):
        self.slot = None
        self.writers = []

    def arm(self):
        self.slot = asyncio.get_running_loop().create_future()
        return self.slot

    def accept(self, reader, writer):
        if self.slot is None or self.slot.done():
            writer.close()
            return
        self.writers.append(writer)
        self.slot.set_result((reader, writer))

    def close(self):
        for writer in self.writers:
            writer.close()


async def serve(bind, port, local_port, tls, address, notify=print):
    local, remote = Gate(), Gate()
    loopback = listener = None
    try:
        local_ready = local.arm()
        loopback = await asyncio.start_server(local.accept, "127.0.0.1", local_port)
        notify(f"Connect OpenSSH to 127.0.0.1:{loopback.sockets[0].getsockname()[1]} "
               "using the known phone host key.")
        ssh = await asyncio.wait_for(local_ready, 120)
        # On Python 3.12+ wait_closed also waits for accepted streams.
        loopback.close()
        first = remote.arm()
        listener = await asyncio.start_server(remote.accept, bind, port, ssl=tls,
                                              ssl_handshake_timeout=5, backlog=4)
        notify(address.format(port=listener.sockets[0].getsockname()[1]))
        mobile = await asyncio.wait_for(first, 90)
        await asyncio.wait_for(duplex(ssh, mobile, initial=True), 20)
        second = remote.arm()
        ticket = secrets.token_bytes(32)
        mobile[1].write(ticket)
        await mobile[1].drain()
        wifi = await asyncio.wait_for(second, 20)
        listener.close()
        await asyncio.wait_for(resume(*wifi, ticket), 5)
        del ticket
        mobile[1].close()
        notify("SSH key exchange complete. Transport switched to Wi-Fi.")
        await duplex(ssh, wifi, initial=False)
    finally:
        if loopback:
            loopback.close()
        if listener:
            listener.close()
        remote.close()
        local.close()


def context(cert, key):
    tls = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    tls.minimum_version = ssl.TLSVersion.TLSv1_3
    tls.num_tickets = 0
    tls.load_cert_chain(cert, key)
    pem = Path(cert).read_text(encoding="ascii").split("-----END CERTIFICATE-----", 1)[0]
    der = ssl.PEM_cert_to_DER_cert(pem + "-----END CERTIFICATE-----")
    return tls, hashlib.sha256(der).hexdigest()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--bind", required=True, type=ipaddress.IPv4Address,
                        help="Specific local IPv4 address reachable from both networks")
    parser.add_argument("--host", help="DNS name or IPv4 to show on the phone")
    parser.add_argument("--port", type=int, default=19443)
    parser.add_argument("--local-port", type=int, default=19222)
    parser.add_argument("--cert", type=Path, required=True)
    parser.add_argument("--key", type=Path, required=True)
    args = parser.parse_args()
    host = args.host or str(args.bind)
    if (args.bind.is_unspecified or args.bind.is_multicast or
            not re.fullmatch(r"[a-zA-Z0-9.-]{1,253}", host) or
            not all(1 <= p <= 65535 for p in (args.port, args.local_port))):
        parser.error("Specify one interface, a host and valid ports")
    tls, pin = context(args.cert, args.key)
    asyncio.run(serve(str(args.bind), args.port, args.local_port, tls,
                      f"{host}:{{port}}#{pin}", lambda msg: print(msg, flush=True)))


if __name__ == "__main__":
    try:
        main()
    except KeyboardInterrupt:
        sys.exit(130)
    except (TimeoutError, asyncio.TimeoutError):
        sys.exit("Connection timed out.")
    except (ValueError, OSError, EOFError, asyncio.LimitOverrunError) as exc:
        sys.exit(f"Connection closed: {exc}")
