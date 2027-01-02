"""Offline unit tests. Fake only the SDK tools; use real files and APK layouts."""

import hashlib
import json
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import patch
import zipfile

import update_artifact as v


def element(level, tag, name, value=None):
    pad = "  " * level
    lines = [f"{pad}E: {tag} (line=1)",
             f'{pad}  A: android:name(0x01010003)="{name}"']
    if value:
        lines.append(f"{pad}  A: android:value(0x01010024)={value}")
    return lines


class UpdateTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.folder = Path(tmp.name)
        self.base = self.folder / "base.apk"
        self.manifest = self.folder / "RELEASE-MANIFEST.json"
        self.options = dict(aapt="aapt", apksigner="apksigner", sdk=36, abis=["arm64-v8a"])
        self.signature = ["Verifies", "Verified using v3 scheme (APK Signature Scheme v3): true",
                          "Number of signers: 1", f"Signer #1 certificate SHA-256 digest: {v.CERTIFICATE}"]
        self.marker = element(3, "meta-data", v.PROTOCOL, "(type 0x10)0x1")
        self.old = (55, "4.0.2")
        self.new = (56, "4.1.0")
        self.prepare("full")
        sdk = patch.object(v.subprocess, "run", side_effect=self.sdk)
        self.mock = sdk.start()
        self.addCleanup(sdk.stop)

    def prepare(self, flavor):
        self.options["flavor"] = flavor
        self.apk = self.folder / f"ADB-SSH-Tunnel-4.1.0-{flavor}.apk"
        self.xml = ["  E: manifest (line=1)"]
        if flavor == "full":
            self.xml += element(2, "uses-permission", "android.permission.WRITE_SECURE_SETTINGS")
        self.xml.append("    E: application (line=2)")
        if flavor != "huawei":
            self.xml += element(3, "receiver", v.PACKAGE + ".RootSetupReceiver")
            self.xml += element(3, "service", v.PACKAGE + ".RootMaintenanceJob")
        for file in (self.base, self.apk):
            with zipfile.ZipFile(file, "w") as z:
                z.writestr("classes.dex", file.name)
                for lib in ("libjni-dropbear.so", "libtunnel-server.so"):
                    z.writestr("lib/arm64-v8a/" + lib, b"native")
                if flavor != "huawei":
                    z.writestr("assets/arm64-v8a/root-controller", b"root")
        self.entry = dict(file=self.apk.name, bytes=self.apk.stat().st_size,
                          sha256=hashlib.sha256(self.apk.read_bytes()).hexdigest())
        self.data = dict(version="4.1.0", version_code=56, certificate_sha256=v.CERTIFICATE,
                         artifacts=[self.entry])

    def sdk(self, argv, **kwargs):
        new = any(Path(a).name == "new.apk" for a in argv)
        code, version = self.new if new else self.old
        if argv[0] == "apksigner":
            self.assertEqual(argv[1:-1], ["verify", "--verbose", "--print-certs"])
            lines = self.signature
        elif argv[1:3] == ["dump", "badging"]:
            lines = [f"package: name='{v.PACKAGE}' versionCode='{code}' versionName='{version}'",
                     "sdkVersion:'29'", "native-code: 'arm64-v8a'"]
        else:
            self.assertEqual(argv[1:3], ["dump", "xmltree"])
            lines = self.xml + (self.marker if new or self.old == self.new else [])
        return subprocess.CompletedProcess(argv, 0, "\r\n".join(lines).encode(), b"")

    def verify(self):
        self.manifest.write_text(json.dumps(self.data), encoding="utf-8")
        return v.verify_update(self.base, self.apk, self.manifest, **self.options)

    def reject(self, error):
        with self.assertRaisesRegex(ValueError, "^" + error + "$"):
            self.verify()

    def test_upgrade_from_legacy(self):
        for flavor in v.FLAVORS:
            with self.subTest(flavor=flavor):
                self.prepare(flavor)
                self.assertEqual(self.verify(), dict(before_code=55, before_version="4.0.2",
                    code=56, version="4.1.0", sha256=self.entry["sha256"], bytes=self.entry["bytes"],
                    certificate_sha256=v.CERTIFICATE, flavor=flavor, current=False))

    def test_current_requires_identical_bytes_and_protocol(self):
        self.old = self.new
        self.reject("changed")
        self.base.write_bytes(self.apk.read_bytes())
        self.assertTrue(self.verify()["current"])
        self.marker = []
        self.reject("protocol")

    def test_marker_scope_type_and_uniqueness(self):
        for marker in ([], self.marker * 2, element(4, "meta-data", v.PROTOCOL, "(type 0x10)0x1"),
                       element(3, "meta-data", v.PROTOCOL, "(type 0x10)0x2"),
                       element(3, "meta-data", v.PROTOCOL, "(type 0x12)0xffffffff")):
            self.marker = marker
            self.reject("protocol")

    def test_source_flavor_is_not_inferred_from_filename(self):
        full = self.base.read_bytes()
        self.prepare("huawei")
        self.base.write_bytes(full)
        self.reject("flavor")
        self.prepare("rustore")
        self.xml += element(2, "uses-permission", "android.permission.WRITE_SECURE_SETTINGS")
        self.reject("flavor")

    def test_wrong_name_or_manifest(self):
        self.options["flavor"] = "other"
        self.reject("flavor")
        self.options["flavor"] = "full"
        self.data["artifacts"].append(self.entry)
        self.reject("manifest")
        self.data["artifacts"].pop()
        self.data["certificate_sha256"] = "0" * 64
        self.reject("manifest")
        self.mock.assert_not_called()

    def test_hash_and_size(self):
        self.entry["bytes"] += 1
        self.reject("artifact")
        self.entry["bytes"] -= 1
        self.entry["sha256"] = "0" * 64
        self.reject("artifact")

    def test_metadata(self):
        for self.old in ((57, "4.0.9"), (56, "4.0.2"), (55, "4.1.0"), (1, "4.10.0")):
            self.reject("downgrade")
        self.old = (55, "4.0.2")
        self.new = (57, "4.1.0")
        self.reject("version")
        self.new = (56, "4.1.0-test")
        self.reject("package")

    def test_compatibility(self):
        self.options["sdk"] = 28
        self.reject("sdk")
        self.options.update(sdk=35, abis=["x86"])
        self.reject("abi")

    def test_signature_and_pin(self):
        self.signature.append(self.signature[-1])
        self.reject("certificate")
        self.signature.pop()
        self.signature[-1] = self.signature[-1].replace(v.CERTIFICATE, "0" * 64)
        self.reject("certificate")
        self.signature[1] = "Verified using v1 scheme (JAR signing): true"
        self.reject("signature")

    def test_package_and_min_sdk(self):
        lines = [f"package: name='{v.PACKAGE}.other' versionCode='56' versionName='4.1.0'",
                 "sdkVersion:'37'", "native-code: 'arm64-v8a'"]
        with self.assertRaisesRegex(ValueError, "^package$"):
            v._badging(lines, 36, ["arm64-v8a"])
        lines[0] = lines[0].replace(".other", "")
        with self.assertRaisesRegex(ValueError, "^sdk$"):
            v._badging(lines, 36, ["arm64-v8a"])

    def test_renamed_candidate(self):
        self.apk = self.folder / "base.apk"
        self.reject("flavor")
        self.mock.assert_not_called()

    def test_change_during_inspection(self):
        def change(argv, **kwargs):
            if argv[1:3] == ["dump", "xmltree"] and Path(argv[3]).name == "new.apk":
                self.apk.write_bytes(b"different")
            return self.sdk(argv, **kwargs)
        self.mock.side_effect = change
        self.reject("changed")

    def test_malformed_manifest(self):
        for data in ("{", "null", "[]", "[]" * 1000, json.dumps(self.data).replace(
                '"version":', '"version":"0.0.0", "version":')):
            self.manifest.write_text(data, encoding="utf-8")
            with self.assertRaisesRegex(ValueError, "^manifest$"):
                v.verify_update(self.base, self.apk, self.manifest, **self.options)
        self.mock.assert_not_called()

    def test_tool_errors_do_not_leak(self):
        self.mock.side_effect = subprocess.TimeoutExpired("private", 45)
        self.reject("tool")
        self.mock.side_effect = None
        self.mock.return_value = subprocess.CompletedProcess([], 1, b"private", b"private")
        self.reject("signature")


if __name__ == "__main__":
    unittest.main()
