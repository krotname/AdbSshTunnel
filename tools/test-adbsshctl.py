#!/usr/bin/env python3
"""Tests for the CLI and the API-first contract; no phone or SSH required."""
from __future__ import annotations

import contextlib
import importlib.util
import io
import json
import os
import threading
import unittest
import argparse
import adb_task
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from unittest.mock import patch

ROOT = Path(__file__).resolve().parents[1]
OPENAPI = ROOT / "docs" / "api" / "openapi.json"
spec = importlib.util.spec_from_file_location("adbsshctl", ROOT / "tools" / "adbsshctl.py")
assert spec and spec.loader
cli = importlib.util.module_from_spec(spec)
spec.loader.exec_module(cli)


class TaskTest(unittest.TestCase):
    def test_local_forward_only(self):
        self.assertEqual(adb_task.target("127.0.0.1:15555"), "127.0.0.1:15555")
        for target in ("phone", "127.0.0.1:0", "127.0.0.1:65536", "10.1.1.2:5555"):
            with self.assertRaises(argparse.ArgumentTypeError):
                adb_task.target(target)

    def test_receipt_is_required_even_with_exit_zero(self):
        for suffix, result in ((b"\nproof:19\n", 19), (b"\nproof:0\n", 0),
                               (b"\r\nproof:255\r\n", 255), (b"\r\nproof:0\r\n", 0),
                               (b"\r\nproof:0\r", None), (b"\r\nproof:0\r\nmore", None),
                               (b"\nwrong:0\n", None), (b"\nproof:", None)):
            data = b"\0" * 30000 + b"issue\r"
            output = io.BytesIO()
            self.assertEqual(adb_task.receipt(io.BytesIO(data + suffix), output, b"proof"), result)
            self.assertEqual(output.getvalue(), data if result is not None else data + suffix)

    def test_no_replay_or_check_on_different_phone(self):
        for after in (b"first", b"second", None):
            with patch.object(adb_task, "probe", side_effect=[b"first", after]), \
                    patch.object(adb_task.subprocess, "Popen") as start, \
                    patch.object(adb_task.subprocess, "run") as check, \
                    patch.object(adb_task.sys, "stderr", io.TextIOWrapper(io.BytesIO())):
                job = start.return_value.__enter__.return_value
                job.stderr = io.BytesIO(b"lost")
                self.assertEqual(adb_task.run("adb", "127.0.0.1:1", "do-once", "verify"), 125)
                start.assert_called_once()
                self.assertEqual(check.call_count, int(after == b"first"))

    def test_short_command_does_not_start_activity_stream(self):
        done = threading.Event()
        done.set()
        with patch.object(adb_task.subprocess, "Popen") as start:
            adb_task.keep_active(["adb"], done)
            start.assert_not_called()


class FakeApi(BaseHTTPRequestHandler):
    responses: dict[tuple[str, str], tuple[int, dict]] = {}
    seen: list[tuple[str, str, str | None, bytes]] = []

    def _handle(self) -> None:
        length = int(self.headers.get("Content-Length") or 0)
        body = self.rfile.read(length) if length else b""
        FakeApi.seen.append((self.command, self.path, self.headers.get("Authorization"), body))
        status, envelope = FakeApi.responses.get(
            (self.command, self.path), (404, {"ok": False, "error": "not_found", "message": "no route"}))
        data = json.dumps(envelope).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    do_GET = _handle
    do_PUT = _handle
    do_POST = _handle

    def log_message(self, *args: object) -> None:
        pass


class ApiServer:
    def __enter__(self) -> int:
        self.server = ThreadingHTTPServer(("127.0.0.1", 0), FakeApi)
        self.thread = threading.Thread(target=self.server.serve_forever, daemon=True)
        self.thread.start()
        return self.server.server_address[1]

    def __exit__(self, *_: object) -> None:
        self.server.shutdown()
        self.server.server_close()
        self.thread.join(timeout=5)


class ContractTest(unittest.TestCase):
    def test_cli_routes_match_openapi_both_directions(self) -> None:
        contract = json.loads(OPENAPI.read_text(encoding="utf-8"))
        documented = set()
        for path, item in contract["paths"].items():
            for method in ("get", "put", "post", "delete"):
                if method in item:
                    documented.add((method.upper(), path))
        routes = {(method, path) for method, path in cli.ROUTES.values()}
        self.assertEqual(documented - routes, set(), "OpenAPI paths without a CLI command")
        self.assertEqual(routes - documented, set(), "CLI commands without an OpenAPI path")

    def test_required_transports_are_documented(self) -> None:
        contract = json.loads(OPENAPI.read_text(encoding="utf-8"))
        self.assertIn("bluetooth", json.dumps(contract["components"]["schemas"]["Network"]))
        self.assertIn("/v1/networks/{kind}/allow", contract["paths"])

    def test_contract_checker_accepts_the_contract(self) -> None:
        spec = importlib.util.spec_from_file_location("checker", ROOT / "tools" / "check-api-contract.py")
        assert spec and spec.loader
        checker = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(checker)
        self.assertEqual(checker.check(OPENAPI), [])


class RequestTest(unittest.TestCase):
    def setUp(self) -> None:
        FakeApi.responses = {}
        FakeApi.seen = []

    def test_successful_request_keeps_bearer_header(self) -> None:
        FakeApi.responses[("GET", "/v1/status")] = (200, {"ok": True, "api_version": "1", "data": {"state": "SSH"}})
        with ApiServer() as port:
            envelope = cli.request(port, "GET", "/v1/status", "token-1")
        self.assertEqual("SSH", envelope["data"]["state"])
        self.assertEqual("Bearer token-1", FakeApi.seen[0][2])

    def test_api_error_envelope_becomes_api_error(self) -> None:
        FakeApi.responses[("PUT", "/v1/usb")] = (409, {"ok": False, "error": "conflict", "message": "No backend"})
        with ApiServer() as port:
            with self.assertRaises(cli.ApiError) as caught:
                cli.request(port, "PUT", "/v1/usb", "token", {"enabled": True})
        self.assertEqual(409, caught.exception.status)
        self.assertIn("conflict", str(caught.exception))

    def test_missing_token_is_rejected_locally(self) -> None:
        with self.assertRaises(cli.CliError):
            cli.request(1, "GET", "/v1/status", "")

    def test_payload_is_json(self) -> None:
        FakeApi.responses[("PUT", "/v1/networks/bluetooth")] = (200, {"ok": True, "data": {}})
        with ApiServer() as port:
            cli.request(port, "PUT", "/v1/networks/bluetooth", "t",
                        {"mode": "allowlist", "allow": ["bnep0"], "deny": []})
        self.assertEqual({"mode": "allowlist", "allow": ["bnep0"], "deny": []},
                         json.loads(FakeApi.seen[0][3].decode("utf-8")))

    def test_route_placeholder_requires_a_known_kind(self) -> None:
        with self.assertRaises(cli.CliError):
            cli.route("networks.kind")
        self.assertEqual(("GET", "/v1/networks/bluetooth"), cli.route("networks.kind", "bluetooth"))


class CommandMappingTest(unittest.TestCase):
    def build(self, *argv: str):
        args = cli.build_parser().parse_args(list(argv))
        return cli.build_request(args)

    def test_t06_vpn_status_is_read_only(self) -> None:
        self.assertEqual(("vpn-status", "GET", "/v1/vpn/status", None), self.build("vpn-status"))
        self.assertEqual(("recovery-status", "GET", "/v1/recovery/status", None), self.build("recovery-status"))

    def test_commands_map_to_contract_paths(self) -> None:
        self.assertEqual(("status", "GET", "/v1/status", None), self.build("status"))
        self.assertEqual(("tunnel.set", "PUT", "/v1/tunnel", {"enabled": False}),
                         self.build("tunnel", "off"))
        self.assertEqual(("networks.kind", "GET", "/v1/networks/bluetooth", None),
                         self.build("networks", "show", "--kind", "bluetooth"))
        self.assertEqual(("networks.set", "PUT", "/v1/networks/mobile",
                          {"mode": "denylist", "allow": [], "deny": ["25099"]}),
                         self.build("networks", "set", "--kind", "mobile", "--mode", "denylist",
                                    "--deny", "25099"))
        self.assertEqual(("networks.allow", "POST", "/v1/networks/wifi/allow",
                          {"identity": "Anya"}),
                         self.build("networks", "allow", "--kind", "wifi", "--identity", "Anya"))
        self.assertEqual(("usb.set", "PUT", "/v1/usb", {"enabled": True}),
                         self.build("usb", "on"))
        self.assertEqual(("bluetooth.pair", "POST", "/v1/bluetooth/pairing", None),
                         self.build("bluetooth", "pair"))
        self.assertEqual(("adb.set", "PUT", "/v1/adb-mode", {"root": True}),
                         self.build("adb-mode", "root"))
        self.assertEqual(("language.set", "PUT", "/v1/language", {"tag": "ru"}),
                         self.build("language", "set", "ru"))
        self.assertEqual(("connection", "GET", "/v1/connection", None), self.build("connection"))

    def test_language_set_requires_a_tag(self) -> None:
        with self.assertRaises(cli.CliError):
            self.build("language", "set")


class MainTest(unittest.TestCase):
    def setUp(self) -> None:
        FakeApi.responses = {}
        FakeApi.seen = []
        os.environ.pop("ADBSSH_API_TOKEN", None)

    def test_main_prints_data_and_returns_zero(self) -> None:
        FakeApi.responses[("GET", "/v1/status")] = (
            200, {"ok": True, "api_version": "1", "data": {"state": "ready"}})
        with ApiServer() as port, contextlib.redirect_stdout(io.StringIO()) as output:
            code = cli.main(["--local-port", str(port), "--token", "tok", "status"])
        self.assertEqual(0, code)
        self.assertIn("ready", output.getvalue())

    def test_main_json_prints_envelope(self) -> None:
        FakeApi.responses[("GET", "/v1/tunnel")] = (
            200, {"ok": True, "api_version": "1", "data": {"enabled": True}})
        with ApiServer() as port, contextlib.redirect_stdout(io.StringIO()) as output:
            code = cli.main(["--local-port", str(port), "--token", "tok", "--json", "tunnel", "show"])
        self.assertEqual(0, code)
        self.assertTrue(json.loads(output.getvalue())["ok"])

    def test_main_api_error_returns_two(self) -> None:
        FakeApi.responses[("PUT", "/v1/bluetooth")] = (
            409, {"ok": False, "error": "conflict", "message": "Needs the app"})
        with ApiServer() as port, contextlib.redirect_stdout(io.StringIO()), \
                contextlib.redirect_stderr(io.StringIO()) as errors:
            code = cli.main(["--local-port", str(port), "--token", "tok", "bluetooth", "on"])
        self.assertEqual(2, code)
        self.assertIn("Needs the app", errors.getvalue())

    def test_main_without_token_returns_one(self) -> None:
        with ApiServer() as port, contextlib.redirect_stderr(io.StringIO()) as errors:
            code = cli.main(["--local-port", str(port), "status"])
        self.assertEqual(1, code)
        self.assertIn("token", errors.getvalue())

    def test_host_is_required_without_local_port(self) -> None:
        with contextlib.redirect_stderr(io.StringIO()) as errors:
            code = cli.main(["--token", "tok", "status"])
        self.assertEqual(1, code)
        self.assertIn("--host", errors.getvalue())


class RetryTest(unittest.TestCase):
    def test_transport_failure_retries_and_closes_each_forward(self) -> None:
        events = []
        attempts = []

        class Forward:
            def __init__(self, *args: object) -> None:
                events.append("forward")

            def __enter__(self) -> int:
                events.append("enter")
                return 15000

            def __exit__(self, *exc: object) -> None:
                events.append("exit")

        def request(_port, method, path, _token, _payload, _timeout):
            attempts.append((method, path))
            if len(attempts) == 1:
                raise cli.TransportError("tunnel is restarting")
            return {"ok": True, "api_version": "1", "data": {"state": "ready"}}

        with patch.object(cli, "SshForward", Forward), \
                patch.object(cli, "request", request), \
                patch.object(cli.time, "sleep") as sleep, \
                contextlib.redirect_stdout(io.StringIO()) as output:
            code = cli.main(["--host", "phone", "--token", "tok",
                             "--retry-delay", "0", "status"])

        self.assertEqual(0, code)
        self.assertEqual([("GET", "/v1/status")] * 2, attempts)
        self.assertEqual(["forward", "enter", "exit", "forward", "enter", "exit"], events)
        sleep.assert_called_once_with(0.0)
        self.assertIn("ready", output.getvalue())


if __name__ == "__main__":
    unittest.main(verbosity=2)
