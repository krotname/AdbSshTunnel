# Bluetooth PAN and Wi-Fi, 10 December 2026

Devices: Pixel 6 Pro (Android, Bluetooth tethering server) and OnePlus 6T
(Kali Linux, NetworkManager PAN client). The PAN used `bt-pan` / `bnep0`;
Wi-Fi remained the management route and default route. Data was random,
compression disabled, and every received file was checked byte for byte.

## Direct link comparison

The same unprivileged TCP file fixture on OnePlus received and returned a
1 MiB file, three times per direction. Timing ran on Pixel, excluding Windows
management round trips. These figures measure the link and file I/O, without
SSH, and are not Linux Gateway SSH throughput.

| Link | Pixel to OnePlus, median MiB/s | OnePlus to Pixel, median MiB/s | Parallel probes | Maximum probe latency |
|---|---:|---:|---:|---:|
| Bluetooth PAN | 0.152 | 0.138 | 40/40 | 1.176 s |
| Wi-Fi | 2.241 | 2.363 | 40/40 | 0.073 s |

Wi-Fi was 14.8 and 17.1 times faster in this experiment. Both links preserved
the file contents and stayed connected during the measured transfers and load.
Three small samples do not establish long-duration reliability or a universal
radio throughput limit.

## Pixel application SSH and ADB

A separate comparison used the deployed 3.0.0 Pixel SSH server, pinned host
keys, ML-KEM768-X25519, no SSH compression, and SDK ADB file sync with `-Z`.
Windows reached Pixel through a management SSH hop on OnePlus. Each direction
used three 1 MiB transfers, with 40 parallel ADB commands during bulk transfer.

| Pixel route | Upload median MiB/s | Download median MiB/s | Commands | Maximum command latency |
|---|---:|---:|---:|---:|
| Bluetooth PAN | 0.0205 | 0.0329 | 40/40 | 23.909 s |
| Wi-Fi | 0.3515 | 0.2209 | 40/40 | 3.733 s |

These values include the management hop and ADB overhead and must not be
compared directly with the earlier direct Wi-Fi results in `BENCHMARKS-3.0.md`.
The 3.1.0 changes do not change the cryptographic or forwarding data path.

## Recovery and limitations

A controlled PAN disconnect preserved Wi-Fi management and its default route.
An independently scheduled NetworkManager reconnect reached Bluetooth link
activation, but Pixel did not supply a DHCP lease. The native Android Bluetooth
tethering switch still appeared enabled. Switching that native setting off
and on, then reactivating the same PAN profile, restored the addresses and
connectivity. Automatic PAN recovery therefore did not pass this test.

This is recorded as an Android tethering recovery limitation, not a repaired
application defect. No USB or cellular throughput was measured on these two
devices. OnePlus is a Linux phone; its fixture is not an Android filesync test.

The release fixes a separate application bug: NetworkManager identifies a
Bluetooth device by MAC address, while its IP interface is `bnep0`. Linux now
uses the active IP interface and connection UUID consistently, including the
Snap D-Bus path, and keeps missing identities closed.
