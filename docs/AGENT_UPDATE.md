# Agent-assisted Android updates

Use `tools/adbssh_update.py` from a trusted checkout or extract the signed-release companion tools together. Requires Python 3.11+, Android SDK `adb`, `aapt`, `apksigner`, OpenSSH and the existing pinned phone profile. This is a local operator command, not a new network API. An SSH key alone does not authorize package installation. Use only on the explicitly selected device with owner approval and a previously authorized Android shell. Do not give out credentials or supply them on the command line.

## First transition and recovery

The 4.1.0 APK handles the system package replacement notification and asks Android to resume the tunnel only if the owner left it enabled. A normal reboot is different. There is no new permission, forced VPN change, new pairing, root grant or always-running recovery service. Android may require a local installation confirmation or restrict the foreground service. This tool is not an unattended-install guarantee.

Start with a known good independent recovery path. For a first update from 4.0.x, keep a verified USB connection or a separately authorized, device-matched system Wireless Debugging endpoint as backup. A forwarded loopback ADB target is not such a backup. A USB-only organizational policy still applies if stricter. On supported later upgrades the same client can proceed over SSH alone after it has proved recovery for the current installed digest on this device, OS build, mode, flavor and key profile. Changed trust, lost journal or changed build requires requalification. Never infer support from a version number alone.

- Android 10: no platform Wireless Debugging; a previously prepared authorized local ADB endpoint must still be available. This tool does not enable it after reboot.
- Android 11+: the local TLS port is discovered by the application; do not supply a pairing code or guess an internal port.
- Full, RuStore and Huawei: only a matching installed flavor and the corresponding official standalone APK are accepted. No AAB, split installation or cross-flavor migration. Root-only modes are unavailable on Huawei. Managed devices and app stores may impose additional restrictions; use their required installation flow.

## Operator workflow

The following example is for an authorized test device with a verified independent USB transport on the same workstation. The SSH connection performs the transfer and commit; the backup ID is used for identity and safety checks only. Set variables from trusted inventory. `KEY_FILE` is a path, never the contents of a key. Keep the journal private and use the same state directory for every command on one device.

```sh
set -- --serial "$SERIAL" --model "$MODEL" --host "$HOST" --key "$KEY_FILE" --known-hosts "$PINS" --flavor full --apk "$APK" --manifest "$MANIFEST" --backup-id "$USB_TRANSPORT_ID"
python3 tools/adbssh_update.py check "$@"
# Review the exact result, version and digest, then approve that operation only.
python3 tools/adbssh_update.py apply "$@" --approve "$OPERATION"
python3 tools/adbssh_update.py status --serial "$SERIAL"
python3 tools/adbssh_update.py resume "$@" --approve "$OPERATION"
```

- `check` reads identity, package, signatures and available space without installing or changing phone settings. `READY` is not authorization. Supply an independently confirmed release manifest and exact APK filename. Keep Android Build Tools on PATH or specify the absolute tool paths.
- `apply` requires the operation ID from the reviewed check. One OS installer session per operation. The client never removes the installed package. If the system prompts, confirm on the device; a timeout alone is not evidence of a prompt. `--via-backup` explicitly selects an already verified independent system path when the original server failed. The previous mode must still be known.
- `status` is local only. `resume` reconciles the operation without submitting an installation. If the client was interrupted, inspect the installer state before doing anything else. Do not delete a pending journal or start a second install.
- `VERIFIED` requires a fresh SSH login with the expected key, correct Android serial, model and user, unchanged app UID, expected version, code, byte digest and service mode. `ALREADY_CURRENT` is a byte-for-byte match, not a new installation. `INSTALLED_NOT_REACHABLE` and `INSTALLED_DISABLED` do not prove a new SSH login. An unknown result is never retried as another installation.
- Exit 0 means READY, ALREADY_CURRENT, INSTALLED_DISABLED or VERIFIED; always check the status field. Other results return 2. The polling window defaults to 30 seconds plus bounded subprocess time. No background task or permanent forward is left behind.

If SSH or Android authorization fails, verify the existing pin with the owner over a trusted independent path. Do not weaken host key checks. When the IP changes use an explicitly verified host and the same pinned alias. Do not switch off Wireless Debugging.

## Interrupted operations

Approval includes the SHA-256 fingerprint of the client public key derived by OpenSSH, not its path. Changing the key or OS profile requires a new check and independent recovery. Private keys are not copied.
Before the durable INSTALLING barrier, resume checks the old APK and UID and closes an interrupted request as FAILED. Android expires uncommitted orphan sessions; the client never cancels a session by a stale numeric ID. Run check again and approve the new operation. After the barrier a missing reply never permits automatic retry.
For a stopped service, only shell UID 2000 with DUMP can read the saved enabled flag via the read-only agent_state provider. A missing result is not proof of Stop.

When the service is absent, direct recovery requires the shell-only `get_enabled` and `get_wireless` readbacks and an explicit enabled choice. Older versions with no live diagnostics cannot prove the mode. The client blocks rather than guessing it.
