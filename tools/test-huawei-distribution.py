"""Static regression checks for the root-free AppGallery distribution and release boundary."""
from pathlib import Path
import re
import unittest
import xml.etree.ElementTree as ET


ROOT = Path(__file__).resolve().parents[1]
PRIVACY_URL = 'https://github.com/krotname/AdbSshTunnel/blob/main/docs/PRIVACY.md'
CERT = 'dc2e82bcffeb5bed6cdc2f0a6db12368a9437bd307deb79b7730f58dd523fee0'
ROOT_TEXT = re.compile(
    r'(?i)(\broot\b|\bsu -c\b|su was not found|program \\?"su\\?"|\bra[ií]z\b|superuser|'
    r'root[-_ ]controller|WRITE_SECURE_SETTINGS|keep-enabled|persistent protected ADB)')
FORBIDDEN_HUAWEI_TOKENS = (
    'RootHelper', 'RootSettings', 'RootPolicy', 'RootSession', 'RootGuardCheck',
    'RootRetryBackoff', 'RootMaintenanceJob', 'RootSetupReceiver', 'RootWifiIdentityRoot',
    'RootWifiSnapshot', 'BluetoothPanRecoveryRoot', 'BluetoothPanRecovery', 'WirelessDebuggingHold',
    'WirelessHoldPolicy', 'WRITE_SECURE_SETTINGS', '/data/adb/', 'root-controller',
    'ProcessBuilder("su"', "ProcessBuilder(\"su\"",
)


def balanced_block(text, marker):
    start = text.index(marker)
    opening = text.index('{', start + len(marker) - 1)
    depth = 0
    for index in range(opening, len(text)):
        if text[index] == '{':
            depth += 1
        elif text[index] == '}':
            depth -= 1
            if depth == 0:
                return text[start:index + 1]
    raise AssertionError(f'unclosed block: {marker}')


def strings(path):
    return {node.attrib['name']: node.text or '' for node in ET.parse(path).getroot().findall('string')}


class HuaweiDistributionTest(unittest.TestCase):
    def test_gradle_declares_three_distributions_and_root_free_huawei(self):
        gradle = (ROOT / 'app/build.gradle').read_text(encoding='utf-8')
        self.assertIn("versionName '3.14.0'", gradle)
        self.assertIn('versionCode 50', gradle)
        huawei = balanced_block(gradle, 'huawei {')
        self.assertIn("dimension 'distribution'", huawei)
        self.assertIn("'WIRELESS_HOLD_SUPPORTED', 'false'", huawei)
        self.assertIn('-DBUILD_ROOT_CONTROLLER=OFF', huawei)
        self.assertNotIn('ROOT_CONTROLLER_ASSETS_DIR', huawei)
        for flavor in ('full', 'rustore'):
            block = balanced_block(gradle, f'{flavor} {{')
            self.assertIn('-DBUILD_ROOT_CONTROLLER=ON', block)
            self.assertIn('ROOT_CONTROLLER_ASSETS_DIR', block)
        self.assertIn("java.srcDir 'src/rootful/java'", gradle)
        self.assertIn("res.srcDir 'src/rootful/res'", gradle)
        sources = balanced_block(gradle, 'sourceSets {')
        huawei_sources = balanced_block(sources, 'huawei {')
        self.assertIn("jniLibs.srcDir layout.buildDirectory.dir('generated/tunnel-jni/common')", huawei_sources)
        self.assertNotIn('root-controller-assets', huawei_sources)
        self.assertIn("java.srcDirs = ['src/huawei/java']", huawei_sources)
        self.assertIn("res.srcDirs = ['src/huawei/res']", huawei_sources)
        self.assertNotIn('src/rootful', huawei_sources)
        self.assertIn('merge(Full|Rustore|Huawei)', gradle)
        self.assertRegex(gradle, r"java\.srcDirs\s*=\s*\['src/huawei/java'\]")
        self.assertIn("testFull.java.srcDir 'src/testRootful/java'", gradle)
        self.assertIn("testRustore.java.srcDir 'src/testRootful/java'", gradle)
        self.assertIn('merge(Full|Rustore|Huawei)', gradle)
        cmake = (ROOT / 'app/CMakeLists.txt').read_text(encoding='utf-8')
        self.assertIn('option(BUILD_ROOT_CONTROLLER', cmake)
        self.assertIn('if(BUILD_ROOT_CONTROLLER)', cmake)
        self.assertIn('add_dependencies(jni-dropbear root-controller)', cmake)
        self.assertIn("targets 'jni-dropbear', 'tunnel-server'", gradle)

    def test_root_implementation_lives_only_in_rootful_sources(self):
        main_sources = ROOT / 'app/src/main/java'
        huawei_sources = ROOT / 'app/src/huawei/java'
        rootful_sources = ROOT / 'app/src/rootful/java'
        for forbidden in FORBIDDEN_HUAWEI_TOKENS:
            for folder in (main_sources, huawei_sources):
                for source in folder.rglob('*.java'):
                    with self.subTest(token=forbidden, source=source.relative_to(ROOT)):
                        self.assertNotIn(forbidden, source.read_text(encoding='utf-8'))
        self.assertTrue((rootful_sources / 'name/krot/adbsshtunnel/RootHelper.java').is_file())
        self.assertFalse((ROOT / 'app/src/main/java/name/krot/adbsshtunnel/RootHelper.java').exists())
        self.assertFalse(any(huawei_sources.rglob('Root*.java')))
        distribution = (huawei_sources / 'name/krot/adbsshtunnel/Distribution.java').read_text(encoding='utf-8')
        self.assertIn('public boolean rootMode(Context context) { return false; }', distribution)
        self.assertIn('return UsbControlPolicy.Backend.MANUAL;', distribution)

    def test_root_components_are_declared_only_by_rootful_flavors(self):
        main_manifest = (ROOT / 'app/src/main/AndroidManifest.xml').read_text(encoding='utf-8')
        self.assertNotIn('WRITE_SECURE_SETTINGS', main_manifest)
        self.assertNotIn('RootSetupReceiver', main_manifest)
        self.assertNotIn('RootMaintenanceJob', main_manifest)
        self.assertFalse((ROOT / 'app/src/huawei/AndroidManifest.xml').exists())
        full_manifest = (ROOT / 'app/src/full/AndroidManifest.xml').read_text(encoding='utf-8')
        self.assertIn('WRITE_SECURE_SETTINGS', full_manifest)
        for flavor in ('full', 'rustore'):
            manifest = (ROOT / f'app/src/{flavor}/AndroidManifest.xml').read_text(encoding='utf-8')
            self.assertIn('android:name=".RootSetupReceiver"', manifest)
            self.assertIn('android:name=".RootMaintenanceJob"', manifest)
        rustore_manifest = (ROOT / 'app/src/rustore/AndroidManifest.xml').read_text(encoding='utf-8')
        self.assertNotIn('WRITE_SECURE_SETTINGS', rustore_manifest)

    def test_huawei_strings_override_every_root_sensitive_referenced_label(self):
        main_res = ROOT / 'app/src/main/res'
        huawei_res = ROOT / 'app/src/huawei/res'
        rootful_res = ROOT / 'app/src/rootful/res'
        base = strings(main_res / 'values/strings.xml')
        referenced = set()
        for folder in (ROOT / 'app/src/main/java', ROOT / 'app/src/huawei/java'):
            for source in folder.rglob('*.java'):
                referenced.update(re.findall(r'(?<!android\.)R\.string\.([A-Za-z0-9_]+)', source.read_text(encoding='utf-8')))
        sensitive = {key for key, value in base.items() if ROOT_TEXT.search(key + ' ' + value)}
        needed = sensitive & referenced
        self.assertTrue(needed)
        rootful_referenced = set()
        for folder in (ROOT / 'app/src/main/java', ROOT / 'app/src/rootful/java'):
            for source in folder.rglob('*.java'):
                rootful_referenced.update(re.findall(r'(?<!android\.)R\.string\.([A-Za-z0-9_]+)', source.read_text(encoding='utf-8')))
        rootful_base = strings(rootful_res / 'values/strings.xml')
        huawei_base = strings(huawei_res / 'values/strings.xml')
        for locale in sorted(path for path in main_res.glob('values*') if (path / 'strings.xml').is_file()):
            main_values = strings(locale / 'strings.xml')
            rootful_values = strings(rootful_res / locale.name / 'strings.xml')
            self.assertLessEqual(rootful_referenced, set(main_values) | set(rootful_values))
            self.assertFalse(set(main_values) & set(rootful_values))
            self.assertEqual(set(main_values), set(strings(locale / 'strings.xml')))
            overlay_file = huawei_res / locale.name / 'strings.xml'
            self.assertTrue(overlay_file.is_file(), f'missing Huawei overlay for {locale.name}')
            overlay = strings(overlay_file)
            effective = {**main_values, **huawei_base, **overlay}
            for key in referenced:
                self.assertIn(key, effective, f'{locale.name}: missing referenced string {key}')
            for key, value in effective.items():
                self.assertFalse(ROOT_TEXT.search(key + ' ' + value), f'{locale.name}/{key}: {value}')
            for key in needed:
                with self.subTest(locale=locale.name, key=key):
                    self.assertIn(key, overlay)
                    self.assertFalse(ROOT_TEXT.search(overlay[key]))
            for key, value in overlay.items():
                self.assertFalse(ROOT_TEXT.search(value), f'{locale.name}/{key}: {value}')
        self.assertEqual(set(strings(rootful_res / 'values/strings.xml')), set(rootful_base))
        gate = strings(huawei_res / 'values/strings.xml')
        for key in ('privacy_gate_title', 'privacy_gate_body', 'privacy_gate_accept',
                    'privacy_gate_decline', 'privacy_gate_error', 'privacy_policy_title'):
            self.assertTrue(gate[key].strip(), key)
        russian = strings(huawei_res / 'values-ru/strings.xml')
        for key in ('privacy_gate_title', 'privacy_gate_body', 'privacy_gate_accept',
                    'privacy_gate_decline'):
            self.assertTrue(russian[key].strip(), key)
        policy_text = (ROOT / 'docs/PRIVACY.md').read_text(encoding='utf-8')
        policy_en = (ROOT / 'docs/PRIVACY.en.md').read_text(encoding='utf-8')
        for text in (policy_text, policy_en):
            self.assertIn('ADB SSH Tunnel', text)
            self.assertIn('Kreout', text)
        self.assertIn(PRIVACY_URL, policy_text)
        self.assertIn('AppGallery', policy_text)
        self.assertIn('удал', policy_text.lower())

    def test_privacy_gate_runs_before_home_and_link_is_in_settings(self):
        gate = (ROOT / 'app/src/huawei/java/name/krot/adbsshtunnel/PrivacyGate.java').read_text(encoding='utf-8')
        self.assertIn(PRIVACY_URL, gate)
        self.assertIn('putBoolean(ACCEPTED, true)', gate)
        self.assertIn('activity.recreate()', gate)
        self.assertIn('privacy_gate_accept', gate)
        self.assertIn('privacy_gate_decline', gate)
        self.assertIn('static boolean accepted(Context context)', gate)
        activity = (ROOT / 'app/src/main/java/name/krot/adbsshtunnel/MainActivity.java').read_text(encoding='utf-8')
        self.assertRegex(activity, r'showPolicyGateIfNeeded\(this\)\)\s*return;\s*startUi\(\);')
        self.assertIn('showHome();', activity)
        self.assertRegex(activity, r'languageRow\(preferences\);\s*Distribution\.get\(\)\.addSettingsLink')
        self.assertIn('showIfNeeded', (ROOT / 'app/src/huawei/java/name/krot/adbsshtunnel/Distribution.java').read_text(encoding='utf-8'))
        service = (ROOT / 'app/src/main/java/com/hardbacknutter/sshd/SshdService.java').read_text(encoding='utf-8')
        self.assertIn('if (selected && !Distribution.get().policyAccepted(c)) return false;', service)

    def test_ci_publishes_verified_unsigned_huawei_artifact_without_signing_secrets(self):
        ci = (ROOT / 'tools/ci-build.sh').read_text(encoding='utf-8')
        for task in ('testHuaweiReleaseUnitTest', 'lintHuaweiRelease', 'assembleHuaweiRelease'):
            self.assertIn(task, ci)
        self.assertFalse((ROOT / '.github/workflows/huawei-release.yml').exists())
        self.assertFalse((ROOT / 'tools/build-huawei-release.sh').exists())
        main_ci = (ROOT / '.github/workflows/ci.yml').read_text(encoding='utf-8')
        self.assertIn('unsigned-release-${{ github.sha }}', main_ci)
        self.assertIn('app/build/outputs/apk/*/release/*-unsigned.apk', main_ci)
        self.assertIn('app/build/outputs/mapping/*/mapping.txt', main_ci)
        self.assertIn('tools/test-huawei-distribution.py', main_ci)
        self.assertIn('tools/test-tunnel-vpn.c', main_ci)
        self.assertIn('tools/test-release-apks.py', main_ci)
        for workflow in (ROOT / '.github/workflows').glob('*.yml'):
            self.assertNotIn('secrets.', workflow.read_text(encoding='utf-8'), workflow.name)
            self.assertNotIn('apksigner', workflow.read_text(encoding='utf-8'), workflow.name)
        for script in (ROOT / 'tools').glob('*.sh'):
            text = script.read_text(encoding='utf-8')
            self.assertNotIn('ANDROID_RELEASE_', text, script.name)
            self.assertNotIn('apksigner', text, script.name)
        profile = (ROOT / 'docs/RELEASE_PROFILE.md').read_text(encoding='utf-8')
        usage = (ROOT / 'docs/USAGE.md').read_text(encoding='utf-8')
        for text in (profile, usage):
            self.assertIn('Vaultwarden', text)
            self.assertIn('unsigned', text.lower())
        self.assertIn(CERT, profile)
        self.assertIn('repo/environment', profile)
        openspec_gate = (ROOT / 'tools/check-openspec.py').read_text(encoding='utf-8')
        self.assertIn("'tools/test-tunnel-vpn.c'", openspec_gate)

    def test_ipv6_contract_is_wired_into_listener_and_vpn(self):
        service = (ROOT / 'app/src/main/java/com/hardbacknutter/sshd/SshdService.java').read_text(encoding='utf-8')
        self.assertIn('NetworkAddresses.listenSpec(address,', service)
        self.assertNotIn('address + ":" + name.krot.adbsshtunnel.BuildConfig.SSH_PORT', service)
        vpn = (ROOT / 'app/src/main/java/name/krot/adbsshtunnel/VpnPolicy.java').read_text(encoding='utf-8')
        self.assertIn('Inet6Address', vpn)
        self.assertIn('NO_ADDRESS', vpn)
        monitor = (ROOT / 'app/src/main/java/name/krot/adbsshtunnel/NetworkMonitor.java').read_text(encoding='utf-8')
        self.assertIn('NetworkAddresses.usableLinkAddress(address)', monitor)
        native = (ROOT / 'tools/tunnel-vpn.h').read_text(encoding='utf-8')
        self.assertIn('AF_INET6', native)
        self.assertIn('struct sockaddr_in6', native)
        diagnostics = (ROOT / 'app/src/main/java/name/krot/adbsshtunnel/NetworkDiagnostics.java').read_text(encoding='utf-8')
        self.assertIn('https://api.ipify.org', diagnostics)
        self.assertIn('https://api6.ipify.org', diagnostics)
        self.assertIn('isPublicIpv6', diagnostics)

    def test_root_panel_keeps_pending_operation_guard_across_recreation(self):
        root_panel = (ROOT / 'app/src/rootful/java/name/krot/adbsshtunnel/RootAdbPanel.java').read_text(encoding='utf-8')
        self.assertNotIn('private boolean rootRequest', root_panel)
        self.assertIn('activity.rootOperationPending()', root_panel)
        self.assertIn('activity.setRootOperationPending(true)', root_panel)
        self.assertIn('activity.setRootOperationPending(false)', root_panel)
        self.assertIn('persistentAdb.setChecked(RootSettings.read(activity).enabled)', root_panel)
        self.assertIn('persistentUsb.setChecked(RootSettings.read(activity).usbEnabled)', root_panel)
        activity = (ROOT / 'app/src/main/java/name/krot/adbsshtunnel/MainActivity.java').read_text(encoding='utf-8')
        self.assertIn('boolean rootOperationPending()', activity)
        self.assertIn('void setRootOperationPending(boolean pending)', activity)
        native = (ROOT / 'tools/tunnel-vpn.h').read_text(encoding='utf-8')
        self.assertIn('if (v4->sin_addr.s_addr == htonl(INADDR_LOOPBACK)) return 0;', native)
        self.assertIn('if (tunnel_v6_loopback(&v6->sin6_addr)) return 0;', native)
        vpn = (ROOT / 'app/src/main/java/name/krot/adbsshtunnel/VpnPolicy.java').read_text(encoding='utf-8')
        self.assertIn('preferredVpnAddresses', vpn)
        self.assertIn('expected_family', native)
        addresses = (ROOT / 'app/src/main/java/name/krot/adbsshtunnel/NetworkAddresses.java').read_text(encoding='utf-8')
        self.assertIn('Raw OpenSSH destination', addresses)


if __name__ == '__main__':
    unittest.main()
