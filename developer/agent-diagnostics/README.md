# Agent diagnostics for one approved test device

This is an optional, foreground debugging check for agents, not a client,
installer, watchdog or runtime dependency. It is independent of the software
on the test device. It neither runs user commands nor leaves a usable tunnel
behind. A successful check proves that the route worked **during this run**.

## Preconditions

- Use a trusted workstation, Python 3.9+ (standard library only), OpenSSH
  with `-F none` and `-W`, and recent Android SDK platform-tools on PATH.
  Use a compatible, **already running** local SDK server with `transport_id`
  support. Keep that server stable and reserve the test target for this run.
  The tool checks its loopback version before CLI requests. It does not manage
  the server or protect against another operator restarting it mid-check.
- The approved host must already allow public-key login and TCP forwarding
  to its own loopback device-debugging port. Supply an absolute path to the
  existing client identity; interactive prompts and agent lookup are disabled.
  Use a dedicated known-hosts file with exactly one plain line:
  `alias key-type base64-public-key`. Supply the corresponding SHA256 fingerprint
  independently confirmed out of band. No key fetching or acceptance on first use.
- Know the exact device `ro.serialno` and `ro.product.model`. Never guess from
  the first connected transport. Do not provide credentials as arguments.

## One check

Run from the repository root using your own approved values:

```sh
python3 -B developer/agent-diagnostics/diagnose.py \
  --host "$LAB_IPV4" --ssh-port "$SSH_PORT" --user "$LAB_USER" \
  --identity "$IDENTITY_FILE" --known-hosts "$PIN_FILE" --fingerprint "$TRUSTED_SHA256" \
  --remote-port "$DEVICE_DEBUG_PORT" --serial "$EXPECTED_SERIAL" --model "$EXPECTED_MODEL"
```

`--local-port` defaults to an OS-assigned port. A requested nonzero port must
be unprivileged and free. `--adb-server-port` selects the local SDK server
(default 5037). No device addresses, identities or services are preconfigured.

For bounded recovery add `--attempts 3 --seconds 30 --service "$PAIRED_INSTANCE"`.
The default is **one** SSH attempt, maximum three. The diagnostic work budget
is 5-45 seconds (default 20); local version checks, process shutdown and targeted
cleanup have separate short timeouts. No timers or scheduled jobs are installed.

## Recovery and safety boundaries

1. Bind loopback before touching a forwarded endpoint, reject occupied ports
   and existing transports, and keep the listener bound until cleanup. Bridge
   only one connection to the foreground OpenSSH process via `-W`. Ignore SSH
   config, proxies, global trust and connection sharing. Use the same pinned
   host key even if the network address changes.
2. Use the system `adb` client to connect only to that owned loopback endpoint.
   Address the resulting transport by ID, read only the two identity properties
   and compare both exactly. A rejected key, failed authorization, conflicting
   transport or wrong identity is terminal, never a reason to try another device.
3. Only a timeout may trigger the optional reserve. Supply the exact instance
   in column one of `adb mdns services` **without** a service type suffix.
   Accept exactly one `_adb-tls-connect._tcp` IPv4 record. Require a unique,
   already authorized transport for its service name or endpoint and confirm
   both device properties before reusing the new address for the next pinned
   SSH attempt. A saved pairing without an active transport is insufficient.
   The advertisement never authorizes a new direct ADB connection, pairing,
   scanning, trying nearby addresses or changing any SSH port or trust setting.
4. Other recognized transport losses can retry the same target within budget.
   Close each owned connection before retrying; disconnect only a newly
   established loopback endpoint whose transport ID still matches. Never tear
   down the reserve, touch other mappings, change permissions or network
   settings, request elevated privileges, or stop the SDK server. Unknown
   outcomes do not justify a broad disconnect. Stop the check with Ctrl+C.

One JSON result: exit `0` for `ok` or `recovered` (verified SSH and ADB),
`3` for `reserve-only` (verified existing ADB but SSH still failed), `2` for
failure and `130` for interruption. Invalid CLI syntax uses argparse exit 2.

## Offline tests

```sh
python3 -B -m unittest discover -s developer/agent-diagnostics -p "test_*.py"
```

Tests use a loopback-only fake SDK server and Python process doubles, not
installed `adb` or `ssh`, real host keys, real devices or production services.
They exercise relay I/O, error handling and cleanup, not an SSH implementation.
