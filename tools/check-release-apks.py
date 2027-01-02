"""Validate actual release manifests, root-free Huawei payload, and native libraries."""
import argparse
from pathlib import Path
import re
import struct
import subprocess
import zipfile


ABIS = {'armeabi-v7a': (1, 40), 'arm64-v8a': (2, 183), 'x86_64': (2, 62)}
FLAVORS = ('full', 'rustore', 'huawei')
TUNNEL_SERVICE = 'com.hardbacknutter.sshd.SshdService'
FGS_REQUIRED = {
    'android.permission.FOREGROUND_SERVICE',
    'android.permission.FOREGROUND_SERVICE_CONNECTED_DEVICE',
}
FGS_FORBIDDEN = {
    'android.permission.FOREGROUND_SERVICE_LOCATION',
    'android.permission.FOREGROUND_SERVICE_SPECIAL_USE',
}
CONNECTED_DEVICE_TYPE = 0x10
ROOT_COMPONENTS = ('RootSetupReceiver', 'RootMaintenanceJob')
ROOT_CLASSES = (
    'RootHelper', 'RootSettings', 'RootPolicy', 'RootSession', 'RootGuardCheck',
    'RootRetryBackoff', 'RootMaintenanceJob', 'RootSetupReceiver', 'RootWifiIdentityRoot',
    'RootWifiSnapshot', 'BluetoothPanRecoveryRoot', 'BluetoothPanRecovery',
    'WirelessDebuggingHold', 'WirelessHoldPolicy',
)
ROOT_TEXT = re.compile(
    r'(?i)(\broot\b|\bsu -c\b|su was not found|program \\?"su\\?"|\bra[ií]z\b|superuser|'
    r'root[-_ ]controller|WRITE_SECURE_SETTINGS|keep-enabled|persistent protected ADB)')
FORBIDDEN_DEX_LITERALS = (
    '/data/adb/adb-ssh-tunnel/root-controller', 'Root required', 'Cannot run program "su"',
    'Root controller request failed', 'Root ADB', 'Install / update ADB controller',
    'Root check failed', 'Root helper', 'Persistent protected ADB',
    'Keep Wireless Debugging enabled', 'WRITE_SECURE_SETTINGS', 'root_guard_ready',
    'USB debugging needs root', 'USB debugging requires root', 'use root mode',
    'Endpoint is not root ADB', 'Invalid root ADB port',
)


def validate_executable(image, abi):
    elf_class, machine = ABIS[abi]
    header_size = 52 if elf_class == 1 else 64
    if (len(image) < header_size or image[:6] != b'\x7fELF' + bytes((elf_class, 1))
            or struct.unpack_from('<HH', image, 16) != (3, machine)):
        raise ValueError('invalid native executable')
    if elf_class == 1:
        phoff = struct.unpack_from('<I', image, 28)[0]
        phsize, phcount = struct.unpack_from('<HH', image, 42)
        minimum_phsize = 32
    else:
        phoff = struct.unpack_from('<Q', image, 32)[0]
        phsize, phcount = struct.unpack_from('<HH', image, 54)
        minimum_phsize = 56
    if phsize < minimum_phsize or phoff < header_size or phoff + phsize * phcount > len(image):
        raise ValueError('invalid ELF program headers')
    if not any(struct.unpack_from('<I', image, phoff + i * phsize)[0] == 3
               for i in range(phcount)):
        raise ValueError('native daemon has no ELF interpreter')


def validate_foreground_service(permissions, manifest_tree, flavor):
    """The user-started tunnel is a connectedDevice FGS, never location/specialUse."""
    forbidden = sorted(FGS_FORBIDDEN & permissions)
    if forbidden:
        raise SystemExit(flavor + ': forbidden foreground-service permission: ' + ', '.join(forbidden))
    missing = sorted(FGS_REQUIRED - permissions)
    if missing:
        raise SystemExit(flavor + ': missing foreground-service permission: ' + ', '.join(missing))
    lines = manifest_tree.splitlines()
    for index, line in enumerate(lines):
        if 'E: service' not in line:
            continue
        block = []
        for following in lines[index + 1:]:
            if following.lstrip().startswith('E: '):
                break
            block.append(following)
        if not any('android:name(' in row and '="' + TUNNEL_SERVICE + '"' in row for row in block):
            continue
        declared = [row for row in block if 'android:foregroundServiceType(' in row]
        match = re.search(r'\)(0x[0-9a-fA-F]+)\s*$', declared[0]) if len(declared) == 1 else None
        if not match or int(match.group(1), 16) != CONNECTED_DEVICE_TYPE:
            raise SystemExit(flavor + ': ' + TUNNEL_SERVICE + ' must declare only connectedDevice foreground type')
        return
    raise SystemExit(flavor + ': ' + TUNNEL_SERVICE + ' service declaration not found')


def validate_no_root_components(manifest_tree, flavor):
    if flavor != 'huawei':
        return
    found = [name for name in ROOT_COMPONENTS if name in manifest_tree]
    if found:
        raise SystemExit('huawei: forbidden manifest components: ' + ', '.join(found))


def validate_r8_mapping(mapping, flavor):
    if flavor != 'huawei':
        return
    found = [name for name in ROOT_CLASSES if re.search(r'\b' + re.escape(name) + r'\b', mapping)]
    if found:
        raise SystemExit('huawei: forbidden root classes in R8 mapping: ' + ', '.join(found))


def root_resource_hits(resources):
    """Return visible resource values or resource entries that still mention root features."""
    hits = []
    for line in resources.splitlines():
        if ROOT_TEXT.search(line):
            hits.append(line.strip())
    for value in re.findall(r'\(string(?:8|16)?\)\s+"((?:[^"\\]|\\.)*)"', resources):
        if ROOT_TEXT.search(value):
            hits.append(value)
    return hits


def dex_strings(data):
    count, table = struct.unpack_from('<II', data, 56)
    for index in range(count):
        offset = struct.unpack_from('<I', data, table + index * 4)[0]
        while data[offset] & 0x80:
            offset += 1
        offset += 1  # ULEB128 UTF-16 length, then modified UTF-8.
        yield data[offset:data.index(b'\0', offset)].decode('utf-8', errors='replace')


def forbidden_dex_hits(strings):
    hits = set()
    for value in strings:
        if value == 'su' or value.startswith('su -c'):
            hits.add(value)
        for token in FORBIDDEN_DEX_LITERALS:
            if token in value:
                hits.add(value)
    return sorted(hits)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--aapt', required=True)
    parser.add_argument('--flavor', choices=FLAVORS, action='append')
    args = parser.parse_args()
    flavors = args.flavor or FLAVORS
    root = Path(__file__).resolve().parents[1]
    config = (root / 'app/build.gradle').read_text(encoding='utf-8')
    version = re.search(r"versionName '([^']+)'", config).group(1)
    code = re.search(r'versionCode (\d+)', config).group(1)
    permission_sets = {}
    native_payloads = {}
    for flavor in flavors:
        apks = list((root / f'app/build/outputs/apk/{flavor}/release').glob('*-unsigned.apk'))
        if len(apks) != 1:
            raise SystemExit(f'{flavor}: expected one unsigned release APK, found {len(apks)}')
        apk = apks[0]
        badging = subprocess.check_output([args.aapt, 'dump', 'badging', str(apk)], text=True)
        package = dict(re.findall(r"(\w+)='([^']*)'", badging.splitlines()[0]))
        if (package.get('name'), package.get('versionName'), package.get('versionCode')) != (
                'name.krot.adbsshtunnel', version, code):
            raise SystemExit(f'{flavor}: unexpected package or release version: {package}')
        if "sdkVersion:'29'" not in badging:
            raise SystemExit(f'{flavor}: Android 10 (API 29) must be supported')
        native_line = next((line for line in badging.splitlines() if line.startswith('native-code:')), '')
        if set(re.findall(r"'([^']+)'", native_line)) != set(ABIS):
            raise SystemExit(f'{flavor}: unexpected packaged ABIs: {native_line}')
        permissions = set(re.findall(r"uses-permission(?:-sdk-23)?: name='([^']+)'", badging))
        manifest_tree = subprocess.check_output(
            [args.aapt, 'dump', 'xmltree', str(apk), 'AndroidManifest.xml'], text=True)
        validate_foreground_service(permissions, manifest_tree, flavor)
        validate_no_root_components(manifest_tree, flavor)
        has_hold = 'android.permission.WRITE_SECURE_SETTINGS' in permissions
        if has_hold != (flavor == 'full'):
            raise SystemExit(f'{flavor}: incorrect WRITE_SECURE_SETTINGS declaration')
        permission_sets[flavor] = permissions
        with zipfile.ZipFile(apk) as archive:
            names = archive.namelist()
            if flavor == 'huawei':
                root_names = [name for name in names if 'root-controller' in name]
                if root_names:
                    raise SystemExit(f'huawei: root artifacts packaged: {root_names}')
            for abi in ABIS:
                required = [f'lib/{abi}/libjni-dropbear.so', f'lib/{abi}/libtunnel-server.so']
                if flavor != 'huawei':
                    required.append(f'assets/{abi}/root-controller')
                for name in required:
                    if name not in names or archive.getinfo(name).file_size == 0:
                        raise SystemExit(f'{flavor}: missing or empty native payload {name}')
                    image = archive.read(name)
                    if name.endswith('/libjni-dropbear.so'):
                        required_entry = b'Java_com_hardbacknutter_sshd_SshdService_loadedDropbearVersion\0'
                        if required_entry not in image:
                            raise SystemExit(f'{flavor}: missing lazy version JNI entry in {name}')
                    if name in native_payloads and native_payloads[name] != image:
                        raise SystemExit(f'{flavor}: native payload differs from full: {name}')
                    native_payloads[name] = image
                for name in ([f'lib/{abi}/libtunnel-server.so'] +
                             ([f'assets/{abi}/root-controller'] if flavor != 'huawei' else [])):
                    try:
                        validate_executable(archive.read(name), abi)
                    except ValueError as error:
                        raise SystemExit(f'{flavor}: {error}: {name}') from error
            if flavor == 'huawei':
                strings = [value for name in names if re.fullmatch(r'classes\d*\.dex', name)
                           for value in dex_strings(archive.read(name))]
                hits = forbidden_dex_hits(strings)
                if hits:
                    raise SystemExit('huawei: forbidden DEX strings: ' + ', '.join(hits[:10]))
        if flavor == 'huawei':
            resources = subprocess.check_output([args.aapt, 'dump', 'resources', str(apk)], text=True)
            hits = root_resource_hits(resources)
            if hits:
                raise SystemExit('huawei: forbidden root resources: ' + ' | '.join(hits[:5]))
        mapping = root / f'app/build/outputs/mapping/{flavor}Release/mapping.txt'
        if not mapping.is_file():
            raise SystemExit(f'{flavor}: R8 mapping is missing: {mapping}')
        validate_r8_mapping(mapping.read_text(encoding='utf-8'), flavor)
        print(f'{flavor}: {version}, package and native payloads verified; keep-enabled={has_hold}')
    if {'full', 'rustore'} <= set(permission_sets):
        if permission_sets['full'] - {'android.permission.WRITE_SECURE_SETTINGS'} != permission_sets['rustore']:
            raise SystemExit('Unexpected permission differences between full and rustore')
    if {'rustore', 'huawei'} <= set(permission_sets):
        if permission_sets['rustore'] != permission_sets['huawei']:
            raise SystemExit('Unexpected permission differences between rustore and huawei')


if __name__ == '__main__':
    main()
