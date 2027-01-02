# Usage and technical reference

An Android SSH tunnel restricted to this phone’s local ADB. Key-only SSH,
no shell, PTY, file transfer, agent/X11 or reverse forwarding.

Package: `name.krot.adbsshtunnel`. Version: `4.1.1`. See the release profile and device acceptance before deployment.

## Connection diagnostics

Read the network, ADB and SSH rows separately. They reflect the last service checks, not a remote login. A reachable control API is not proof that forwarding works. When a mode is unavailable, keep your independent connection while reviewing the advice. The panel does not switch modes or retry commands.

A change of the Android default network while SSH runs triggers a bounded local banner check. Repeated notifications for the same route are ignored. No scheduled pings, Internet checks or extra wake locks are used by diagnostics. A timeout warns without restarting SSH. Check the actual route and verify the connection from the trusted computer. The local check cannot guarantee reachability through NAT, a VPN or a firewall.

## Preserve an existing connection

**Keep your connection.** The Quick Settings tile shows whether the tunnel is enabled; read the subtitle to check readiness. Tap once to start. Stopping from the tile requires confirmation. If the port is missing, leave Wireless Debugging on and use **Try again**. Replacing the APK interrupts SSH. Starting with 4.1.0, Android can restart a previously enabled tunnel. Keep a recovery path for the first upgrade and verify a new login afterwards.

- Distinguish the SSH listener, the local Android connect port, and the temporary pairing port. A loopback forward on a computer might lead to the Android port directly, not through this app. A notification or a listening control API is not proof of a working SSH-to-ADB path.
- For an already paired computer, check the current IP address and **connect** port on the phone. Verify the exact device identity through the authorized route. Missing multicast discovery across networks or a failed probe does not mean debugging was disabled. Never ask for a new pairing code just because the port changed.
- If Android does not announce a local port, discovery is renewed after 15, 30 and 60 seconds. The last listener stays subscribed. Losing an announcement first triggers a check of the previously verified local port. Turning off debugging or revoking network access still closes access.
- Do not automate a restart with two tile clicks, switch modes, grant settings permissions or cycle Wi-Fi to troubleshoot the only path. With no independent connection, keep the session intact and request the current status on the device.

The main screen adapts to the window, with scrolling for short windows or large fonts. One large round button turns the tunnel
on or off and changes colour with its state (grey — off, amber — getting ready,
green — working, red — needs attention; tap the status text for details). Below it, one
**Connections** card lists Wi-Fi, mobile network, Bluetooth and USB debugging with the
same row anatomy: icon, name, state and one action. State is also shown by text colour
(green — connected or allowed, attention — a step is needed, grey — switched off).
A transport without a network keeps one calm placeholder row, so the card does not jump;
the card does not change when the tunnel is switched. Four tiles open bottom sheets:
**Connect**, **Networks & keys**, **ADB mode** and **More**. The **Chrome CDP** button
opens USB and SSH/Wi-Fi setup, Chrome launch and sharing; see
[Chrome CDP](CHROME_CDP.md) for the desktop client and security requirements.

Open forms, typed text and scroll positions stay when Android rotates the device,
resizes the window or switches between folded and unfolded states; connecting an
external keyboard does not restart the activity. Changing display density still uses
the standard activity restart so open dialogs adopt the new sizes. In a window narrower than 360 dp, home cards and
connection actions are stacked and scroll vertically instead of squeezing their labels.
The screen fills the available window in split-screen and desktop windowing without
letterboxing; the same standard controls work with keyboard, mouse and stylus input.

Each Connections row has exactly one action: **Allow**, **Revoke**, **Identify** (the
name is hidden by Android) or **Set up** for the current Wi-Fi network and mobile
operator; **Pairing** for Bluetooth (opens Android pairing settings, or asks to enable
Bluetooth); and **Enable**/**Disable** for USB debugging. The **USB debugging** row
switches actual Android USB debugging using root or an already granted Full system
permission; otherwise it opens Developer options. It does not control charging or USB
data role. Turning USB off also stops its root hold and restores the prior key-expiry
timeout; turning it on does not silently restore indefinite trust. Android RSA and the
SSH network policy remain unchanged.

Full and RuStore builds offer both ADB modes; the Huawei AppGallery build offers
Wireless Debugging only and has no root mode or root-controller setup. Independent
network policies, key management, diagnostics, language selection and the Quick
Settings tile remain available in every build. Upgrades preserve settings and keys.
In builds with root support, missing `su` is explained explicitly; Wireless
Debugging works without root.

## Without root

Enable Android Wireless Debugging on Wi-Fi and pair your computer using
`adb pair PHONE:PAIR_PORT`. The application discovers the local connect port.
Import your computer’s OpenSSH public key, tap **Allow** on the current network, and enable
the tunnel. Android location permission and its location toggle are needed to
read the exact Wi-Fi SSID. The app uses no location foreground service: the
only foreground service is the user-started `connectedDevice` tunnel that keeps
the network connection to your computer alive and posts an ongoing notification
with a Stop action. Enable it from the main switch or Quick Settings tile. After
a reboot, enable it again. After an [APK update](AGENT_UPDATE.md), Android can
resume a previously enabled tunnel; verify a new SSH to ADB session. To keep
reading the SSID while the window is hidden (including after reboot), grant
background location permission ("Allow all the time") in the app's Android
settings. Without it the Wi-Fi name is unknown and the network stays closed
until the app can read it again. The app does not request GPS coordinates.
Mobile operator identity requires phone-state permission.

```sh
ssh -N -L 15555:127.0.0.1:5555 -p 19191 -i YOUR_KEY USER@PHONE
adb connect 127.0.0.1:15555
```

The client target is always `127.0.0.1:5555`. Inside SSH, the server maps it to
Android's current local Wireless Debugging connect port. It does not expose a new
plain ADB listener. A port change closes existing SSH connections; reconnect with
the same command. Other forwarding targets remain rejected.

## Rotating the SSH host key

**More → Server public key** shows the SHA256 fingerprint and OpenSSH public key
of this phone's SSH server. Tap **Rotate server key** to generate a fresh Ed25519
host key pair and replace the old one in one step. If the tunnel is enabled it
restarts, and active SSH sessions close. Imported client keys, network rules and
other settings are preserved.

Every computer that trusted the old host key now rejects the connection as a
changed host. On that computer remove only the old known_hosts entry, reconnect
and verify the new fingerprint over a trusted channel before trusting it:

```sh
ssh-keygen -R "[PHONE]:19191"
```

If the key was pinned under a HostKeyAlias, remove that entry instead. A client
that cannot update its saved host key must not bypass the warning. If generation
or writing fails, the old key remains and the app reports the error.

Android can stop Wireless Debugging on reboot or network change. In the full
GitHub APK, the optional
**Keep Wireless Debugging enabled** switch observes Android's debugging setting
and restores a previously enabled session on allowed Wi-Fi while non-root SSH
is enabled. It requires a one-time grant from a trusted ADB computer:

```sh
adb shell pm grant name.krot.adbsshtunnel android.permission.WRITE_SECURE_SETTINGS
```

First enable Wireless Debugging yourself on allowed Wi-Fi to arm recovery.
Unknown or blocked networks and missing permissions never trigger recovery.
Disable keep-enabled before turning debugging off yourself. Stopping SSH also
stops recovery. Retries back off up to one minute. Recovery alone does not
keep the CPU or Wi-Fi awake. Android can still require network confirmation or
a new pairing after reboot. Keep pairing and SSH host-key verification separate.
Pin the SSH host key using a physical USB forward before trusting WAN.

You can leave SSH and ADB connected. ADB data in either direction keeps the CPU
awake briefly without turning on the screen. At the start of each burst the app sets
an idle timeout of 5 seconds on battery or 8 seconds while charging. It releases
its wake lock when this time has passed since the last ADB data. The listener, connection setup without ADB data,
SSH keepalives and control API requests do not renew it. Tap the sleep status
for today's total and up to eight recent intervals. This measures the app's
wake lock, not energy use or whether Android actually slept. Other clients
that poll ADB can still generate traffic. Android or the network can drop TCP.

The RuStore APK requires enabling Wireless Debugging manually again when Android
turns it off. It omits the keep-enabled switch and `WRITE_SECURE_SETTINGS`
permission, while retaining optional Root ADB. The separate Huawei AppGallery APK
also omits the permission and switch, and has no Root ADB, root controller, `su`,
early boot hook, root policy or root UI; it shows an explicit privacy policy gate
before first use and a policy link in More. All three distributions use the same
package and release signing key, so installing another variant preserves ordinary
app data. Saved keep-enabled preferences are ignored in RuStore and Huawei; the
full APK can use them again. The public policy is at
https://github.com/krotname/AdbSshTunnel/blob/main/docs/PRIVACY.md
(English: https://github.com/krotname/AdbSshTunnel/blob/main/docs/PRIVACY.en.md).

## Silent scripts

Wireless debugging encrypts ADB. A quiet command can look identical to an idle
connection. For a long non-interactive shell command, keep your normal SSH
forward open and give its local end to the [Python helper](../tools/adb_task.py).
Use current Android SDK platform-tools and the port you selected.

```sh
python3 tools/adb_task.py -s 127.0.0.1:15555 "sleep 151 && echo OK"
```

The helper checks reachability before starting and can reconnect ADB to the
local forward. It cannot restore a closed SSH connection. While the command
runs, a separate ADB stream sends a small pulse every three seconds. It stops
when the command ends. Standard output is unchanged. This mode does not read
interactive input. The helper returns the remote exit code after a completion
receipt. A missing receipt produces a warning and exit code 125 even if adb
exits successfully. No task is replayed. An optional `--check 'test -f /path/to/result'`
runs a separate read-only check you supply only if the same device is reachable
after losing the receipt. The check cannot prove the original exit code.

## Mobile data alongside Wi-Fi

Under **Access**, below **Mobile operators**, enable **Keep mobile data active on Wi-Fi**
only if you need a second connection while the tunnel runs. This can drain the battery
faster and may use your data plan. The switch is off by default. Stopping the service,
turning the switch off or choosing **VPN only** releases the request. Android may
keep mobile data active for other reasons, including system preferences and other apps.

Choose **Start timer** (two hours suggested, adjustable from 1 minute to 99 hours
59 minutes) or **Keep on until turned off**. Tap the remaining time to change the
duration from now. Turning off the switch cancels the timer immediately. Sleep
counts towards the duration, though Android may defer alarm delivery while idle.
Rebooting ends temporary mode. Existing untimed selections remain untimed.
On opening the app, missing connections briefly show **Checking network…** while
Android reports available networks.

This option does not turn on disabled mobile data, change the default route or
allow a carrier. The usual access rules and carrier routing requirements still apply.

## VPN only

1. Use your existing home VPN. Ensure that the tunnel includes this app, allows
   incoming TCP and routes replies to your LAN. A private IPv4 /32 is enough.
   An outbound Internet VPN may not provide these routes. No public port, relay,
   gateway changes or VPN credentials are required by the app.
2. In Access import the public SSH key of the LAN computer. End Guest Wi-Fi
   first. Choose **VPN only**, review every trusted fingerprint, start the
   tunnel and open Connection. Check the profile in the VPN client, then allow
   this connection. If the VPN is off the app waits without listening on Wi-Fi,
   cellular or PAN. Ordinary network lists are kept.
3. For example, a LAN computer at 192.168.50.20 connects to the VPN address
   10.77.0.23 of the phone. Verify the server fingerprint through a trusted
   channel, pin the public key in known_hosts for that host and port, and
   stop if it changes. Keep the API token private. Supply it separately via
   ADBSSH_API_TOKEN. With the correct private key path run

~~~sh
python tools/adbsshctl.py --host 10.77.0.23 --ssh-port 19191 --key YOUR_KEY vpn-status
~~~

4. With verified local ADB, pair or authorize this computer in Android as usual.
   Use the normal SSH forwarding command below with the VPN address. Without
   adbd only GET /v1/vpn/status works. The remaining API methods return 403.
   There is no shell or substitute for Android authorization. On cellular after
   reboot Wireless Debugging may stay off. The app can still serve status.
5. After a change of rights reconnect SSH. A new Android network, a changed
   address, lost visibility, blocking or a service restart requires confirmation
   again. Android does not disclose reliable persistent profile identity.
   Prefer a reserved VPN address or a private DNS name. When the VPN stays up,
   changing the underlying access network alone does not require a new rule.
6. To stop access, stop the tunnel in the app or notification, or disconnect VPN.
   To use direct networks again explicitly choose **Return to regular network
   rules**. This leaves the VPN client unchanged.

Release SSH uses 19191 and debug SSH uses 19193. The only virtual targets are
127.0.0.1:19192 for the API and, when verified, 127.0.0.1:5555 for ADB.
The API itself stays on loopback (19192 or debug 19194). A local ready state
does not establish LAN reachability. Check the LAN route, inbound rules, client
isolation, split routes and the return path including any NAT. Physical networks
support IPv4 and usable global or unique-local IPv6 addresses, including
IPv6-only Wi-Fi and mobile networks. Dropbear listeners use bracketed IPv6
literals; VPN-only mode accepts one usable IPv4 or IPv6 address and binds it to
the confirmed interface. On a dual-stack VPN interface the existing IPv4 choice
is retained; IPv6 is used when no usable IPv4 exists. Link-local, mapped, ambiguous or conflicting addresses
and devices that deny SO_BINDTODEVICE stay closed. Root-mode Wi-Fi identity
snapshots remain IPv4-bound, so a root-mode Wi-Fi connection without IPv4 stays
closed; the root-free Huawei build does not use that path. WireGuard and a second
VPN must pass physical acceptance independently.

## Network rules

In Root ADB mode the app reads the current Wi-Fi SSID through a bounded,
read-only root helper. Location permissions and the Android location toggle
are not needed in this mode. The reply must match the current physical network,
interface and IP address; a failed or expired read closes Wi-Fi access.
Allowlist and blocklist rules still apply, including immediate revocation.

Wi-Fi SSIDs and mobile operator PLMN codes (MCC + MNC) have independent allowlists
and blocklists. Matching is exact, including SSID case and spaces. A blocklist
entry always wins. Choose listed networks only, known networks except blocked,
or disable that transport. New installations and upgrades start with empty
allowlists, so access remains closed until a network is explicitly allowed.

**Allow** removes the current network from the blocklist and, with listed networks
only, adds it to the allowlist; **Revoke** does the reverse. The mode and other
entries are kept. **Identify** asks for the missing permission; if Android no longer
shows the request, it opens the app settings, and if location is off, the location
settings. A tunnel started without access to the Wi-Fi name is restarted once from
the open app when the name becomes readable.

Unknown network identities, unavailable permissions, suspended or blocked
networks cannot open SSH. Mobile identity refers to the connected operator,
including roaming. IMS and VPN interfaces are not incoming Internet endpoints.
SSH listens on the allowed physical IPv4/IPv6 addresses and loopback while a network
is allowed. WireGuard's configuration and status are independent. Changing a rule
or network identity closes existing sessions before the listener is replaced.
See [acceptance scenarios](network-policy-acceptance.md).

## Bluetooth PAN transport

Android does not let a regular app start Bluetooth tethering; enable it on the phone
(Hotspot & tethering → Bluetooth tethering) or connect the phone as a PAN client.
The app then sees the kernel PAN interface (`bnep0` or `bt-pan*`) with its usable IP
lists it in the Connections card as its own transport. The identity is the interface
name. Access is closed by default: allow it in the Bluetooth transport editor or with
one tap on the Bluetooth row, and the SSH listener opens on the PAN address:19191.
The saved rule survives reconnects; the listener and sessions close when the
interface disappears. This is the same restricted SSH/ADB tunnel, not a new service.
The app never changes Bluetooth tethering, operator settings or the system proxy.

## Control API and CLI

The app runs a JSON API on loopback port 19192. It is reachable only through the SSH
forwarding target `127.0.0.1:19192` (the second allowed target; everything else is
still refused). Every request needs `Authorization: Bearer <token>`; the token is
shown in the app's **Connection** sheet and grants full app control while the tunnel
runs. Keep it private.

The machine-readable contract is [docs/api/openapi.json](api/openapi.json). The host
CLI `tools/adbsshctl.py` uses only that contract:

```sh
ssh -N -L 19192:127.0.0.1:19192 -p 19191 -i YOUR_KEY adb@PHONE
python3 tools/adbsshctl.py --local-port 19192 --token TOKEN status
python3 tools/adbsshctl.py --host PHONE --key YOUR_KEY --token TOKEN networks show --kind bluetooth
python3 tools/adbsshctl.py --host PHONE --key YOUR_KEY --token TOKEN networks allow --kind bluetooth --identity bnep0
python3 tools/adbsshctl.py --host PHONE --key YOUR_KEY --token TOKEN usb off
```

Covered: status, tunnel stop, network rules (Wi-Fi, mobile, Bluetooth), trusted keys,
USB debugging read/toggle (Android 16+ masks the setting for apps, so the state is reported as unreadable and toggles are refused unless root mode is active), Bluetooth state/enable/disable/pairing settings, ADB mode,
diagnostics, connection parameters and language. The API lives inside the tunnel
service: while the tunnel is stopped it is unreachable, so starting the tunnel stays
an app or tile action. System dialogs (pairing, root controller setup, enabling a
disabled Bluetooth adapter) need the app in the foreground; the API reports a conflict
instead of faking success. Debug builds use ports 19193/19194 and the package suffix
`.test` so a test build can live next to the release build.

## With root (full and RuStore builds)

In **ADB mode**, choose **Root ADB**, install the APK's native root controller and select persistent protected ADB. The controller lives in a root-owned directory and receives only fixed operations and a validated policy. SSH stays under the app UID.

The Huawei AppGallery build has no Root ADB screen or choice, no root policy, no
native root-controller target or asset, no `su` helper code and no
`WRITE_SECURE_SETTINGS` permission. Use Android Developer options to enable
Wireless Debugging manually as described above.

Persistent ADB is independent of the SSH switch and can be disabled explicitly. Its own trust settings contain a Wi-Fi SSID prefix, an exact personal hotspot SSID and a WireGuard interface. Empty settings permit loopback only; unknown Wi-Fi and mobile direct ADB remain closed. SSH retains separate allowlists and blocklists. USB debugging and authorization keys are preserved.

One minimal post-fs-data hook applies protection before Android finishes booting and starts the controller. Netlink events and bounded checks update only AST_ADB_IN / AST_ADB_OUT in both firewall families, including dynamic Wireless Debugging ports. TCP ADB is disabled if protection fails. Healthy adbd is not restarted. A separate periodic Android job can restore a failed watcher even when SSH is off.

Use the verified migration procedure in [root-controller acceptance](root-controller-acceptance.md) when replacing the legacy helper or PhoneDebug watchdog. Retire old chains only after the new guard passes. AdAway remains independent with its existing recovery budget and 15-minute checks. Other root modules and firewall rules remain outside this migration.

Incoming mobile connections require a routable public IPv4 or IPv6 address and
operator support; an interface address or open TCP socket alone does not
establish reachability.

## Build

Java 17, Gradle 8.11.1, AGP 8.10.1, SDK 36, NDK 27.2.12479018,
CMake 3.22.1. JNI/Dropbear is compiled from Sshd4a commit
`bb2d4ad2757ade43c4d11d18fa30c4e8aa415b82`.

```sh
git clone https://github.com/tfonteyn/Sshd4a.git vendor/Sshd4a
git -C vendor/Sshd4a checkout --detach bb2d4ad2757ade43c4d11d18fa30c4e8aa415b82
python3 tools/prepare-native.py
gradle --offline --no-daemon testFullReleaseUnitTest testRustoreReleaseUnitTest testHuaweiReleaseUnitTest \
  lintFullRelease lintRustoreRelease lintHuaweiRelease \
  assembleFullRelease assembleRustoreRelease assembleHuaweiRelease bundleRustoreRelease
python3 tools/check-release-apks.py --aapt "$ANDROID_HOME/build-tools/36.0.0/aapt"
```

Use an isolated unprivileged environment without user secrets for compilation.
The Red ARC workflow uses the repository's persistent toolchain/dependency cache
and its existing network isolation from home services. CI receives no signing
key and creates no signing secrets: its required `unsigned-release-<sha>` artifact
contains the verified unsigned Huawei APK and mappings. Sign the reviewed APK
externally with the permanent PKCS12 from Vaultwarden in a separate process; one
permanent signing key is used for GitHub releases and future stores, including
the Play App Signing key. Publish the `full` APK as the full GitHub download, the
`rustore` APK for RuStore and the canonical
`ADB-SSH-Tunnel-<version>-huawei.apk` for Huawei AppGallery only after verifying
the external signature and certificate. Each APK contains armeabi-v7a,
arm64-v8a and x86_64; CI checks manifests, root-free Huawei content and native
payloads.

## Licenses

Application code: GPL-3.0. Native code originates from
[Sshd4a](https://github.com/tfonteyn/Sshd4a/tree/bb2d4ad2757ade43c4d11d18fa30c4e8aa415b82).
Its Dropbear, libtommath and libtomcrypt notices remain in the pinned source.
No upstream SCP, SFTP or rsync executable is built or packaged.
