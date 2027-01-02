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

## SSH did not start

An enabled Wireless Debugging switch is not proof that the SSH server started. Check the error details and the last failure category before retrying. `POLICY` means Android refused physical network selection; review the VPN or device policy with its owner. A VPN address by itself does not prove a policy denial. `NETWORK` or `ADDRESS` points to an unavailable network or binding; `BUSY` means the listening port is in use. Do not disable debugging. For [agent-assisted updates](AGENT_UPDATE.md), keep independent recovery unless the client confirms eligibility for an SSH-only upgrade. Do not reinstall to fix a network policy denial.

If a paired independent USB connection is available, `adb -s SERIAL shell dumpsys activity service name.krot.adbsshtunnel/com.hardbacknutter.sshd.SshdService` shows `ssh_last_failure` and `consecutive_failures`. The `AdbSshTunnel` log tag contains bounded failure categories; do not share unfiltered system logs. The service does not change the VPN, bypass system restrictions or listen on a wildcard address. After a routing failure, a new default route permits one further attempt while access remains allowed.

## One router, two bands

An access point can move a phone between 2.4 and 5 GHz without changing the SSID, local IP or even the Android network handle. On non-root Android, the tunnel uses system Wi-Fi events to notice radio changes, verifies local Wireless Debugging again and refreshes discovery during a short bounded window. Changes in signal strength alone do not restart SSH. If the verified port changes while the allowed binding stays valid, new SSH forwarding channels read the new port. An already broken transport needs a fresh connection. The laptop never needs to guess the internal port.

Physical Wi-Fi listeners select the approved Android network before binding. This does not change the default network, turn off a VPN or override Android restrictions. If the system blocks that network, a service announcement is withheld. A working loopback test alone does not prove LAN reachability. Verify a new command from the laptop after each direction of the transition.

A hidden Wi-Fi identity, missing radio events, disabled system debugging, missing local service announcements or isolation between clients can prevent recovery. Do not whitelist unknown networks or rotate your keys to diagnose a timeout.

## The Wi-Fi rule is allowed but SSH is closed

An allowed name is a rule, not proof that SSH is listening. If Android hides the name from the background service, the listener closes rather than accepting an unverified network. Open the app to let the service observe the network again. For access while the screen is off, check system Location and the app location permission (Allow all the time). The app reads network identity, not GPS coordinates. Do not add an unknown network or allow all networks.

## New Wi-Fi address

On Android 13+ the owner can opt into the `_adbssh._tcp` DNS-SD announcement in Diagnostics. It is off by default. It advertises an opaque service name and the SSH port only on a currently permitted Wi-Fi network. Other peers there can observe the announcement. Do not enable it on untrusted networks. Disable it to withdraw the service.

Use a standard DNS-SD browser on the same link, for example `dns-sd -B _adbssh._tcp local.` followed by `dns-sd -L SERVICE _adbssh._tcp local.` on macOS, or `avahi-browse -rt _adbssh._tcp` on Linux. Resolve the resulting host, not the service instance name. Keep the same pinned key even if the address changes. DNS-SD is a hint, never identity proof. Multicast may be filtered; use the phone display or a DHCP reservation in that case. No fallback to other interfaces or port scanning.

## Independent test tooling

The [developer utility](../developer/agent-diagnostics/README.md) is exclusively for agents diagnosing an authorized bench. It uses stock commands and explicit test inputs, not the app protocol. It is not shipped as an app component, supervisor, release asset or user prerequisite.
