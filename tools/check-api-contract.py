#!/usr/bin/env python3
"""Validate docs/api/openapi.json as the machine-readable control API contract."""
from __future__ import annotations

import json
import sys
from pathlib import Path

REQUIRED_PATHS = {
    "/v1/vpn/status", "/v1/status", "/v1/tunnel", "/v1/networks", "/v1/networks/{kind}",
    "/v1/networks/{kind}/allow", "/v1/networks/{kind}/revoke",
    "/v1/keys", "/v1/usb", "/v1/bluetooth", "/v1/bluetooth/pairing",
    "/v1/adb-mode", "/v1/diagnostics", "/v1/connection", "/v1/language",
}
METHODS = {"get", "put", "post", "delete"}


def check(path: Path) -> list[str]:
    errors: list[str] = []
    try:
        contract = json.loads(path.read_text(encoding="utf-8"))
    except (OSError, ValueError) as error:
        return [f"{path}: cannot read OpenAPI JSON: {error}"]
    if not isinstance(contract, dict):
        return [f"{path}: root must be an object"]
    if not str(contract.get("openapi", "")).startswith("3."):
        errors.append("openapi must be 3.x")
    info = contract.get("info")
    if not isinstance(info, dict) or not info.get("title") or not info.get("version"):
        errors.append("info.title and info.version are required")
    schemes = contract.get("components", {}).get("securitySchemes", {})
    bearer = schemes.get("bearer") if isinstance(schemes, dict) else None
    if not isinstance(bearer, dict) or bearer.get("type") != "http" or bearer.get("scheme") != "bearer":
        errors.append("components.securitySchemes.bearer must be an HTTP bearer scheme")
    paths = contract.get("paths")
    if not isinstance(paths, dict) or not paths:
        errors.append("paths must be a non-empty object")
        return errors
    for required in sorted(REQUIRED_PATHS):
        if required not in paths:
            errors.append(f"missing path {required}")
    for name, item in paths.items():
        if not name.startswith("/v1/"):
            errors.append(f"{name}: path must start with /v1/")
        if not isinstance(item, dict):
            errors.append(f"{name}: path item must be an object")
            continue
        operations = [method for method in item if method in METHODS]
        if not operations:
            errors.append(f"{name}: no HTTP operations")
        for method in operations:
            operation = item[method]
            responses = operation.get("responses") if isinstance(operation, dict) else None
            if not isinstance(responses, dict) or "200" not in responses:
                errors.append(f"{name} {method}: 200 response is required")
    return errors


def main(argv: list[str]) -> int:
    if len(argv) != 2:
        print("usage: check-api-contract.py docs/api/openapi.json", file=sys.stderr)
        return 2
    errors = check(Path(argv[1]))
    if errors:
        print("\n".join(errors), file=sys.stderr)
        return 1
    print("Control API contract is valid: all required paths and the bearer scheme are present")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
