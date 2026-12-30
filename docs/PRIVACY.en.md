# ADB SSH Tunnel — Privacy Policy

Effective 30 December 2026 for the Android application `name.krot.adbsshtunnel`.
Developer: Kreout. Privacy contact: a@krot.name.
Public policy: https://github.com/krotname/AdbSshTunnel/blob/main/docs/PRIVACY.md
Russian version: [docs/PRIVACY.md](PRIVACY.md).

ADB SSH Tunnel exposes this Android device's local ADB through an SSH tunnel
to a computer chosen by the user. No developer account is required. The app
contains no advertising, in-app purchases, analytics SDKs or crash reporting.

## Data stored on the device

Settings, network allowlists and blocklists, imported OpenSSH public keys,
connection parameters, the server public key and its supporting files remain
on the device. A Control API bearer token is generated locally. The app does
not send this data to the developer. SSH accepts public-key authentication only
and forwards only to local ADB or the loopback Control API. The user chooses
the trusted computers and keys.

For sleep statistics the app stores on the phone the total CPU hold time for
the current local day and the start and end of the last eight intervals. The
displayed statistics reset at the next day and are replaced by later intervals.
Commands, their output and addresses are not stored in this statistic. The
desktop script helper checks the device serial before starting and when
reconnecting without retaining the serial.

## Android permissions

- `INTERNET`, `ACCESS_NETWORK_STATE`, `CHANGE_NETWORK_STATE`, `ACCESS_WIFI_STATE`
  and `CHANGE_WIFI_MULTICAST_STATE` support user-selected connections, network
  identification and local ADB discovery.
- Location (`ACCESS_COARSE_LOCATION`, `ACCESS_FINE_LOCATION`,
  `ACCESS_BACKGROUND_LOCATION`) is used to read the Wi-Fi SSID because Android
  requires it. The app does not request GPS coordinates. Background location is
  needed to apply network rules while the SSH service runs with the app window
  closed.
- `READ_PHONE_STATE` identifies the mobile operator by MCC/MNC. Phone number,
  IMEI, subscriber identifier and contacts are not read.
- `POST_NOTIFICATIONS`, `FOREGROUND_SERVICE` and
  `FOREGROUND_SERVICE_CONNECTED_DEVICE` support one user-started
  `connectedDevice` foreground service for the network connection to the
  computer, with an ongoing status notification and Stop action. It starts only
  from an explicit user action in the app or Quick Settings tile and is not
  restored automatically after a reboot or app update. No location or
  special-use foreground service is used.
- `RECEIVE_BOOT_COMPLETED` restores the sleep-timer state and, only in the full
  variant with already configured root, maintains its root controller.
  `WAKE_LOCK` briefly keeps the CPU awake during ADB transfers.
- `BLUETOOTH`, `BLUETOOTH_ADMIN` (through Android 10) and `BLUETOOTH_CONNECT`
  support Bluetooth PAN and opening Android's system pairing screen.
- The full GitHub variant may additionally be granted `WRITE_SECURE_SETTINGS`
  by a trusted ADB computer for optional Wireless Debugging recovery. The
  AppGallery and RuStore variants do not declare this permission.

Permissions can be revoked in Android Settings. Some network identification and
automatic access rules may stop working.

## AppGallery (Huawei) build

The `huawei` AppGallery build has no root features, does not request
`WRITE_SECURE_SETTINGS`, does not run `su`, and packages no root controller,
early boot hook or root policy. Wireless Debugging is enabled manually in
Android settings. All data in this build stays inside the app sandbox:
clearing app data or uninstalling the app deletes settings, network rules,
imported SSH public keys, the host key, the API token and sleep statistics.
The developer keeps no server-side copy.

## Full variant with optional root

Only the `full` and `rustore` variants can install a root controller when the
user explicitly requests it. Its binary and state then live outside the app
sandbox under `/data/adb/adb-ssh-tunnel/`, and an early script is placed at
`/data/adb/post-fs-data.d/adb-ssh-tunnel-guard.sh`. This does not apply to the
AppGallery build. To completely remove the root component in such a build,
disable root use and hold in the app, then remove those files with root access;
uninstalling the app alone may leave them. Other app data is removed by
clearing app data or uninstalling the app.

## External connections

Tapping “Check external IP” sends an HTTPS request to `api.ipify.org` for IPv4
or to `api6.ipify.org` when only IPv6 is available. The service receives the
connection's IP address and processes the request under its own terms. The check
runs only on an explicit user action and the developer does not receive its
result. Other connections are the user-managed SSH, local ADB and Control API
traffic. The app uses no advertising, analytics or cloud services.

## Deletion and enquiries

In the AppGallery (Huawei) build, and for ordinary app data in every variant,
clearing app data or uninstalling the app deletes the saved settings, rules,
keys, host key, token and statistics without a developer-side server copy.
If the user sends information by email or in an error report, it is used only
to answer and resolve that enquiry. Do not send private keys or passwords.
