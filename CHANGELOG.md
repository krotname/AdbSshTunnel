# Changelog

## Android 4.1.1

- Show the installed app version and build number at the top of Diagnostics, even when the tunnel is off.

## Android 4.1.0

- Resume a previously enabled tunnel after an in-place package replacement using Android’s own replacement notification. A stopped tunnel stays off. Boot behavior is unchanged.
- Add the agent update client with exact release, device and key checks, a local operation journal and verification through a fresh SSH → ADB connection. The initial transition needs an independent recovery path.

## Android 4.0.2

- Use a compact phone renderer and defer the native library load. Release idle probe threads, skip root-only work on non-root devices and release retired Bluetooth helpers.
- Bound local API concurrency and parse request headers in linear space and time. Keep established SSH sessions and transport limits unchanged.

- Distinguish physical network selection failures from unavailable addresses and occupied SSH ports. Keep the last failure category without storing raw logs, addresses or keys.
- Allow one fresh start when the system route changes after SSH exhausted its retries. Never drop a healthy connection or fall back to an unselected socket.

## Android 4.0.1

- Distinguish an allowed Wi-Fi rule from a service that cannot read the network name in the background. Recheck on return without restarting a working SSH session.

- Detect band changes on an allowed Wi-Fi network even if the SSID and IP stay the same. Recheck local Wireless Debugging after the handover without a background poll.
- Update the verified ADB port for new channels without restarting a healthy SSH listener on the same allowed binding.
- Bind physical Wi-Fi listeners to the corresponding Android network. System restrictions and VPN-only approvals still apply.

## Android 4.0.0

- Keep the power indicator still between state changes. The open main screen no longer drives a continuous animation.

- Restore SSH with a finite failure budget; re-evaluate network and Wireless Debugging events without polling healthy connections.
- Keep key-authenticated, read-only recovery status available on permitted physical networks while waiting for ADB.
- Add an in-memory diagnostic history, confirmation for disruptive local changes and optional Wi-Fi DNS-SD discovery.
- Work directly with a laptop. The standalone diagnostic tool for agents is not part of the product.

## Android 3.14.0

- Separate network, ADB and SSH status in a read-only diagnostics view. A failed mode check is shown even when network policy prevents startup.
- Recheck local SSH readiness on a default route change without stopping the tunnel. Coalesce events; no scheduled health polling, wake locks or remote pings.
- Handle updated local Wireless Debugging announcements and multiple local addresses without scanning. Explicit stop, pairing and network rules still apply.

## Android 3.13.0

- Added a separate `huawei` APK flavor for AppGallery. It contains no Root ADB mode, root controller, `su`, early boot hook, root policy, `WRITE_SECURE_SETTINGS`, root screens or root suggestions; Wireless Debugging is enabled manually from Android settings. Full and RuStore variants keep their existing features.
- The Huawei build shows an explicit privacy policy gate on first launch before any app function is used, with Accept and Decline choices, and adds a Privacy policy link in More. The public policy is updated in Russian and English with actual data, permissions and deletion details.
- Android physical networks and VPN-only mode now support IPv6-only connections as well as IPv4. Dropbear receives bracketed IPv6 listener addresses, and the native VPN listener guard accepts only the confirmed IPv6 address and interface. Existing IPv4 behavior is unchanged.
- CI builds, lints and tests the third flavor, verifies the Huawei APK contains no root components, permissions, resources or code, and checks that full, RuStore and Huawei native libraries match. CI publishes only verified unsigned artifacts; signing the canonical `ADB-SSH-Tunnel-<version>-huawei.apk` with the permanent PKCS12 key from Vaultwarden is a separate step after merge and green CI.

## Android 3.12.4

- The Quick Settings tile now shows the requested state separately from SSH readiness. Stopping from the tile requires confirmation; stale taps cannot stop a new session.
- Try again no longer restarts a working server. Wireless discovery retries are bounded, and losing an advertisement triggers a loopback ADB check rather than an immediate disconnect.
- Keep an independent management path when installing an update. An Android package replacement still stops the running app.

## Android 3.12.3

- Root-mode Wi-Fi identity and Bluetooth PAN maintenance now reuse long-lived root helper processes instead of starting `su` on every poll. This stops repeated Magisk superuser toasts and reduces process-start overhead.
- A failed or timed-out root helper session closes and retries with a 5-second delay that doubles up to 60 seconds; a successful read resets the delay. Network policy and fail-closed access remain unchanged.
- Closing a UI network monitor no longer interrupts the shared root Wi-Fi session or revokes healthy service access; the outstanding fixed-command reply is drained before the interrupt is restored.

## Android 3.12.1

- The tunnel's connectedDevice foreground service now starts only from an explicit user action in the app or Quick Settings tile. It is no longer restored automatically after a reboot or app update; start it again from the main switch or tile.
- Removed the root-only "Open after reboot" option because Chrome warm-up depends on that automatic service start. **Keep Chrome active** still works while the tunnel is running.
- Clarified Google Play foreground-service declaration and demo video for the continuous network connection to the computer. The service remains connectedDevice, with no location or special-use foreground-service permission.

## Android 3.12.0

- The tunnel now uses Android's `connectedDevice` foreground-service type for the user-started network connection to the computer. This replaces `specialUse` and declares no location or special-use foreground-service permission, while keeping the ongoing notification and Stop action.

## Android 3.11.1

- Wait for the first Wi-Fi name lookup before suggesting that root access needs attention.

## Android 3.11.0

- Keep mobile data available on Wi-Fi for an editable duration (two hours suggested) or until turned off. Edit or stop a running timer from Networks and keys.
- Show a pending status while collecting the initial Wi-Fi and mobile connections on launch or return.

## Android 3.10.3

- After a failed start because the saved SSH key was missing or invalid, saving a valid key clears the old error. The home screen returns to **Stopped** instead of leaving the previous error visible until the next start.
- Found with a fresh Android 16 emulator install and fixed in the UI refresh state.

## Android 3.10.2

- After an ADB transfer the tunnel now releases its CPU wake lock after 5 seconds of inactivity on battery. A burst that starts while charging keeps the 8-second window. Idle SSH and ADB connections stay open.

## Android 3.10.0

- **More → Server public key** now has a **Rotate server key** button. One tap generates a new Ed25519 host key pair, replaces the old one, closes active SSH sessions and restarts an enabled tunnel with the new identity.
- Trusted client keys, network rules and settings are preserved. Clients must update their saved host key and verify the new fingerprint before reconnecting. A failed generation or write keeps the old key.

## Android 3.7.0

- Turn on **Chrome CDP → Keep Chrome active** to keep stable Chrome responsive when switching apps. The running tunnel uses Android Custom Tabs with either ADB mode and restores the choice when it starts again.
- In Root ADB mode, a second switch can open Chrome briefly from the home screen after reboot to initialize DevTools. It skips other foreground apps. Without root, open Chrome once after reboot.
- The option is off by default and shows the Chrome service connection separately from computer authorization. Turning it off releases Chrome without restarting SSH. No extra script, permissions or listening ports are required.

## Android 3.6.0

- Keep an open form, typed text and scroll position across rotation, fold/unfold and window resizing. Connecting an external keyboard no longer restarts the screen.
- In multi-window sizes narrower than 360 dp, home cards and connection actions stack vertically and scroll instead of squeezing their labels. Chrome CDP actions reflow to full width and its sheet scrolls in short windows.

## Linux 3.2.2

- Check the current network in process, without starting command-line tools on every idle tick. Network and access rules are still checked every second.

## Android 3.5.0 and Linux 3.2.1

- Leave SSH and ADB connected. Android releases the CPU after eight seconds without ADB traffic.
- Tap the sleep indicator for today's total and recent wake intervals. No commands are recorded.
- Run long silent commands with `tools/adb_task.py`. It checks the connection and requires a completion receipt without replaying the command.
- Android, Linux and the repository now share a mint tunnel and terminal cursor on graphite.

## Android 3.4.0 and Linux 3.2.0

- Choose a language directly from a row of flags in More. The globe restores the system language.
- Android removes unused library code and resources from release builds.
- Android added the WAKE_LOCK permission for screen-off scripts. Version 3.5.0 replaces the original connection-wide wake lock.
- Root mode identifies the connected Wi-Fi without Android location permissions or enabled system location. Non-root mode keeps the Android permission flow.
- VPNs with large routing tables no longer interrupt root Wi-Fi identification and close SSH on a trusted network.
- Trusted-network rules still apply to the exact active physical network. Missing, expired or mismatched root identities deny access.
- Routine Wi-Fi broadcasts and changes to DNS or routes preserve established connections; explicit revocation still closes them.
- Changes to denied networks preserve transfers on unchanged allowed networks. Expired root identities still revoke listeners.

## 3.3.0

- Android can start an SSH session over mobile data and continue it on an unlisted Wi-Fi network. The optional [desktop helper](tools/guest_wifi.py) must be reachable over both networks. The phone opens no incoming guest port and saves no new trust rule.

## 2.10.0

- Bluetooth PAN is a network transport: the app detects the kernel PAN interface, lists it in the Connections card, applies an independent allowlist/denylist and opens the SSH listener on allowed PAN IPv4 addresses.
- Control API on loopback: JSON over HTTP with a bearer token, reachable only through the second allowed SSH forwarding target `127.0.0.1:19192`. The OpenAPI contract lives in `docs/api/openapi.json`.
- Host CLI `tools/adbsshctl.py`: status, tunnel stop, network rules, keys, USB, Bluetooth, ADB mode, diagnostics, connection parameters and language.
- API-first CI: contract and CLI tests run before the Android build. Debug builds use ports 19193/19194 and the `.test` package suffix to run next to the release build.

## 2.9.0

- Wi-Fi, mobile, Bluetooth and USB now share one “Connections” card with identical rows: transport icon, name, state and one action.
- State is shown by text colour; filled buttons open access, outlined buttons are neutral or revoking, red outlines revoke a network or disable USB.
- Order unchanged: Wi-Fi, mobile, Bluetooth, USB; the card is shorter, so the home screen still fits without scrolling.

## 2.8.0

- Bluetooth pairing card on the home screen below the mobile network: actual adapter state, paired count, Enable/Disable/Allow actions, tap opens system pairing settings.
- USB debugging card moved immediately after Bluetooth, before the tiles; home still fits without scrolling on Pixel and Fold.

## 2.7.1

- Home screen fits without scrolling on Fold cover and inner displays, using the same compact design as Pixel.
- Wide two-column home also applies to unfolded landscape windows.

## 2.7.0

- USB debugging on/off control on the home screen, showing actual Android state. Root and an already granted Full system permission can toggle it; otherwise opens Developer options.
- Turning USB off stops its root hold without changing the network/TCP policy, charging, Android keys or RSA security. Enabling USB does not silently add indefinite key trust.
- Compact horizontal action tiles keep USB and Chrome CDP visible together.

## 2.6.0

- Chrome CDP button on the main screen, with matching styling, USB and SSH/Wi-Fi instructions, Chrome launch and instruction sharing in English and Russian.
- Desktop CDP client: explicit ADB target, collision-safe forwarding, bounded Chrome readiness check, discovery readback and scoped cleanup.
- CDP reuses authenticated ADB; no root requirement and no new exposed phone port.

## 2.5.0

- Network access card on the main screen: allow or cancel the current network in one tap, fixing an allowed network shown as not allowed.
- "Identify" action for a hidden Wi-Fi name, guiding to the app settings after precise location is permanently denied; the service restarts without access to the Wi-Fi name.
- New icons: transparent glyph for the notification and quick-settings tile, adaptive launcher icon with a monochrome layer.

## 2.4.0

- Share button on the main screen: sends this phone's connection parameters, SSH/ADB commands and the server public key through the Android share sheet. Private keys and passwords are never shared.
- Android 10 support without root via RSA-authenticated USB activation after reboot, and ARM32 (armeabi-v7a) builds alongside ARM64 and x86_64.

## 2.3.0

- Animated power button: a rotating glow while the tunnel connects, a soft breathing glow when it is ready and a smooth fade when it turns off. Colours change smoothly; the glow stays still when system animations are off.
- Plain-language errors: every problem says what happened and what to do, with an icon, a button that opens the right screen and the original message under "Technical details".
- Short waits while the tunnel starts no longer flash "Needs attention": a problem appears only if it lasts longer than 1.5 seconds.
- Nested menus restyled to match the main screen: rounded cards, coloured icons, large titles and inline errors instead of plain dialogs and toasts.

## 2.2.0

- New main screen without scrolling: a large colour-coded on/off button with a plain-language status and four tiles (Connect, Networks & keys, ADB mode, More) that open bottom sheets. All previous functions and settings are unchanged.

## 1.1.2

- Resolve Wireless Debugging advertisements one at a time, so other phones on the LAN cannot occupy a concurrent resolution and silently hide the local phone.
- Coalesce newer advertisements, discard lost/stopped services and retry a failed resolution or local TLS probe once without periodic polling.

## 1.1.1

- Reduce background work: unchanged root maintenance preserves the running guard and avoids rewriting its policy. Changed policy or a missing/replaced watcher still triggers the full fail-closed apply.
- Read the large Wi-Fi diagnostic dump only when hotspot identity or an unnamed matching station requires it. Keep the 30-second security check and immediate network-event handling.
- Avoid repeated notification, tile and UI updates for an unchanged tunnel state.
