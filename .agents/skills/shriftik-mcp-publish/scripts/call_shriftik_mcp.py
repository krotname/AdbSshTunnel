#!/usr/bin/env python3
"""Minimal JSON-RPC client for the Shriftik production MCP endpoint."""

from __future__ import annotations

import argparse
import base64
import json
import os
import sys
import urllib.error
import urllib.request
from pathlib import Path


DEFAULT_URL = "https://shriftik.ru/mcp"


class McpClient:
    def __init__(self, url: str, username: str, password: str) -> None:
        self.url = url
        self.auth = base64.b64encode(f"{username}:{password}".encode()).decode()
        self.session_id: str | None = None
        self.next_id = 1

    def initialize(self) -> None:
        self.rpc(
            "initialize",
            {
                "protocolVersion": "2025-06-18",
                "capabilities": {},
                "clientInfo": {"name": "shriftik-mcp-client", "version": "1.0"},
            },
        )

    def rpc(self, method: str, params: dict | None = None) -> dict | None:
        payload = {"jsonrpc": "2.0", "id": self.next_id, "method": method}
        self.next_id += 1
        if params is not None:
            payload["params"] = params
        headers = {
            "Authorization": f"Basic {self.auth}",
            "Content-Type": "application/json",
            "Accept": "application/json, text/event-stream",
        }
        if self.session_id:
            headers["Mcp-Session-Id"] = self.session_id
        request = urllib.request.Request(
            self.url,
            data=json.dumps(payload).encode(),
            headers=headers,
            method="POST",
        )
        try:
            with urllib.request.urlopen(request, timeout=120) as response:
                if response.headers.get("mcp-session-id"):
                    self.session_id = response.headers["mcp-session-id"]
                parsed = parse_body(response.read().decode())
        except urllib.error.HTTPError as exc:
            body = exc.read().decode(errors="replace")
            raise RuntimeError(f"HTTP {exc.code}: {body[:2000]}") from exc
        if parsed and parsed.get("error"):
            raise RuntimeError(json.dumps(parsed["error"], ensure_ascii=False))
        return parsed

    def tool(self, name: str, arguments: dict) -> object:
        response = self.rpc("tools/call", {"name": name, "arguments": arguments})
        result = response.get("result") if response else None
        if result is None:
            raise RuntimeError(f"No result for {name}: {response!r}")
        content = result.get("content") or []
        text = ""
        if content and isinstance(content[0], dict):
            text = content[0].get("text") or ""
        if result.get("isError"):
            raise RuntimeError(f"{name} failed: {text or result}")
        if text:
            try:
                return json.loads(text)
            except json.JSONDecodeError:
                return text
        return result


def parse_body(text: str) -> dict | None:
    text = text.strip()
    if not text:
        return None
    if any(line.startswith("data:") for line in text.splitlines()):
        payloads = [
            line[5:].strip()
            for line in text.splitlines()
            if line.startswith("data:")
        ]
        for payload in reversed(payloads):
            if payload and payload != "[DONE]":
                return json.loads(payload)
        return None
    return json.loads(text)


def env_value(name: str) -> str | None:
    value = os.environ.get(name)
    if value:
        return value
    if os.name == "nt":
        try:
            import winreg

            with winreg.OpenKey(winreg.HKEY_CURRENT_USER, "Environment") as key:
                value, _ = winreg.QueryValueEx(key, name)
                return value or None
        except OSError:
            return None
    return None


def client_from_env(args: argparse.Namespace) -> McpClient:
    username = env_value("SHRIFTIK_MCP_USERNAME")
    password = env_value("SHRIFTIK_MCP_PASSWORD")
    if not username or not password:
        raise SystemExit("Set SHRIFTIK_MCP_USERNAME and SHRIFTIK_MCP_PASSWORD")
    return McpClient(args.url, username, password)


def read_metadata(value: str) -> dict:
    path = Path(value)
    if path.exists():
        return json.loads(path.read_text(encoding="utf-8"))
    return json.loads(value)


def command_tools(args: argparse.Namespace) -> object:
    client = client_from_env(args)
    client.initialize()
    return client.rpc("tools/list")


def command_call(args: argparse.Namespace) -> object:
    client = client_from_env(args)
    client.initialize()
    return client.tool(args.tool_name, json.loads(args.arguments_json))


def command_publish(args: argparse.Namespace) -> object:
    if not args.confirm:
        raise SystemExit("Pass --confirm to publish")
    font = Path(args.font)
    metadata = read_metadata(args.metadata_json)
    license_file = Path(args.license_file) if args.license_file else None
    tool_args = {
        "fileName": font.name,
        "contentBase64": base64.b64encode(font.read_bytes()).decode(),
        "metadataJson": json.dumps(metadata, ensure_ascii=False),
        "sourceUrl": args.source_url or metadata.get("sourceUrl"),
        "confirmPublish": True,
        "allowUpdate": args.allow_update,
    }
    if license_file:
        tool_args["licenseFileName"] = license_file.name
        tool_args["licenseContentBase64"] = base64.b64encode(license_file.read_bytes()).decode()
    client = client_from_env(args)
    client.initialize()
    return client.tool("font_upload_and_publish_candidate", tool_args)


def main(argv: list[str]) -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--url", default=os.environ.get("SHRIFTIK_MCP_URL", DEFAULT_URL))
    subparsers = parser.add_subparsers(dest="command", required=True)

    tools = subparsers.add_parser("tools")
    tools.set_defaults(func=command_tools)

    call = subparsers.add_parser("call")
    call.add_argument("tool_name")
    call.add_argument("arguments_json")
    call.set_defaults(func=command_call)

    publish = subparsers.add_parser("publish")
    publish.add_argument("--font", required=True)
    publish.add_argument("--metadata-json", required=True)
    publish.add_argument("--license-file")
    publish.add_argument("--source-url")
    publish.add_argument("--allow-update", action="store_true")
    publish.add_argument("--confirm", action="store_true")
    publish.set_defaults(func=command_publish)

    args = parser.parse_args(argv)
    result = args.func(args)
    print(json.dumps(result, ensure_ascii=False, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
