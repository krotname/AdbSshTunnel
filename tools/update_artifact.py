"""Offline verifier for official stable Android releases; no device access."""

from __future__ import annotations

import hashlib
import json
from pathlib import Path
import re
import subprocess
import tempfile
import zipfile

PACKAGE = "name.krot.adbsshtunnel"
CERTIFICATE = "dc2e82bcffeb5bed6cdc2f0a6db12368a9437bd307deb79b7730f58dd523fee0"
PROTOCOL = PACKAGE + ".AGENT_UPDATE_PROTOCOL"
FLAVORS = ("full", "rustore", "huawei")
_STABLE = r"(?:0|[1-9][0-9]{0,8})(?:[.](?:0|[1-9][0-9]{0,8})){2}"
_MAX_APK = 128 * 1024 * 1024


def _require(ok, category):
    if not ok:
        raise ValueError(category)


def _unique(pairs):
    result = dict(pairs)
    _require(len(result) == len(pairs), "manifest")
    return result


def _release(manifest, candidate, flavor):
    try:
        with manifest.open("rb") as stream:
            raw = stream.read(1024 * 1024 + 1)
        _require(len(raw) <= 1024 * 1024, "manifest")
        data = json.loads(raw.decode("utf-8-sig"), object_pairs_hook=_unique)
        version, code = data["version"], data["version_code"]
        _require(re.fullmatch(_STABLE, version) and type(code) is int, "manifest")
        _require(data["certificate_sha256"] == CERTIFICATE, "manifest")
        items = data["artifacts"]
        _require(isinstance(items, list), "manifest")
        index = _unique([(item["file"], item) for item in items])
        name = f"ADB-SSH-Tunnel-{version}-{flavor}.apk"
        entry = index[name]
        size, digest = entry["bytes"], entry["sha256"]
        _require(type(size) is int and 0 < size <= _MAX_APK, "manifest")
        _require(re.fullmatch("[0-9a-f]{64}", digest), "manifest")
    except (OSError, KeyError, ValueError, TypeError, RecursionError):
        raise ValueError("manifest") from None
    _require(candidate.name == name, "flavor")
    return version, code, size, digest


def _hash(path, copy=None):
    digest = hashlib.sha256()
    size = 0
    with path.open("rb") as stream:
        while block := stream.read(1024 * 1024):
            size += len(block)
            _require(size <= _MAX_APK, "artifact")
            digest.update(block)
            if copy is not None:
                copy.write(block)
    _require(size, "artifact")
    return size, digest.hexdigest()


def _run(executable, *args, error="tool"):
    try:
        result = subprocess.run([executable, *args], stdin=subprocess.DEVNULL,
                                capture_output=True, timeout=45)
        output = result.stdout.decode("utf-8")
    except (OSError, ValueError, subprocess.SubprocessError):
        raise ValueError("tool") from None
    _require(result.returncode == 0, error)
    return output.splitlines()


def _one(lines, prefix, category):
    matches = [line for line in lines if line.startswith(prefix)]
    _require(len(matches) == 1, category)
    return matches[0]


def _signature(path, apksigner):
    lines = _run(apksigner, "verify", "--verbose", "--print-certs", str(path),
                 error="signature")
    _require("Verifies" in lines and any(
        f"Verified using v{v} scheme (APK Signature Scheme v{v}): true" in lines
        for v in (2, 3)), "signature")
    count = _one(lines, "Number of signers:", "certificate")
    certs = [line for line in lines if " certificate SHA-256 digest:" in line]
    _require(count == "Number of signers: 1" and certs == [
        f"Signer #1 certificate SHA-256 digest: {CERTIFICATE}"], "certificate")


def _badging(lines, sdk, abis):
    package = _one(lines, "package:", "package")
    match = re.match(r"package: name='([^']+)' versionCode='([1-9][0-9]{0,9})' "
                     rf"versionName='({_STABLE})'(?: |$)", package)
    _require(match and match[1] == PACKAGE and " split=" not in package, "package")
    _require("application-debuggable" not in lines and "application-testOnly" not in lines, "package")
    minimum = _one(lines, "sdkVersion:", "sdk")
    api = re.fullmatch(r"sdkVersion:'([1-9][0-9]{0,2})'", minimum)
    _require(api and 29 <= int(api[1]) <= sdk, "sdk")
    native = _one(lines, "native-code:", "abi")
    _require(re.fullmatch(r"native-code:(?: +'[a-z0-9_-]+')+", native), "abi")
    targets = set(re.findall(r"'([^']+)'", native))
    _require(targets.intersection(abis), "abi")
    return match[3], int(match[2]), targets


def _elements(lines):
    """Associate aapt attributes with their exact element, not nearby siblings."""
    stack = []
    for line in lines:
        text = line.lstrip()
        indent = len(line) - len(text)
        if text.startswith("E: "):
            while stack and indent <= stack[-1][0]:
                stack.pop()
            stack.append((indent, text.split()[1]))
            attrs = {}
            yield tuple(tag for _, tag in stack), attrs
        elif text.startswith("A: android:") and stack:
            key, _, value = text[3:].partition("=")
            _require(indent == stack[-1][0] + 2 and key not in attrs, "package")
            attrs[key] = value.partition(" (Raw: ")[0]


def _distribution(path, lines, targets, flavor, candidate):
    elements = list(_elements(lines))
    app = ("manifest", "application")
    name = "android:name(0x01010003)"
    _require(sum(tags == app for tags, _ in elements) == 1, "package")
    names = [(tags, attrs.get(name)) for tags, attrs in elements]
    secure = (("manifest", "uses-permission"),
              json.dumps("android.permission.WRITE_SECURE_SETTINGS"))
    _require(names.count(secure) == int(flavor == "full"), "flavor")
    for tag, cls in (("receiver", "RootSetupReceiver"), ("service", "RootMaintenanceJob")):
        item = (app + (tag,), json.dumps(PACKAGE + "." + cls))
        _require(names.count(item) == int(flavor != "huawei"), "flavor")

    with zipfile.ZipFile(path) as apk:
        files = set(apk.namelist())
        _require(len(files) == len(apk.infolist()), "artifact")
        for abi in targets:
            for lib in ("libjni-dropbear.so", "libtunnel-server.so"):
                _require(f"lib/{abi}/{lib}" in files, "abi")
        roots = {n for n in files if n.endswith("/root-controller")}
        expected = {f"assets/{abi}/root-controller" for abi in targets}
        _require(roots == (set() if flavor == "huawei" else expected), "flavor")

    if candidate:
        markers = [(tags, attrs) for tags, attrs in elements
                   if attrs.get(name) == json.dumps(PROTOCOL)]
        _require(markers == [(app + ("meta-data",), {
            name: json.dumps(PROTOCOL), "android:value(0x01010024)": "(type 0x10)0x1",
        })], "protocol")


def verify_update(installed: Path, candidate: Path, manifest: Path, *, sdk: int,
                  abis: list[str], aapt: str, apksigner: str, flavor: str) -> dict:
    """Verify a pulled base APK and an official release using trusted SDK tools.

    ValueError categories: manifest, artifact, signature, certificate, package,
    version, downgrade, sdk, abi, flavor, protocol, tool, changed. Recheck the
    returned digest against the bytes actually staged before committing.
    """
    _require(flavor in FLAVORS, "flavor")
    _require(type(sdk) is int and sdk >= 29, "sdk")
    _require(isinstance(abis, list) and abis and all(
        isinstance(a, str) and re.fullmatch("[a-z0-9_-]+", a) for a in abis), "abi")
    version, code, size, digest = _release(manifest, candidate, flavor)

    def inspect(source, snapshot, new):
        with snapshot.open("xb") as stream:
            fingerprint = _hash(source, stream)
        if new:
            _require(fingerprint == (size, digest), "artifact")
        _signature(snapshot, apksigner)
        lines = _run(aapt, "dump", "badging", str(snapshot))
        label, number, targets = _badging(lines, sdk, abis)
        xml = _run(aapt, "dump", "xmltree", str(snapshot), "AndroidManifest.xml")
        _distribution(snapshot, xml, targets, flavor, new)
        return label, number, fingerprint

    try:
        # Each tool sees the same private snapshot, even if the download changes.
        with tempfile.TemporaryDirectory() as directory:
            before, old_code, old_hash = inspect(installed, Path(directory) / "base.apk", False)
            label, number, new_hash = inspect(candidate, Path(directory) / "new.apk", True)
            _require(_hash(candidate) == new_hash and _hash(installed) == old_hash, "changed")
    except (OSError, zipfile.BadZipFile, NotImplementedError, UnicodeError):
        raise ValueError("artifact") from None

    _require((version, code) == (label, number), "version")
    current = (version, code) == (before, old_code)
    if current:
        _require(old_hash == new_hash, "changed")
    else:
        _require(code > old_code and tuple(map(int, version.split("."))) >
                 tuple(map(int, before.split("."))), "downgrade")
    return {"before_code": old_code, "before_version": before, "version": version,
            "code": code, "sha256": digest, "bytes": size, "certificate_sha256": CERTIFICATE,
            "flavor": flavor, "current": current}
