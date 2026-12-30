#!/usr/bin/env bash
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$root"

CERT_SHA256="dc2e82bcffeb5bed6cdc2f0a6db12368a9437bd307deb79b7730f58dd523fee0"
: "${ANDROID_HOME:?Prepared Android SDK is missing}"
: "${ANDROID_RELEASE_KEYSTORE_BASE64:?Missing release keystore secret}"
: "${ANDROID_RELEASE_KEYSTORE_PASSWORD:?Missing release keystore password secret}"
: "${ANDROID_RELEASE_KEY_PASSWORD:?Missing release key password secret}"
: "${ANDROID_RELEASE_KEY_ALIAS:?Missing release key alias secret}"

gradle_bin="${GRADLE_BIN:-}"
if [[ -z "$gradle_bin" || ! -x "$gradle_bin" ]]; then
  for candidate in \
    "${ARC_CACHE_DIR:-}/toolchain/gradle/gradle-8.11.1/bin/gradle" \
    "$root/gradlew" \
    "$(command -v gradle 2>/dev/null || true)"; do
    if [[ -n "$candidate" && -x "$candidate" ]]; then gradle_bin="$candidate"; break; fi
  done
fi
if [[ -z "$gradle_bin" || ! -x "$gradle_bin" ]]; then
  echo "Gradle 8.11.1 is required; set GRADLE_BIN" >&2
  exit 1
fi

toolchain="$ANDROID_HOME/build-tools/36.0.0"
test -x "$toolchain/zipalign"
test -x "$toolchain/apksigner"
test -x "$toolchain/aapt"

keystore="${RUNNER_TEMP:-${TMPDIR:-/tmp}}/adbssh-huawei-release-$$.p12"
trap 'rm -f "$keystore"' EXIT
umask 077
printf '%s' "$ANDROID_RELEASE_KEYSTORE_BASE64" | base64 --decode > "$keystore"
unset ANDROID_RELEASE_KEYSTORE_BASE64

"$gradle_bin" --no-daemon --console plain --no-configuration-cache \
  assembleHuaweiRelease

python3 tools/check-release-apks.py --aapt "$toolchain/aapt" --flavor huawei

version="$(python3 - <<'PY'
import re
from pathlib import Path
text = Path('app/build.gradle').read_text(encoding='utf-8')
print(re.search(r"versionName '([^']+)'", text).group(1))
PY
)"

unsigned_count="$(find app/build/outputs/apk/huawei/release -maxdepth 1 -name '*-unsigned.apk' | wc -l)"
if [[ "$unsigned_count" != "1" ]]; then
  echo "Expected one unsigned Huawei APK, found $unsigned_count" >&2
  exit 1
fi
unsigned="$(find app/build/outputs/apk/huawei/release -maxdepth 1 -name '*-unsigned.apk' -print -quit)"
mkdir -p dist
aligned="$RUNNER_TEMP/adbssh-huawei-aligned-$$.apk"
trap 'rm -f "$keystore" "$aligned"' EXIT
"$toolchain/zipalign" -f -P 16 4 "$unsigned" "$aligned"
name="ADB-SSH-Tunnel-${version}-huawei.apk"
output="dist/$name"
"$toolchain/apksigner" sign \
  --ks "$keystore" \
  --ks-key-alias "$ANDROID_RELEASE_KEY_ALIAS" \
  --ks-pass env:ANDROID_RELEASE_KEYSTORE_PASSWORD \
  --key-pass env:ANDROID_RELEASE_KEY_PASSWORD \
  --out "$output" "$aligned"
rm -f "$aligned"

cert_report="$("$toolchain/apksigner" verify --verbose --print-certs "$output")"
actual="$(sed -n 's/^Signer #1 certificate SHA-256 digest: //p' <<<"$cert_report" | head -n 1 | tr 'A-F' 'a-f')"
if [[ "$actual" != "$CERT_SHA256" ]]; then
  echo "Unexpected signing certificate SHA-256: ${actual:-missing}" >&2
  rm -f "$output"
  exit 1
fi
if grep -q '^Signer #2 ' <<<"$cert_report"; then
  echo "Expected exactly one release signer" >&2
  rm -f "$output"
  exit 1
fi

badging="$("$toolchain/aapt" dump badging "$output" | head -n 1)"
if [[ "$badging" != *"name='name.krot.adbsshtunnel'"* || "$badging" != *"versionName='$version'"* ]]; then
  echo "Unexpected signed package/version: $badging" >&2
  rm -f "$output"
  exit 1
fi

(cd dist && sha256sum "$name" > "$name.sha256")
echo "Signed Huawei APK: dist/$name"
echo "Certificate SHA-256: $actual"
