"""Regression coverage for release payload and foreground-service checks."""
import importlib.util
from pathlib import Path
import struct
import unittest

spec = importlib.util.spec_from_file_location('release_apks', Path(__file__).with_name('check-release-apks.py'))
release_apks = importlib.util.module_from_spec(spec)
spec.loader.exec_module(release_apks)


def executable(abi, interpreter=True):
    elf_class, machine = release_apks.ABIS[abi]
    header_size, phsize = (52, 32) if elf_class == 1 else (64, 56)
    image = bytearray(header_size + phsize)
    image[:6] = b'\x7fELF' + bytes((elf_class, 1))
    struct.pack_into('<HH', image, 16, 3, machine)
    struct.pack_into('<I' if elf_class == 1 else '<Q', image, 28 if elf_class == 1 else 32, header_size)
    struct.pack_into('<HH', image, 42 if elf_class == 1 else 54, phsize, 1)
    struct.pack_into('<I', image, header_size, 3 if interpreter else 1)
    return image


class NativePayloadTests(unittest.TestCase):
    def test_supported_architectures(self):
        for abi in release_apks.ABIS:
            with self.subTest(abi=abi):
                release_apks.validate_executable(executable(abi), abi)

    def test_wrong_architecture(self):
        with self.assertRaisesRegex(ValueError, 'invalid native executable'):
            release_apks.validate_executable(executable('arm64-v8a'), 'armeabi-v7a')

    def test_missing_interpreter(self):
        for abi in release_apks.ABIS:
            with self.subTest(abi=abi), self.assertRaisesRegex(ValueError, 'no ELF interpreter'):
                release_apks.validate_executable(executable(abi, False), abi)

    def test_truncated_headers(self):
        for abi in release_apks.ABIS:
            with self.subTest(abi=abi), self.assertRaisesRegex(ValueError, 'invalid ELF program headers'):
                release_apks.validate_executable(executable(abi)[:-1], abi)


def manifest_tree(service_type='0x10', service_name=None):
    name = service_name or release_apks.TUNNEL_SERVICE
    return '\n'.join([
        '      E: service (line=75)',
        f'        A: android:name(0x01010003)="{name}" (Raw: "{name}")',
        f'        A: android:foregroundServiceType(0x01010599)=(type 0x11){service_type}',
        '      E: service (line=83)',
        '        A: android:name(0x01010003)="name.krot.adbsshtunnel.TunnelTile"',
        '        A: android:foregroundServiceType(0x01010599)=(type 0x11)0x40000000',
    ])


class ForegroundServiceTests(unittest.TestCase):
    def permissions(self, *extra):
        return release_apks.FGS_REQUIRED | set(extra)

    def test_connected_device_is_accepted(self):
        release_apks.validate_foreground_service(self.permissions(), manifest_tree(), 'rustore')

    def test_legacy_special_use_permission_is_rejected(self):
        permissions = self.permissions('android.permission.FOREGROUND_SERVICE_SPECIAL_USE')
        with self.assertRaisesRegex(SystemExit, 'forbidden foreground-service permission'):
            release_apks.validate_foreground_service(permissions, manifest_tree(), 'rustore')

    def test_location_permission_is_rejected(self):
        permissions = self.permissions('android.permission.FOREGROUND_SERVICE_LOCATION')
        with self.assertRaisesRegex(SystemExit, 'forbidden foreground-service permission'):
            release_apks.validate_foreground_service(permissions, manifest_tree(), 'full')

    def test_connected_device_permission_is_required(self):
        permissions = self.permissions() - {'android.permission.FOREGROUND_SERVICE_CONNECTED_DEVICE'}
        with self.assertRaisesRegex(SystemExit, 'missing foreground-service permission'):
            release_apks.validate_foreground_service(permissions, manifest_tree(), 'rustore')

    def test_wrong_service_type_is_rejected(self):
        for value in ('0x40000000', '0x8', '0x18'):
            with self.subTest(value=value), self.assertRaisesRegex(SystemExit, 'connectedDevice'):
                release_apks.validate_foreground_service(self.permissions(), manifest_tree(value), 'full')

    def test_other_services_do_not_satisfy_tunnel_check(self):
        with self.assertRaisesRegex(SystemExit, 'declaration not found'):
            release_apks.validate_foreground_service(self.permissions(), manifest_tree(service_name='x.Other'), 'full')


class DistributionBoundaryTests(unittest.TestCase):
    def test_huawei_resource_scan_rejects_root_wording_in_every_locale(self):
        for text in (
            'resource 0x7f010001 string/root_adb: t=0x03 d=...\n'
            '      (string8) "Root ADB (port 5555)"\n',
            'resource 0x7f010001 string/usb_failed: ...\n      (string8) "Compruebe la raíz."\n',
            'resource 0x7f010001 string/wireless_hold_setup: ...\n'
            '      (string8) "pm grant ... WRITE_SECURE_SETTINGS"\n',
        ):
            with self.subTest(text=text):
                self.assertTrue(release_apks.root_resource_hits(text))

    def test_huawei_resource_scan_accepts_manual_non_root_ui(self):
        safe = ('resource 0x7f010001 string/wireless_manual: ...\n'
                '      (string8) "Enable Wireless Debugging manually in Developer options."\n')
        self.assertEqual([], release_apks.root_resource_hits(safe))

    def test_huawei_dex_scan_rejects_privileged_command_or_controller_literals(self):
        for value in ('su', 'su -c id', '/data/adb/adb-ssh-tunnel/root-controller',
                      'Root required', 'Install / update ADB controller', 'root_guard_ready'):
            with self.subTest(value=value):
                self.assertTrue(release_apks.forbidden_dex_hits([value, 'status', 'root_mode']))
        self.assertEqual([], release_apks.forbidden_dex_hits(['root_mode', 'Wireless Debugging', 'adb_mode']))

    def test_huawei_manifest_cannot_declare_root_components(self):
        with self.assertRaisesRegex(SystemExit, 'RootMaintenanceJob'):
            release_apks.validate_no_root_components(
                'A: android:name="name.krot.adbsshtunnel.RootMaintenanceJob"', 'huawei')
        release_apks.validate_no_root_components('A: android:name=".MainActivity"', 'huawei')

    def test_huawei_r8_mapping_must_not_contain_root_classes(self):
        with self.assertRaisesRegex(SystemExit, 'RootHelper'):
            release_apks.validate_r8_mapping('name.krot.adbsshtunnel.RootHelper -> a.b:', 'huawei')
        release_apks.validate_r8_mapping('name.krot.adbsshtunnel.Settings -> a.a:', 'huawei')
        release_apks.validate_r8_mapping('name.krot.adbsshtunnel.RootHelper -> a.b:', 'full')


if __name__ == '__main__':
    unittest.main()
