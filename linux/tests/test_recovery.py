"""Controlled ADB outage, one successful retry and clean session teardown."""
import asyncio
import os
from pathlib import Path
import shutil
import socket
import subprocess
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import asyncssh
from adb_ssh_tunnel import core
from adb_ssh_tunnel.core import Network, default_config, save_config


def free_port():
    with socket.socket() as sock:
        sock.bind(('127.0.0.1', 0))
        return sock.getsockname()[1]


class FakeAdbServer:
    """Local SDK ADB protocol fixture; it is not an Android adbd."""

    def __init__(self, port):
        self.port = port
        self.server = None
        self.requests = []

    async def start(self):
        assert self.server is None
        self.server = await asyncio.start_server(self._client, '127.0.0.1', self.port)

    async def stop(self):
        server, self.server = self.server, None
        if server is not None:
            server.close()
            await server.wait_closed()

    async def _client(self, reader, writer):
        try:
            count = int(await reader.readexactly(4), 16)
            request = await reader.readexactly(count)
            self.requests.append(request)
            value = {b'host:version': b'0029', b'host:devices-l': b''}.get(request)
            if value is None:
                writer.write(b'FAIL0007invalid')
            else:
                writer.write(b'OKAY' + f'{len(value):04x}'.encode() + value)
            await writer.drain()
        except (asyncio.IncompleteReadError, ConnectionError):
            pass
        finally:
            writer.close()
            try:
                await writer.wait_closed()
            except ConnectionError:
                pass


def openssh_has_mlkem():
    if not shutil.which('ssh'):
        return False
    result = subprocess.run(['ssh', '-Q', 'kex'], capture_output=True, text=True, timeout=5)
    return result.returncode == 0 and 'mlkem768x25519-sha256' in result.stdout.splitlines()


class SshForward:
    """One owned SSH process per attempt, with independently pinned host keys."""

    def __init__(self, ssh_port, target_port, key, known_hosts, backend='openssh'):
        self.ssh_port = ssh_port
        self.target_port = target_port
        self.key = key
        self.known_hosts = known_hosts
        self.local_port = free_port()
        while self.local_port in (self.ssh_port, self.target_port):
            self.local_port = free_port()
        self.process = None
        self.backend = backend

    async def start(self):
        command = [
            'ssh', '-F', os.devnull,
            '-o', 'BatchMode=yes',
            '-o', 'IdentitiesOnly=yes',
            '-o', 'StrictHostKeyChecking=yes',
            '-o', 'ExitOnForwardFailure=yes',
            '-o', 'ConnectTimeout=5',
            '-o', 'LogLevel=ERROR',
            '-o', 'KexAlgorithms=mlkem768x25519-sha256',
            '-o', f'UserKnownHostsFile={self.known_hosts}',
            '-o', f'GlobalKnownHostsFile={os.devnull}',
            '-i', str(self.key),
            '-p', str(self.ssh_port),
            '-N',
            '-L', f'127.0.0.1:{self.local_port}:127.0.0.1:{self.target_port}',
            'adb@127.0.0.1',
        ]
        if self.backend == 'asyncssh':
            command = [sys.executable, str(Path(__file__).with_name('forward_client.py')),
                       str(self.ssh_port), str(self.target_port), str(self.local_port),
                       str(self.key), str(self.known_hosts)]
        self.process = await asyncio.create_subprocess_exec(
            *command, stdin=asyncio.subprocess.DEVNULL,
            stdout=asyncio.subprocess.DEVNULL, stderr=asyncio.subprocess.PIPE)
        await self._wait_forward()

    async def _wait_forward(self):
        deadline = asyncio.get_running_loop().time() + 10
        while True:
            if self.process.returncode is not None:
                message = ''
                if self.process.stderr is not None:
                    message = (await self.process.stderr.read()).decode('utf-8', 'replace').strip()
                raise AssertionError(f'{self.backend} exited {self.process.returncode} '
                                     'before the forward: ' + message)
            try:
                reader, writer = await asyncio.wait_for(
                    asyncio.open_connection('127.0.0.1', self.local_port), 0.5)
            except OSError:
                if asyncio.get_running_loop().time() >= deadline:
                    raise AssertionError('SSH client did not open its local forward')
                await asyncio.sleep(0.02)
            else:
                writer.close()
                await writer.wait_closed()
                return

    async def wait_exit(self, timeout=5):
        return await asyncio.wait_for(self.process.wait(), timeout)

    async def stop(self):
        if self.process is None:
            return
        if self.process.returncode is None:
            self.process.terminate()
            try:
                await asyncio.wait_for(self.process.wait(), 5)
            except asyncio.TimeoutError:
                self.process.kill()
                await self.process.wait()


@unittest.skipUnless(os.name == 'posix', 'POSIX process teardown is required')
class ConnectionRecoveryTest(unittest.IsolatedAsyncioTestCase):
    async def asyncSetUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        root = Path(self.tmp.name)
        self.directory = root / 'config'
        self.runtime = root / 'runtime'
        self.key = asyncssh.generate_private_key('ssh-ed25519')

        # An ephemeral ADB port keeps the test away from a real SDK server on 5037.
        self.adb_port = free_port()
        saved_adb_port = core.ADB_PORT
        core.ADB_PORT = self.adb_port
        self.addCleanup(setattr, core, 'ADB_PORT', saved_adb_port)
        self.adb = FakeAdbServer(self.adb_port)
        await self.adb.start()
        self.addAsyncCleanup(self.adb.stop)

        self.network = Network('wifi:Recovery', '127.0.0.1', 'test0')
        self.ssh_port = free_port()
        while self.ssh_port == self.adb_port:
            self.ssh_port = free_port()
        self.cfg = default_config() | {
            'enabled': True,
            'port': self.ssh_port,
            'allow': [self.network.identity],
            'keys': [self.key.export_public_key().decode()],
        }
        save_config(self.cfg, self.directory)
        self.gateway = core.Gateway(self.directory, self.runtime, lambda: self.network)
        self.addAsyncCleanup(self.gateway.close)
        self.assertEqual('listening', (await self.gateway.tick())['state'])

        self.key_path = root / 'id_ed25519'
        self.key_path.write_bytes(self.key.export_private_key('openssh'))
        self.key_path.chmod(0o600)
        self.known_hosts = root / 'known_hosts'
        self.known_hosts.write_text(
            f'[127.0.0.1]:{self.ssh_port} '
            + self.gateway.key().export_public_key('openssh').decode().strip() + '\n')
        self.clients = []

    async def connect_client(self):
        client = SshForward(self.ssh_port, self.adb_port, self.key_path, self.known_hosts,
                            self.backend)
        self.clients.append(client)
        self.addAsyncCleanup(client.stop)
        await client.start()
        return client

    async def adb_version(self, local_port):
        reader, writer = await asyncio.wait_for(
            asyncio.open_connection('127.0.0.1', local_port), 2)
        try:
            writer.write(b'000chost:version')
            await writer.drain()
            return await asyncio.wait_for(reader.readexactly(12), 2)
        finally:
            writer.close()
            await writer.wait_closed()

    def assert_port_free(self, port):
        # SO_REUSEADDR ignores TIME_WAIT but still refuses a live listener.
        with socket.socket() as probe:
            probe.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
            probe.bind(('127.0.0.1', port))

    async def test_adb_outage_and_retry_keep_one_session_then_release_ports(self):
        if not openssh_has_mlkem():
            self.skipTest('OpenSSH 9.9+ with ML-KEM is required; AsyncSSH recovery still runs')
        self.backend = 'openssh'
        await self.exercise_recovery()

    async def test_asyncssh_adb_outage_and_retry(self):
        self.backend = 'asyncssh'
        await self.exercise_recovery()

    async def exercise_recovery(self):
        observed = [('listening', 0)]

        first = await self.connect_client()
        self.assertEqual(b'OKAY00040029', await self.adb_version(first.local_port))
        state = await self.gateway.tick()
        self.assertEqual(1, state['connections'], state)
        self.assertEqual(1, len(self.gateway.connections))
        first_connection = next(iter(self.gateway.connections))
        observed.append((state['state'], state['connections']))

        await self.adb.stop()
        state = await self.gateway.tick()
        self.assertEqual('adb_unavailable', state['state'])
        self.assertEqual(0, state['connections'], state)
        await asyncio.wait_for(first_connection.wait_closed(), 2)
        self.assertEqual(set(), self.gateway.connections)
        self.assertIsNotNone(await first.wait_exit())
        self.assertIn(b'host:version', self.adb.requests)
        observed.append((state['state'], state['connections']))

        await self.adb.start()
        state = await self.gateway.tick()
        self.assertEqual('listening', state['state'])
        self.assertEqual(0, state['connections'], state)
        self.assertEqual(set(), self.gateway.connections)
        observed.append((state['state'], state['connections']))

        second = await self.connect_client()
        self.assertEqual(b'OKAY00040029', await self.adb_version(second.local_port))
        state = await self.gateway.tick()
        self.assertEqual('listening', state['state'])
        self.assertEqual(1, state['connections'], state)
        self.assertEqual(1, len(self.gateway.connections))
        self.assertIsNotNone(first.process.returncode)
        second_connection = next(iter(self.gateway.connections))
        self.assertNotEqual(first_connection, second_connection)
        observed.append((state['state'], state['connections']))

        await second.stop()
        await asyncio.wait_for(second_connection.wait_closed(), 2)
        state = await self.gateway.tick()
        self.assertEqual(0, state['connections'], state)
        self.assertEqual(set(), self.gateway.connections)
        observed.append((state['state'], state['connections']))

        await self.gateway.close()
        self.assertIsNone(self.gateway.listener)
        self.assertEqual(set(), self.gateway.connections)
        self.assert_port_free(self.ssh_port)
        await self.adb.stop()
        self.assert_port_free(self.adb_port)
        for client in self.clients:
            self.assertIsNotNone(client.process.returncode)
            self.assert_port_free(client.local_port)

        self.assertEqual([
            ('listening', 0),
            ('listening', 1),
            ('adb_unavailable', 0),
            ('listening', 0),
            ('listening', 1),
            ('listening', 0),
        ], observed)
        print('recovery states:', observed, 'ports: free',
              'client exit codes:', [client.process.returncode for client in self.clients])


if __name__ == '__main__':
    unittest.main()
