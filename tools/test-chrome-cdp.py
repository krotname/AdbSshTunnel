"""Focused CDP client regressions; no Android device required."""
import importlib.util
from pathlib import Path
import unittest
from unittest.mock import patch, MagicMock

spec = importlib.util.spec_from_file_location("chrome_cdp", Path(__file__).with_name("chrome-cdp.py"))
cdp = importlib.util.module_from_spec(spec)
spec.loader.exec_module(cdp)


class ForwardTests(unittest.TestCase):
    def setUp(self):
        self.adb_patch = patch.object(cdp, "adb", return_value="device")
        self.adb = self.adb_patch.start()
        self.addCleanup(self.adb_patch.stop)
        self.map_patch = patch.object(cdp, "mappings", side_effect=[[], [("phone", "tcp:9222", cdp.SOCKET)]])
        self.maps = self.map_patch.start()
        self.addCleanup(self.map_patch.stop)
        self.socket_patch = patch.object(cdp.socket, "socket")
        self.socket = self.socket_patch.start()
        self.addCleanup(self.socket_patch.stop)
        self.loopback_patch = patch.object(cdp, "verify_loopback")
        self.loopback_patch.start()
        self.addCleanup(self.loopback_patch.stop)
        self.discovery_patch = patch.object(cdp, "ready", return_value={"browser": "Chrome/test"})
        self.discovery = self.discovery_patch.start()
        self.addCleanup(self.discovery_patch.stop)

    def test_success_uses_selected_target_and_removes_only_own_mapping(self):
        with cdp.forward("adb", "phone", 9222) as status:
            self.assertEqual("Chrome/test", status["browser"])
        self.adb.assert_any_call("adb", "-s", "phone", "forward", "--no-rebind", "tcp:9222", cdp.SOCKET)
        self.adb.assert_any_call("adb", "-s", "phone", "forward", "--remove", "tcp:9222")
        self.socket.return_value.__enter__.return_value.bind.assert_called_once_with(("127.0.0.1", 9222))

    def test_existing_forward_is_never_replaced_or_removed(self):
        self.maps.side_effect = None
        self.maps.return_value = [("other", "tcp:9222", "tcp:80")]
        with self.assertRaisesRegex(RuntimeError, "already has"):
            with cdp.forward("adb", "phone", 9222):
                self.fail("must not enter")
        self.assertEqual(1, self.adb.call_count)

    def test_unavailable_chrome_cleans_up(self):
        self.discovery.side_effect = OSError("Chrome socket is closed")
        with self.assertRaises(OSError):
            with cdp.forward("adb", "phone", 9222):
                self.fail("must not enter")
        self.adb.assert_any_call("adb", "-s", "phone", "forward", "--remove", "tcp:9222")

    def test_changed_mapping_is_preserved(self):
        self.maps.side_effect = [[], [("other", "tcp:9222", cdp.SOCKET)]]
        with cdp.forward("adb", "phone", 9222):
            pass
        self.assertFalse(any("--remove" in call.args for call in self.adb.call_args_list))

    def test_offline_target_is_rejected_before_mutation(self):
        self.adb.return_value = "offline"
        with self.assertRaisesRegex(RuntimeError, "not authorized"):
            with cdp.forward("adb", "phone", 9222):
                self.fail("must not enter")
        self.maps.assert_not_called()

    def test_busy_non_adb_port_fails_before_forward(self):
        self.socket.return_value.__enter__.return_value.bind.side_effect = OSError("busy")
        with self.assertRaises(OSError):
            with cdp.forward("adb", "phone", 9222):
                self.fail("must not enter")
        self.assertEqual(1, self.adb.call_count)

    def test_no_rebind_failure_does_not_remove_foreign_mapping(self):
        self.adb.side_effect = ["device", RuntimeError("cannot rebind")]
        with self.assertRaisesRegex(RuntimeError, "rebind"):
            with cdp.forward("adb", "phone", 9222):
                self.fail("must not enter")
        self.assertEqual(1, self.maps.call_count)

    def test_invalid_inputs_do_not_invoke_adb(self):
        for serial, port in [("", 9222), ("phone", 80), ("phone", 65536)]:
            with self.subTest(serial=serial, port=port), self.assertRaises(ValueError):
                with cdp.forward("adb", serial, port):
                    self.fail("must not enter")
        self.adb.assert_not_called()


class LoopbackTests(unittest.TestCase):
    def test_windows_and_linux_listener_formats(self):
        cases = [
            ("windows", "TCP 127.0.0.1:9222 0.0.0.0:0 LISTENING 123", ["127.0.0.1"]),
            ("ss", "LISTEN 0 128 127.0.0.1:9222 0.0.0.0:*", ["127.0.0.1"]),
            ("netstat", "tcp 0 0 0.0.0.0:9222 0.0.0.0:* LISTEN", ["0.0.0.0"]),
            ("windows", "TCP [::]:9222 [::]:0 LISTENING 123", ["[::]"]),
            ("windows", "TCP 127.0.0.1:9222 127.0.0.1:90 ESTABLISHED 123", []),
        ]
        for style, output, expected in cases:
            with self.subTest(style=style, output=output):
                self.assertEqual(expected, cdp.listener_hosts(output, 9222, style))

    def test_wildcard_binding_is_rejected(self):
        result = MagicMock(returncode=0, stdout="TCP 0.0.0.0:9222 0.0.0.0:0 LISTENING 123")
        with patch.object(cdp.os, "name", "nt"), patch.object(cdp.subprocess, "run", return_value=result):
            with self.assertRaisesRegex(RuntimeError, "beyond loopback"):
                cdp.verify_loopback(9222)

    def test_missing_listener_cannot_be_claimed_secure(self):
        with patch.object(cdp.subprocess, "run", return_value=MagicMock(returncode=0, stdout="")):
            with self.assertRaisesRegex(RuntimeError, "Cannot verify"):
                cdp.verify_loopback(9222)


class DiscoveryTests(unittest.TestCase):
    def test_chrome_startup_race_is_retried(self):
        with patch.object(cdp, "discovery", side_effect=[OSError("starting"), {"browser": "Chrome/1"}]), patch.object(cdp.time, "sleep"):
            self.assertEqual({"browser": "Chrome/1"}, cdp.ready(9222))

    def test_unavailable_chrome_has_a_bounded_actionable_error(self):
        with patch.object(cdp, "discovery", side_effect=OSError("closed")), patch.object(cdp.time, "monotonic", side_effect=[0, 6]):
            with self.assertRaisesRegex(RuntimeError, "Open stable Chrome"):
                cdp.ready(9222)

    def read(self, responses):
        opener = MagicMock()
        opener.open.return_value.__enter__.return_value.read.side_effect = responses
        with patch.object(cdp.urllib.request, "build_opener", return_value=opener):
            return cdp.discovery(9222)

    def test_only_discovery_summary_is_returned(self):
        status = self.read([b'{"Browser":"Chrome/1","Protocol-Version":"1.3"}', b'[{"url":"private"}]'])
        self.assertEqual(1, status["targetCount"])
        self.assertNotIn("private", str(status))

    def test_non_cdp_and_malformed_targets_are_rejected(self):
        for version, targets in [(b'{}', b'[]'), (b'{"Browser":"Chrome/1"}', b'{}')]:
            with self.assertRaises(ValueError):
                self.read([version, targets])

    def test_response_size_is_bounded(self):
        with self.assertRaisesRegex(ValueError, "too large"):
            self.read([b' ' * 1048577])


if __name__ == "__main__":
    unittest.main()
