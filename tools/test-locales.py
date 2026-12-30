"""Check complete translations and prevent damaged command/format placeholders."""
from collections import Counter
import ast
import json
from pathlib import Path
import re
import sys
import unittest
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / 'linux'))
from adb_ssh_tunnel.i18n import catalog, translate


def placeholders(text):
    return Counter(re.findall(r'%\d+\$[sdf]|%[sdf]|\{[^{}]+\}', text))


class LocaleTest(unittest.TestCase):
    def test_android_complete_and_format_safe(self):
        res = ROOT / 'app/src/main/res'
        rootful_res = ROOT / 'app/src/rootful/res'
        base = {n.attrib['name']: n.text or '' for n in ET.parse(res / 'values/strings.xml').getroot()}
        rootful_base = {n.attrib['name']: n.text or '' for n in ET.parse(rootful_res / 'values/strings.xml').getroot()}
        for folder in ('values-ru', 'values-de', 'values-es', 'values-b+zh+Hans'):
            entries = list(ET.parse(res / folder / 'strings.xml').getroot())
            strings = {n.attrib['name']: n.text or '' for n in entries}
            self.assertEqual(len(entries), len(strings), folder)
            self.assertEqual(set(base), set(strings), folder)
            for key, text in strings.items():
                with self.subTest(locale=folder, key=key):
                    self.assertTrue(text.strip())
                    self.assertEqual(placeholders(base[key]), placeholders(text))
                    self.assertNotRegex(text, r'@@\d+@@|__98765\d+__|__CODE_')
                    for token in ('ADB', 'SSH', 'Chrome', 'PAN', 'USB', 'CDP'):
                        if token in base[key]:
                            self.assertIn(token, text)
            for token in ('9222', 'adb -a'):
                self.assertIn(token, strings['cdp_security'])
            for token in ('PHONE_ADDRESS', 'USER', 'YOUR_KEY', 'known_hosts'):
                self.assertIn(token, strings['cdp_wifi_help'])
            for key in ('wireless_manual_help',):
                self.assertIn('adb pair PHONE:PAIR_PORT', strings[key])
            rootful_entries = list(ET.parse(rootful_res / folder / 'strings.xml').getroot())
            rootful_strings = {n.attrib['name']: n.text or '' for n in rootful_entries}
            self.assertEqual(len(rootful_entries), len(rootful_strings), folder)
            self.assertEqual(set(rootful_base), set(rootful_strings), folder)
            for key, text in rootful_strings.items():
                with self.subTest(locale=folder, rootful_key=key):
                    self.assertTrue(text.strip())
                    self.assertEqual(placeholders(rootful_base[key]), placeholders(text))
                    for token in ('ADB', 'SSH', 'Chrome', 'PAN', 'USB', 'CDP'):
                        if token in rootful_base[key]:
                            self.assertIn(token, text)
            for key in ('wireless_help', 'wireless_hold_setup'):
                self.assertIn('adb pair PHONE:PAIR_PORT' if key == 'wireless_help'
                              else 'adb shell pm grant name.krot.adbsshtunnel android.permission.WRITE_SECURE_SETTINGS',
                              rootful_strings[key])
            commands = {
                'cdp_usb_help': ('adb devices -l',),
                'share_client_help': ('adb connect',),
                'android10_legacy_setup': ('adb -d tcpip 5555', 'adb usb'),
            }
            for key, tokens in commands.items():
                for token in tokens:
                    self.assertIn(token, strings[key])

    def test_linux_complete_problem_texts_and_spacing(self):
        sources = set()
        for file in (ROOT / 'linux/adb_ssh_tunnel').glob('*.py'):
            for node in ast.walk(ast.parse(file.read_text('utf-8'))):
                seq = node.args if isinstance(node, ast.Call) and isinstance(node.func, ast.Attribute) and node.func.attr == 't' else node.elts if isinstance(node, (ast.Tuple, ast.List)) else []
                if len(seq) == 2 and all(isinstance(x, ast.Constant) and isinstance(x.value, str) for x in seq) and re.search('[А-Яа-я]', seq[1].value):
                    sources.add(seq[0].value)
        for lang in ('de', 'es', 'zh-Hans'):
            translated = catalog(lang)
            self.assertEqual(sources - translated.keys(), set(), lang)
            for en in sources:
                with self.subTest(locale=lang, text=en):
                    self.assertEqual(placeholders(en), placeholders(translated[en]))
                    for token in ('ADB', 'SSH', 'Chrome', 'PAN', 'USB', 'CDP'):
                        if token in en:
                            self.assertIn(token, translated[en])
            self.assertTrue(translate('Keys: ', 'Ключей: ', lang).endswith(' '))
            self.assertEqual(translate('More', 'Дополнительно', 'system', lang.replace('-', '_')), translated['More'])

    def test_linux_state_and_policy_meanings(self):
        # Guard the opposite states and permissions against positional catalog shifts.
        expected = {
            'de': ('Der Tunnel ist ausgeschaltet', 'Der Tunnel ist eingeschaltet', 'erlaubt', 'blockiert'),
            'es': ('El túnel está apagado.', 'El túnel está encendido.', 'permitido', 'bloqueado'),
            'zh-Hans': ('隧道已关闭', '隧道已开启', '允许', '被阻止'),
        }
        for lang, values in expected.items():
            translated = catalog(lang)
            self.assertEqual(tuple(translated[key] for key in ('Tunnel is off', 'Tunnel is on', 'allowed', 'blocked')), values)


if __name__ == '__main__':
    unittest.main()
