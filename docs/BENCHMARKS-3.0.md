# 3.0.0 hardware measurements

Measured on 10 December 2026. Both devices negotiated
`mlkem768x25519-sha256` with `chacha20-poly1305@openssh.com` and no
compression. Hybrid post-quantum key exchange protects session key
establishment; authentication still uses the existing Ed25519 keys.

| Device and transfer | Previous | 3.0.0 | Change |
| --- | ---: | ---: | ---: |
| Pixel 6 Pro, upload | 11.07 MiB/s | 10.87 MiB/s | -1.8% |
| Pixel 6 Pro, download | 14.61 MiB/s | 14.79 MiB/s | +1.2% |
| OnePlus 6T, upload | 8.84 MiB/s | 10.21 MiB/s | +15.5% |
| OnePlus 6T, download | 3.39 MiB/s | 4.51 MiB/s | +33.2% |

Pixel: six alternating old/new pairs, 32 MiB incompressible files, real
ADB push/pull with ADB compression disabled. The old 2.9.0 and candidate
3.0.0 native servers ran in the same temporary harness against the same
Android ADB daemon. All received bytes matched. Individual Wi-Fi runs
varied substantially (roughly 8–16 MiB/s); the small median difference
does not demonstrate a Pixel speed improvement or guarantee no regression
on other networks. Earlier separate production-app runs also varied.

OnePlus: three pairs per version, the real Linux Gateway from 2.6.0
versus 3.0.0, 32 MiB files through an isolated disk-I/O fixture behind
the SSH tunnel. This measures SSH forwarding and file I/O, not Android
ADB filesync. All received bytes matched. The installed production
Gateway also passed an actual ADB server-version request and device-list
request. Its local SDK server had no attached devices.

The initial production comparisons on both devices completed 40/40
parallel command or fixture requests. Final Pixel security checks accepted
both advertised hybrid KEX families and rejected classical-only KEX,
password authentication, shell sessions and a forbidden forwarding target.
The OnePlus production checks accepted ML-KEM and rejected classical-only
KEX, passwords, sessions and a forbidden target known to be listening.

The native release build now optimizes the existing Dropbear, LibTomCrypt
and LibTomMath targets with `-O3`; channel receive windows are 4 MiB.
No custom cryptography, CPU-specific instruction requirement or compression
was introduced. A forced AES-128-GCM comparison was slower on this Pixel,
so ChaCha20 remains appropriate for bulk encryption here.

These are Wi-Fi measurements. Pixel USB was not connected and no mobile
SIM route was available; USB, Beeline static-IP failover and mobile
throughput are not verified by this release experiment.
