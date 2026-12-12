"""The JVM speaks the actual Android relay protocol to the Python helper on loopback."""
import asyncio
import io
import os
from pathlib import Path
import re
import struct
import subprocess
import tempfile
import unittest
from unittest.mock import patch

import guest_wifi as helper


class Sink(io.BytesIO):
    async def drain(self):
        pass


def stream(data):
    reader = asyncio.StreamReader()
    reader.feed_data(data)
    reader.feed_eof()
    return reader


def packet(kind):
    return struct.pack(">IBB", 12, 10, kind) + bytes(10)


BANNER = b"SSH-2.0-guest\r\n"


class Boundary(unittest.IsolatedAsyncioTestCase):
    async def test_preserve_tail(self):
        data = BANNER + packet(20) + packet(30) + packet(21)
        reader, sink = stream(data + b"encrypted"), Sink()
        await helper.exchange(reader, sink)
        self.assertEqual(data, sink.getvalue())
        self.assertEqual(b"encrypted", await reader.read())

    async def test_invalid(self):
        for data in (b"HTTP/1.1\n", b"x" * 256 + b"\n", BANNER + packet(21),
                     BANNER + b"\xff" * 4, BANNER + packet(20)[:7],
                     BANNER + packet(20) * 65, BANNER + struct.pack(">IB", 12, 1) + bytes(11)):
            with self.subTest(data=data[:15]), self.assertRaises((EOFError, ValueError)):
                await helper.exchange(stream(data), Sink())

    async def test_proof(self):
        for value in (bytes(32), bytes(12)):
            sink = Sink()
            with self.assertRaises((EOFError, ValueError)):
                await helper.resume(stream(value), sink, b"a" * 32)
            self.assertEqual(b"", sink.getvalue())

    async def test_gate(self):
        gate = helper.Gate()
        early = Sink()
        gate.accept(None, early)
        self.assertTrue(early.closed)
        first, duplicate = Sink(), Sink()
        slot = gate.arm()
        gate.accept(None, first)
        gate.accept(None, duplicate)
        self.assertIs(first, (await slot)[1])
        self.assertTrue(duplicate.closed)
        gate.close()
        self.assertTrue(first.closed)


class Transport(unittest.IsolatedAsyncioTestCase):
    @classmethod
    def setUpClass(cls):
        cls.tmp = tempfile.TemporaryDirectory()
        cls.addClassCleanup(cls.tmp.cleanup)
        d = Path(cls.tmp.name)
        root = Path(__file__).resolve().parents[1]
        subprocess.run(["javac", "-d", d, root / "tools/HandoffFixture.java",
                        root / "app/src/main/java/name/krot/adbsshtunnel/HandoffTransport.java"],
                       check=True, timeout=20)
        subprocess.run(["openssl", "req", "-x509", "-newkey", "ec", "-pkeyopt",
                        "ec_paramgen_curve:P-256", "-nodes", "-days", "1", "-subj", "/CN=localhost",
                        "-keyout", d / "key.pem", "-out", d / "cert.pem"], check=True, timeout=10)
        cls.tls, cls.pin = helper.context(d / "cert.pem", d / "key.pem")

    async def phone(self, address, ssh_port):
        proc = await asyncio.create_subprocess_exec(
            "java", "-cp", self.tmp.name, "name.krot.adbsshtunnel.HandoffFixture",
            address, str(ssh_port), stdout=asyncio.subprocess.PIPE, stderr=asyncio.subprocess.PIPE)
        async def cleanup():
            if proc.returncode is None:
                proc.kill()
                await proc.wait()
        self.addAsyncCleanup(cleanup)
        return proc

    async def test_wrong_pin_never_opens_ssh(self):
        opened = []
        def accept(_, writer):
            opened.append(True)
            writer.close()
        local = await asyncio.start_server(accept, "127.0.0.1", 0)
        tls = await asyncio.start_server(accept, "127.0.0.1", 0, ssl=self.tls)
        try:
            address = f"127.0.0.1:{tls.sockets[0].getsockname()[1]}#" + "0" * 64
            proc = await self.phone(address, local.sockets[0].getsockname()[1])
            out, err = await asyncio.wait_for(proc.communicate(), 8)
            self.assertIn(b"certificate mismatch", err)
            self.assertFalse(out)
            self.assertFalse(opened)
        finally:
            tls.close()
            local.close()

    async def test_rejected_wifi_never_falls_back(self):
        # Stand in for the two SSH endpoints only. The actual Android relay
        # and both pinned TLS links must close if the second leg is refused.
        transcript = BANNER + packet(20) + packet(21)
        post_keys = b"must not use the mobile socket"
        local = asyncio.Queue()
        paths = asyncio.Queue()
        def capture(queue):
            return lambda r, w: queue.put_nowait((r, w))
        server = await asyncio.start_server(capture(local), "127.0.0.1", 0)
        self.addCleanup(server.close)
        tls = await asyncio.start_server(capture(paths), "127.0.0.1", 0, ssl=self.tls)
        self.addCleanup(tls.close)
        address = f"127.0.0.1:{tls.sockets[0].getsockname()[1]}#" + self.pin
        proc = await self.phone(address, server.sockets[0].getsockname()[1])
        async with asyncio.timeout(10):
            cell, mobile_out = await paths.get()
            self.addCleanup(mobile_out.close)
            ssh, ssh_out = await local.get()
            self.addCleanup(ssh_out.close)
            ssh_out.write(transcript + post_keys)
            mobile_out.write(transcript)
            for source in (cell, ssh):
                self.assertEqual(await source.readexactly(len(transcript)), transcript)
            ticket = os.urandom(32)
            mobile_out.write(ticket)
            wifi, wifi_out = await paths.get()
            self.addCleanup(wifi_out.close)
            self.assertEqual(await wifi.readexactly(32), ticket)
            wifi_out.write(b"\x00")
            out, err = await proc.communicate()
            self.assertEqual(out.splitlines(), [b"keys"])
            self.assertIn(b"Handoff rejected", err)
            self.assertNotEqual(proc.returncode, 0)
            self.assertEqual(await cell.read(), b"")
            self.assertEqual(await ssh.read(), b"")
            self.assertTrue(paths.empty())

    async def test_same_ssh_and_data(self):
        import asyncssh
        client_key = asyncssh.generate_private_key("ssh-ed25519")
        host_key = asyncssh.generate_private_key("ssh-ed25519")
        sessions, legs = [], []

        class Server(asyncssh.SSHServer):
            def connection_made(self, conn):
                sessions.append(conn)

            def public_key_auth_supported(self):
                return True

            def validate_public_key(self, username, key):
                return key == client_key.convert_to_public()

        async def echo(process):
            process.stdout.write(await process.stdin.read())
            process.exit(0)

        server = await asyncssh.listen("127.0.0.1", 0, server_factory=Server,
                                       server_host_keys=[host_key], process_factory=echo, encoding=None)
        self.addCleanup(server.close)
        messages = asyncio.Queue()
        orig = helper.Gate.accept

        def record(gate, reader, writer):
            if writer.get_extra_info("ssl_object"):
                legs.append(writer.get_extra_info("peername")[0])
            orig(gate, reader, writer)

        # A sandboxed CI uid may have no passwd entry. AsyncSSH resolves the
        # local name even when the remote username is explicitly supplied.
        with patch.dict(os.environ, LOGNAME="fixture"), patch.object(helper.Gate, "accept", record):
            bridge = asyncio.create_task(helper.serve("127.0.0.1", 0, 0, self.tls,
                                                      "127.0.0.1:{port}#" + self.pin, messages.put_nowait))
            self.addCleanup(bridge.cancel)
            greeting = await asyncio.wait_for(messages.get(), 3)
            port = int(re.search(r"127\.0\.0\.1:(\d+)", greeting)[1])

            async def use():
                async with asyncssh.connect("127.0.0.1", port=port, username="fixture",
                                            known_hosts=([host_key.convert_to_public()], [], []),
                                            client_keys=[client_key], agent_path=None, encoding=None) as ssh:
                    for size in (33, 262144, 17):
                        data = os.urandom(size)
                        result = await ssh.run("echo", input=data, check=True)
                        self.assertEqual(result.stdout, data)

            request = asyncio.create_task(use())
            self.addCleanup(request.cancel)
            endpoint = asyncio.create_task(messages.get())
            self.addCleanup(endpoint.cancel)
            done, _ = await asyncio.wait((endpoint, request, bridge), timeout=5,
                                         return_when=asyncio.FIRST_COMPLETED)
            for task in (bridge, request):
                if task in done:
                    task.result()
                    self.fail("SSH stopped before the mobile connection")
            self.assertIn(endpoint, done, "TLS endpoint not ready")
            address = endpoint.result()
            proc = await self.phone(address, server.get_port())
            try:
                await asyncio.wait_for(request, 15)
                await asyncio.wait_for(bridge, 5)
            except Exception:
                if proc.returncode is not None:
                    print((await proc.stderr.read()).decode()[:500])
                raise
            self.assertEqual(legs, ["127.0.0.2", "127.0.0.3"])
            self.assertEqual(len(sessions), 1)
            self.assertEqual((await asyncio.wait_for(proc.stdout.read(), 4)).splitlines(), [b"keys", b"wifi"])


if __name__ == "__main__":
    unittest.main()
