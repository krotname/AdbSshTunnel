# Connecting again after a network change

## Phone and laptop

No Internet service, gateway, agent, cloud account or special desktop client is required. Use a network that allows communication between your devices. Install current Android Platform Tools and an OpenSSH client with the key exchange required by the [SSH policy](POST_QUANTUM.md). Follow the [first connection steps](../README.md) to authorize your own key and pair Android if necessary. Keep the private key on the laptop.

1. Approve the physical network in the app and turn the service on. Use the Wi-Fi address shown in the app. Verify the SSH host fingerprint on the phone **before** trusting it. Keep the same verified public key under a stable local alias, e.g. `my-phone` in `known_hosts`.
2. Configure a host in your existing OpenSSH config. `PHONE_ADDRESS` is the current IP or a stable local DNS name. `USER` and the identity file match your working connection. This is a client setting, not a server to deploy.

```sshconfig
Host my-phone
    HostName PHONE_ADDRESS
    User USER
    Port 19191
    HostKeyAlias my-phone
    StrictHostKeyChecking yes
    IdentitiesOnly yes
    IdentityFile ~/.ssh/phone
    ExitOnForwardFailure yes
    LocalForward 127.0.0.1:15555 127.0.0.1:5555
    ConnectionAttempts 3
    ConnectTimeout 5
```

3. Run `ssh -N my-phone`. In another terminal run `adb connect 127.0.0.1:15555`. Check the serial and model before sending commands. The loopback target stays fixed even when Android picks a different Wireless Debugging port. Do not expose the local forward on all interfaces.

## What recovers automatically

- The phone re-evaluates allowed interfaces, listens for local Android service updates, and checks the new ADB endpoint before forwarding. Lost permission, explicit stop, guest mode and VPN approval take priority. A denied network does not become allowed.
- Unexpected listener failures have a finite 1, 2, 4, 8 second retry budget. A minute of stable operation restores the budget lazily. Use Retry after exhaustion. The short local journal contains event types, not addresses, credentials or traffic.
- When physical SSH is available but ADB is not, only an authenticated `GET /v1/recovery/status` through virtual destination `127.0.0.1:19192` is available. It requires the control bearer token. No shell, settings, remote start, key changes or ADB in this state. The VPN-only endpoint remains separate. Reconnect when the mode changes.
- A phone cannot restart a terminated process on your laptop. Standard OpenSSH retries initial connection, not an established stream. For unattended reconnection, use the reconnect/restart-on-failure option in your existing SSH client or user-session supervisor. Repeat `adb connect` if the local transport disappeared. Never weaken host checking. A stopped process, revoked pairing, disabled debugging, a sleeping system or a blocked Wi-Fi path can require local action.

## New Wi-Fi address

On Android 13+ the owner can opt into the `_adbssh._tcp` DNS-SD announcement in Diagnostics. It is off by default. It advertises an opaque service name and the SSH port only on a currently permitted Wi-Fi network. Other peers there can observe the announcement. Do not enable it on untrusted networks. Disable it to withdraw the service.

Use a standard DNS-SD browser on the same link, for example `dns-sd -B _adbssh._tcp local.` followed by `dns-sd -L SERVICE _adbssh._tcp local.` on macOS, or `avahi-browse -rt _adbssh._tcp` on Linux. Resolve the resulting host, not the service instance name. Keep the same pinned key even if the address changes. DNS-SD is a hint, never identity proof. Multicast may be filtered; use the phone display or a DHCP reservation in that case. No fallback to other interfaces or port scanning.

## Independent test tooling

The [developer utility](../developer/agent-diagnostics/README.md) is exclusively for agents diagnosing an authorized bench. It uses stock commands and explicit test inputs, not the app protocol. It is not shipped as an app component, supervisor, release asset or user prerequisite.
