"""Process-level post-quantum forward for runners whose system OpenSSH predates ML-KEM."""
import asyncio
import sys

import asyncssh


async def main():
    ssh_port, target_port, local_port = map(int, sys.argv[1:4])
    key, known_hosts = sys.argv[4:6]
    async with asyncssh.connect(
            '127.0.0.1', port=ssh_port, username='adb', client_keys=[key],
            known_hosts=known_hosts, kex_algs=['mlkem768x25519-sha256'],
            compression_algs=['none'], config=None) as connection:
        listener = await connection.forward_local_port(
            '127.0.0.1', local_port, '127.0.0.1', target_port)
        try:
            await connection.wait_closed()
        finally:
            listener.close()
            await listener.wait_closed()


if __name__ == '__main__':
    asyncio.run(main())
