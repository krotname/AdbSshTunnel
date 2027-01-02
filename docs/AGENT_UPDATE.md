# Agent-assisted Android updates

Use `tools/adbssh_update.py` from a trusted checkout or extract the signed-release companion tools together. Requires Python 3.11+, Android SDK `adb`, `aapt`, `apksigner`, OpenSSH and the existing pinned phone profile. This is a local operator command, not a new network API. An SSH key alone does not authorize package installation. Use only on the explicitly selected device with owner approval and a previously authorized Android shell. Do not give out credentials or supply them on the command line.

## First transition and recovery

The 4.1.0 APK handles the system package replacement notification and asks Android to resume the tunnel only if the owner left it enabled. A normal reboot is different. There is no new permission, forced VPN change, new pairing, root grant or always-running recovery service. Android may require a local installation confirmation or restrict the foreground service. This tool is not an unattended-install guarantee.

Start with a known good independent recovery path. For a first update from 4.0.x, keep a verified USB connection or a separately authorized, device-matched system Wireless Debugging endpoint as backup. A forwarded loopback ADB target is not such a backup. A USB-only organizational policy still applies if stricter. On supported later upgrades the same client can proceed over SSH alone after it has proved recovery for the current installed digest on this device, OS build, mode, flavor and key profile. Changed trust, lost journal or changed build requires requalification. Never infer support from a version number alone.

- Android 10: no platform Wireless Debugging; a previously prepared authorized local ADB endpoint must still be available. This tool does not enable it after reboot.
- Android 11+: the local TLS port is discovered by the application; do not supply a pairing code or guess an internal port.
- Full, RuStore and Huawei: only a matching installed flavor and the corresponding official standalone APK are accepted. No AAB, split installation or cross-flavor migration. Root-only modes are unavailable on Huawei. Managed devices and app stores may impose additional restrictions; use their required installation flow.

## Can I update without a cable?

Yes. The APK travels over SSH to Android’s package installer. Replacing the app stops the old SSH process, so losing that connection is expected. The new APK can resume a previously enabled tunnel after `MY_PACKAGE_REPLACED`. This does not change the owner’s Stop choice or start the tunnel after a reboot.

| Situation | What to do |
| --- | --- |
| First upgrade, including from 4.0.x, or no matching proof | Keep a separate authorized route to the same phone. USB is one option; an already connected Android Wireless Debugging transport is another. |
| Later upgrade on a verified profile | Run `check` without `--backup-id` or `--via-backup`. Proceed over SSH alone only if the owner permits it and the result is `READY`. |
| `BLOCKED` / `unproven_recovery` | Check the journal and profile. Recheck with independent recovery; never edit the journal to manufacture proof. |
| `ALREADY_CURRENT` | The APK matches. Nothing was installed. See [same-version reinstalls](#same-version-reinstalls). |

The client uses the last `VERIFIED` record in the same state directory, including successful SSH proof, installed digest, OS build, app UID, mode, edition and pinned identity. A manual USB install, a version number or a local SSH banner cannot substitute for that record. A new ADB transport ID is normal after reconnecting. Match the serial, model and Android user before using it. A second forward through this app is not independent.

## Operator workflow

The following example is for an authorized test device with a verified independent USB transport on the same workstation. The SSH connection performs the transfer and commit; the backup ID is used for identity and safety checks only. Set variables from trusted inventory. `KEY_FILE` is a path, never the contents of a key. Keep the journal private and use the same state directory for every command on one device.

```sh
# Run from a trusted checkout. With the four downloaded scripts in one
# directory, run there and set CLIENT=./adbssh_update.py.
CLIENT=tools/adbssh_update.py
set -- --serial "$SERIAL" --model "$MODEL" --host "$HOST" --key "$KEY_FILE" --known-hosts "$PINS" --flavor full --apk "$APK" --manifest "$MANIFEST"

# First upgrade: find the authorized transport_id in adb devices -l.
python3 "$CLIENT" check "$@" --backup-id "$BACKUP_ID"
```

Only after `READY`, review the exact device, release and digest. Set `OPERATION` to the returned `operation` after approval. Keep the same options for `apply`.

```sh
python3 "$CLIENT" apply "$@" --backup-id "$BACKUP_ID" --approve "$OPERATION"
```

For a **later release**, set `APK` and `MANIFEST` to that release and rebuild the argument list above. Check again and use only the newly approved ID. Do not run both workflows for one release.

```sh
python3 "$CLIENT" check "$@"
# Only after READY and approval of this specific operation:
python3 "$CLIENT" apply "$@" --approve "$NEW_OPERATION"
```

If interrupted, read local status first. For a pending operation, use its original ID and profile; retain the verified backup option if applicable. The example below is for the SSH-only case.

```sh
python3 "$CLIENT" status --serial "$SERIAL"
python3 "$CLIENT" resume "$@" --approve "$NEW_OPERATION"
```

- `check` reads identity, package, signatures and available space without installing or changing phone settings. `READY` is not authorization. Supply an independently confirmed release manifest and exact APK filename. Keep Android Build Tools on PATH or specify the absolute tool paths.
- `apply` requires the operation ID from the reviewed check. One OS installer session per operation. The client never removes the installed package. If the system prompts, confirm on the device; a timeout alone is not evidence of a prompt. `--via-backup` explicitly selects an already verified independent system path when the original server failed. The previous mode must still be known.
- `status` is local only. `resume` reconciles the operation without submitting an installation. If the client was interrupted, inspect the installer state before doing anything else. Do not delete a pending journal or start a second install.
- `VERIFIED` requires a fresh SSH login with the expected key, correct Android serial, model and user, unchanged app UID, expected version, code, byte digest and service mode. `ALREADY_CURRENT` is a byte-for-byte match, not a new installation. `INSTALLED_NOT_REACHABLE` and `INSTALLED_DISABLED` do not prove a new SSH login. An unknown result is never retried as another installation.
- Exit 0 means READY, ALREADY_CURRENT, INSTALLED_DISABLED or VERIFIED; always check the status field. Other results return 2. The polling window defaults to 30 seconds plus bounded subprocess time. No background task or permanent forward is left behind.

If SSH or Android authorization fails, verify the existing pin with the owner over a trusted independent path. Do not weaken host key checks. When the IP changes use an explicitly verified host and the same pinned alias. Do not switch off Wireless Debugging.

For a nonstandard port, OpenSSH normally looks up `[host]:port` in the pinned file. Omit `--host-key-alias` for that exact default lookup. The option accepts a plain alias, not a bracketed host and port. Do not drop a distinct alias or accept a replacement key to make a check pass.

## Interrupted operations

Approval includes the SHA-256 fingerprint of the client public key derived by OpenSSH, not its path. Changing the key or OS profile requires a new check and independent recovery. Private keys are not copied.
Before the durable INSTALLING barrier, resume checks the old APK and UID and closes an interrupted request as FAILED. Android expires uncommitted orphan sessions; the client never cancels a session by a stale numeric ID. Run check again and approve the new operation. After the barrier a missing reply never permits automatic retry.
For a stopped service, only shell UID 2000 with DUMP can read the saved enabled flag via the read-only agent_state provider. A missing result is not proof of Stop.

When the service is absent, direct recovery requires the shell-only `get_enabled` and `get_wireless` readbacks and an explicit enabled choice. Older versions with no live diagnostics cannot prove the mode. The client blocks rather than guessing it.

## Same-version reinstalls

The 4.1.1 CLI has **no force-reinstall option**. Both `check` and `apply` skip identical bytes. A request to check for updates is not permission to reinstall. Do not clear the journal, alter the APK or call internal functions to bypass this behavior.

In a separate, explicitly authorized Android PackageInstaller reinstall of 4.1.1 over itself, the phone had already demonstrated automatic recovery. The SSH connection dropped at commit. A new pinned SSH session confirmed the phone and shell identity, original UID, APK digest, mode and enabled choice. The installer reported `mFinalStatus=1` and `mSessionApplied=true` for that session and `lastUpdateTime` advanced. This was a cable-free reinstall, not a new version or a standard CLI `VERIFIED` record.

For an identical APK, version and SHA-256 alone cannot establish that replacement happened. Compare the pre-install and post-install timestamps (`adb -t "$TRANSPORT_ID" shell dumpsys package name.krot.adbsshtunnel`) and the recorded session result where available. Verify access separately. If evidence is missing, report the result as unknown; do not issue a second commit.
