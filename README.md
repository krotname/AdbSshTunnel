# <img src="linux/packaging/name.krot.adbsshtunnel.linux.svg" width="52" height="52" align="absmiddle" alt=""> ADB SSH Tunnel

**English** · [Русский](README.ru.md)

### Let your AI agent work with your Android — over Wi-Fi or USB.

**📋 Copy a prompt for your AI**

Use the copy button at the top right of this block, then send the text to your AI agent.

```text
Help set up autonomous access to my Android over Wi-Fi or USB.
Use ADB SSH Tunnel and its official instructions:
https://github.com/krotname/AdbSshTunnel/blob/main/README.md

Complete the available setup steps on my trusted computer yourself.
First inspect connected devices and identify the intended phone precisely.
If several devices are present or the connection method is unclear, ask me.

Preserve the only working path. Identify what each forward leads to. Never cycle the
tile, debugging or Wi-Fi to diagnose a missing port. Read docs/AGENT_UPDATE.md
before upgrading. Require a verified independent path for network changes
and first upgrades. Only a matching VERIFIED client record permits a later
SSH-only upgrade under the owner’s policy. Never force a reinstall.
Check the current connect port before asking for pairing again.

For Wi-Fi, use ADB SSH Tunnel with a dedicated SSH key, verify the server's
host key and allow only trusted networks. Keep the private key on the
computer and add only the public key to the phone. Do not expose ADB
or SSH to the internet or disable ADB authentication.

For USB, use standard Android ADB and have me authorize this computer
on the phone. USB access does not require an SSH tunnel.

When a phone action is needed, give me a short, precise instruction,
such as approving USB debugging or completing pairing. Do not bypass
Android confirmations, obtain root or reset the device.

Verify the connection with a safe ADB command, report the phone model
and selected connection method, then carry out my tasks autonomously
within the authorized scope. Install or remove apps, read personal data
and change settings only as part of my specific requests.
```

Give an AI agent on your trusted computer the connection it needs to carry out
your Android tasks: install and test apps, inspect the screen, run ADB commands
and collect diagnostics. Once you set up and authorize access, the agent can
work autonomously without you relaying each command.

Use encrypted, key-only SSH over Wi-Fi, or Android's authorized USB debugging
connection over a cable. You choose the trusted computer, SSH keys and networks
that can reach the tunnel.

**[Download APK](https://github.com/krotname/AdbSshTunnel/releases/latest)** ·
[Setup guide](docs/USAGE.md) ·
[Ask a question](https://github.com/krotname/AdbSshTunnel/issues)

**Android 10+** · **armeabi-v7a / arm64-v8a / x86_64** · **Version 4.1.1** · **GPL-3.0**

[Update over SSH](docs/AGENT_UPDATE.md) with a signed APK and explicit approval. The first upgrade needs an independent recovery path; later upgrades can run without USB on a verified profile. An identical APK returns `ALREADY_CURRENT` without installing.

## One phone and a laptop. No server.

Use standard OpenSSH and `adb` on an allowed network. Android restores the listener and verifies the new local ADB port. A broken TCP stream cannot be resumed: reconnect the client. See [recovery and limitations](docs/RECOVERY.md).

The [separate developer tool](developer/agent-diagnostics/README.md) is **only for agents diagnosing a test bench**. It is not an app client, has no integration with the app and is not installed or required by it.

**Connection diagnostics** shows the last known network, ADB and local SSH results separately. Opening it does not restart the tunnel. After Wi-Fi or VPN changes, verify remote access from your computer too.

**Keep your connection.** The Quick Settings tile shows whether the tunnel is enabled; read the subtitle to check readiness. Tap once to start. Stopping from the tile requires confirmation. If the port is missing, leave Wireless Debugging on and use **Try again**. Replacing the APK interrupts SSH. Starting with 4.1.0, Android can restart a previously enabled tunnel. Keep a recovery path for the first upgrade and verify a new login afterwards.

3.0 requires hybrid post-quantum SSH key exchange. Use OpenSSH 9.9+ for
ML-KEM-768/X25519; Android also accepts SNTRUP761/X25519. Existing host and
client keys are retained. See [compatibility and performance](docs/POST_QUANTUM.md).

![AI agent on your computer → Android over Wi-Fi or USB → authorized ADB tasks](docs/images/overview.svg)

## Set the task. Let the agent handle the commands.

For example: “Install the test build, open the app, take a screenshot and collect
the error log.” Use your existing AI agent and Android automation tools on the
computer; ADB SSH Tunnel provides the connection to the phone.

| Connection | How the agent reaches your Android |
|---|---|
| Wi-Fi | ADB SSH Tunnel forwards this phone's local ADB through encrypted SSH, with your imported public key and network rules. |
| USB cable | The agent uses Android's built-in USB debugging after you approve the computer on the phone. SSH is not required for this path. |

On compatible rooted phones, the app can also keep USB debugging enabled and
preserve approved ADB keys. New computers still require Android authorization.

## Access stays under your control

- **Your keys:** SSH accepts imported public keys only. Your private key stays on the computer; verify the phone's SSH host key before connecting.
- **Your networks:** choose allowed Wi-Fi networks and block unwanted ones. You can stop the SSH tunnel from the app.
- **One tunnel target:** SSH forwarding reaches only this phone's local ADB; SSH shell sessions and other forwarding targets are disabled.

ADB is powerful: an authorized agent can run shell commands, install apps and
access data available to ADB. Give access only to a trusted computer and agent,
and set the agent's action permissions accordingly. Initial Android authorization,
pairing and any later confirmation prompts still need the owner's involvement.

## What you get

| Feature | How it helps |
|---|---|
| [VPN only (Android)](docs/USAGE.md#vpn-only) | Confirm the current home VPN on the phone. Read minimal status from your LAN even when Android has stopped ADB. Requires an inbound route, one usable IPv4 or IPv6 address and kernel support for interface binding. |
| Wireless Debugging without root | Pair with Android's ADB; the app discovers its current local connect port. |
| Android 10 without root | Activate ADB once over USB after each reboot; the app tunnels the RSA-authenticated local ADB endpoint. |
| Root ADB mode (full and RuStore builds) | Use the protected native root controller on a supported rooted device. |
| Keep USB debugging (root) | Restore USB ADB and keep approved keys from expiring; new computers still need Android RSA confirmation. |
| Key-only SSH | Keep the private key on your computer; import only its OpenSSH public key. |
| Rotate the server key | In **More → Server public key**, tap **Rotate server key** to replace the phone's SSH host key pair in one step. Existing clients must verify and save the new fingerprint. |
| Per-network access | Separate Wi-Fi SSID, mobile operator and Bluetooth PAN allowlists and blocklists; blocked entries win. |
| Bluetooth PAN transport | Accept SSH over a Bluetooth PAN interface after you allow that interface; closed by default. |
| Control API and CLI | Loopback JSON API described by OpenAPI, with a host CLI for status, rules, keys, USB, Bluetooth, ADB mode, diagnostics and language. |
| Status at a glance | One Connections card for Wi-Fi, mobile, Bluetooth and USB, a tunnel switch, connection details, diagnostics and a Quick Settings tile. |
| Five languages | In More, tap a flag for English, Russian, German, Spanish or Simplified Chinese. Tap the globe to follow the system language. |
| Background use on Android | Leave SSH and ADB connected. The app lets the CPU sleep after 5 seconds without ADB data on battery or 8 seconds while charging. For scripts with long silent periods, use the [desktop helper](docs/USAGE.md#silent-scripts). |

No account, advertising, in-app purchases or analytics SDKs. Settings, network
rules and imported public keys stay on the device. See the [privacy policy](docs/PRIVACY.md)
([English](docs/PRIVACY.en.md)). The Huawei AppGallery build asks for explicit
acceptance of the policy before the first use and includes a policy link in **More**.

## Connections card

One card on the home screen lists four connections with the same row anatomy:
icon, name, state and one action.

| Row | What it shows and does |
|---|---|
| Wi-Fi | Current network name and address with its state; the action allows, revokes, identifies or opens setup for that network. |
| Mobile network | Current operator (PLMN) and address; the action allows or revokes that operator. |
| Bluetooth | Adapter state and paired-device count; the action opens Android pairing settings or asks to enable Bluetooth. |
| USB debugging | Actual Android USB debugging state; the action switches it or opens Developer options. |

State is also carried by text colour: green for connected or allowed, attention
for a row that needs a step, grey for switched off. A transport without a network
keeps one calm placeholder row, so the card does not jump. The card does not
change when the tunnel is switched.

## USB debugging on/off

In the Connections card the **USB debugging** row shows the actual Android state
and switches it with one button. Root management or an already granted Full
system permission can switch it; otherwise it opens Developer options. Turning it off stops its USB hold, not charging or
the SSH network policy. It never removes approved Android keys.

## Chrome CDP

Open **Chrome CDP** on the main screen for USB or SSH/Wi-Fi instructions, or use the
[desktop CDP client](tools/chrome-cdp.py). Inspect and automate stable Chrome tabs
through authenticated ADB, without root or a new network port on the phone.
[Setup, discovery and cleanup →](docs/CHROME_CDP.md)

## Connect without root

On Android 10 without root, first enable USB debugging, connect the phone to a
trusted computer, approve its RSA key and run `adb -d tcpip 5555`. Select
**ADB after USB activation (Android 10)** in the app. Repeat USB activation after
each phone reboot. This opens Android's ADB port 5555 on the network as well;
use only a trusted network. Without root the app cannot firewall that port.
Run `adb usb` from the connected computer when finished to close network ADB.
SSH keys and Android RSA authorization remain required; TLS pairing is available
only on Android 11+. The app refuses a legacy ADB daemon that accepts connections
without RSA authentication.

You need an Android 10+ phone, a computer with `adb` and an OpenSSH client,
and a network path from the computer to the phone. Start on trusted Wi-Fi.

1. Install the APK from [GitHub Releases](https://github.com/krotname/AdbSshTunnel/releases/latest).
2. On Android 11+, enable **Developer options → Wireless debugging** on the phone. Use the pairing address and port shown by Android:

   ```sh
   adb pair PHONE_IP:PAIR_PORT
   ```

3. Import the computer's **public** SSH key in the app, allow the current Wi-Fi network, and enable the tunnel. Keep the private key on the computer.
4. Verify the phone's SSH host key through a trusted connection before the first SSH connection. Open the tunnel in one terminal:

   ```sh
   ssh -N -L 15555:127.0.0.1:5555 -p 19191 -i YOUR_KEY USER@PHONE_IP
   ```

5. Leave that terminal open. Connect ADB in another terminal:

   ```sh
   adb connect 127.0.0.1:15555
   adb devices
   ```

Replace `PHONE_IP`, `PAIR_PORT`, `YOUR_KEY` and `USER` with your connection values.
The share icon at the top right of the home screen sends this phone's connection
configuration through Android's share menu: allowed network addresses, SSH/ADB
commands, the public server key and setup instructions. It includes no private
keys or passwords. Verify the server fingerprint through a trusted channel.
The SSH forwarding target stays **`127.0.0.1:5555`**: the app maps it to Android's
current local ADB port. The pairing port is separate. When Android changes the
connect port, reopen SSH using the same command.

## Choose the distribution

| APK | Wireless Debugging and root mode |
|---|---|
| Full APK from GitHub | Optional **Keep Wireless Debugging enabled** after a one-time permission grant from a trusted ADB computer; includes the optional Root ADB mode. |
| RuStore variant | Turn Wireless Debugging back on manually when Android disables it; no keep-enabled permission or switch. Optional Root ADB remains available. |
| Huawei AppGallery variant | Manual Wireless Debugging only. No Root ADB, root controller, `su`, early boot hook, root policy, `WRITE_SECURE_SETTINGS`, root screens or root suggestions. Includes the first-run privacy policy gate and policy link in More. |

All variants retain SSH keys, network rules, pairing, port discovery and
ordinary IPv4/IPv6 networks. They share the package and signing key, so switching
variants preserves app data.
See the [recovery setup and its limits](docs/USAGE.md#without-root) before enabling it.

## Guest Wi-Fi

[Start over mobile data and continue on Wi-Fi](docs/GUEST_WIFI.md) without adding the network to your allowlist. Requires a reachable computer running the included helper and an active mobile data connection.

## Know the boundaries

- New installations start with empty network allowlists. Explicitly allow a network before expecting an SSH listener.
- Root ADB mode (full and RuStore builds only) reads the connected Wi-Fi SSID through root without location permissions or the location toggle. Trusted-network rules still apply; a failed or stale root read closes Wi-Fi access. Without root, Android needs location permission and its location toggle. The app uses no location foreground service; background location ("Allow all the time") is needed to keep reading the SSID while the window is hidden and after reboot. The app does not request GPS coordinates. Mobile operator identification needs phone-state permission.
- Physical networks with a usable global or unique-local IPv6 address are supported alongside IPv4, including IPv6-only Wi-Fi and mobile networks. Root-mode Wi-Fi identity snapshots remain IPv4-bound; the root-free Huawei build has no such dependency.
 - While the tunnel is on, the app runs one user-started `connectedDevice` foreground service for the network connection to your computer. It shows an ongoing status notification with a Stop action. Enable the tunnel in the app or its Quick Settings tile. After an app update, the new version can resume that choice. A reboot still requires you to enable the tunnel again. It is neither a location nor a special-use foreground service.
- Android may disable Wireless Debugging after reboot or a network change and may require network confirmation or pairing again.
- This is an ADB-only SSH tunnel. SSH shell, PTY, SSH file transfer, SSH agent/X11 and reverse forwarding are disabled; other forwarding targets are rejected. Authorized ADB commands, including `adb shell`, remain available.
- Mobile access needs a reachable route to the phone. Carrier NAT can prevent incoming connections; the app does not provide a relay or configure a VPN.

## Guides, support and source

- [Development: OpenSpec contract and mandatory CI checks](openspec/README.md)
- [Usage, root mode and build instructions](docs/USAGE.md)
- [Network policy behavior](docs/network-policy-acceptance.md)
- [Root controller](docs/root-controller-acceptance.md)
- [Report a bug or request a feature](https://github.com/krotname/AdbSshTunnel/issues)
- [4PDA discussion](https://4pda.to/forum/index.php?showtopic=1128500)
- [Privacy policy](docs/PRIVACY.md) · [Privacy policy (English)](docs/PRIVACY.en.md) · [License](LICENSE)

**Linux phone or desktop?** The [Linux edition](linux/README.md) uses a native,
adaptive GTK interface and a restricted tunnel to the Linux SDK ADB server.
It is a separate package from the Android APK; see its setup and limitations.
It is also available as a strictly confined Snap: `snap install adb-ssh-tunnel`
([Snap Store page](https://snapcraft.io/adb-ssh-tunnel)).

Application code is GPL-3.0. Native SSH code comes from
[Sshd4a](https://github.com/tfonteyn/Sshd4a/tree/897f9064a7279bff89538ec87729c43888f3b83d);
the pinned source retains its Dropbear, libtommath and libtomcrypt notices.
