"""Аудит вызовов, без экспорта переписки и содержимого секретов."""
from pathlib import Path
from datetime import datetime, timezone
from concurrent.futures import ThreadPoolExecutor
from collections import Counter, defaultdict
import json
import os
import re
import sqlite3
import sys

OUT = Path(__file__).parent
SINCE = datetime.fromisoformat("2026-09-29T00:00:00+03:00")
UNTIL = datetime.now(timezone.utc)
CURRENT = os.environ.get("CODEX_SESSION_ID") or os.environ.get("CODEX_THREAD_ID") or ""
SKILL = re.compile(r"chrome-cdp-debug[\\/]+SKILL\.md", re.I)
HELPER = re.compile(r"(?:target-cdp\.mjs|page-input-cdp\.mjs|ensure-agent-chrome-window\.ps1|agent-tab\.ps1)", re.I)
READ = re.compile(r"Get-Content|read_text|read_file|read-slices\.py|\bcat\b|\bsed\b|\btype\b", re.I)
ERRORS = {
    "timeout": r"(?:Runtime\.enable|Page\.captureScreenshot|Runtime\.evaluate|WebSocket|CDP|window\.open).{0,80}(?:timeout|timed out)|(?:timeout|timed out).{0,80}(?:CDP|WebSocket)",
    "shell": r"ParserError|Unexpected token|is not recognized as|positional parameter cannot be found|SyntaxError|requires --window-id|invalid option|unknown option",
    "target": r"(?:target|anchor|window).{0,60}(?:not found|mismatch|multiple|conflict|ambiguous)|multiple matches|zero matches",
    "resource": r"(?:lease|Assert|Fence|epoch).{0,70}(?:expired|denied|missing|invalid|failed)|queued",
    "output": r"truncated output|Output truncated|Прямое чтение текста превышает|response exceeded",
    "network": r"ECONNREFUSED|ENOTFOUND|ECONNRESET|connect ETIMEDOUT|WinRM cannot|network path was not found",
    "secret-input": r"text-stdin.{0,70}(?:required|requires|empty|error)",
}
ERRORS = {k: re.compile(v, re.I) for k, v in ERRORS.items()}

def in_window(value):
    if value is None:
        return False
    try:
        dt = datetime.fromtimestamp(value / 1000 if value > 1e11 else value, timezone.utc) if isinstance(value, (int, float)) else datetime.fromisoformat(value.replace("Z", "+00:00"))
        return SINCE <= dt <= UNTIL
    except (ValueError, TypeError, OverflowError):
        return False

def new_record(agent, sid, path, cwd="", source="", child=False):
    return {"agent": agent, "id": sid, "path": str(path), "cwd": cwd, "source": source, "child": child,
            "active": False, "first": None, "last": None, "tool_calls": 0, "read_attempts": [],
            "read_confirmed": [], "helper_calls": 0, "errors": [], "parse_errors": 0}

def observe(record, name, arguments, timestamp, line_no, callid, pending):
    record["tool_calls"] += 1
    argtext = arguments if isinstance(arguments, str) else json.dumps(arguments, ensure_ascii=False)
    is_read = bool(SKILL.search(argtext)) and (bool(READ.search(argtext)) or name.lower() in ["read", "read_file", "filesystem.read_file"])
    # Изменение SKILL.md и поиск имени по всему каталогу не считаются чтением.
    if name.lower().endswith("apply_patch") or "*** Begin Patch" in argtext:
        is_read = False
    helper = bool(HELPER.search(argtext)) and not is_read and ("node" in argtext.lower() or ".ps1" in argtext.lower())
    if is_read:
        record["read_attempts"].append({"line": line_no, "time": timestamp, "call_id": callid})
    if helper:
        record["helper_calls"] += 1
    if is_read or helper:
        pending[callid] = {"read": is_read, "helper": helper, "line": line_no}

def output(record, result, timestamp, line_no, callid, pending, is_error=False):
    if callid not in pending:
        return
    call = pending[callid]
    body = result if isinstance(result, str) else json.dumps(result, ensure_ascii=False)
    if call["read"]:
        signature = re.search(r"name:\s*chrome-cdp-debug|# (?:Сайты, ранбуки и Chrome CDP|Chrome CDP|Chrome|Сайты)|Fixed ownership|Required workflow|Real input for React", body)
        failed = re.search(r"Command blocked|FileNotFoundError|cannot find path|не удается найти путь", body, re.I)
        if signature and not failed and not is_error:
            record["read_confirmed"].append({"line": line_no, "call_line": call["line"], "time": timestamp})
    categories = [name for name, pattern in ERRORS.items() if pattern.search(body)]
    # Сохраняются только категории и местоположение, а не текст результата.
    if categories:
        record["errors"].append({"line": line_no, "call_line": call["line"], "time": timestamp, "categories": categories})

def scan_file(item):
    agent, path = item
    record = new_record(agent, path.stem, path)
    pending = {}
    try:
        with path.open(encoding="utf-8") as stream:
            for line_no, line in enumerate(stream, 1):
                # Метаинструкции и стартовый список навыков никогда не считаются использованием.
                try:
                    row = json.loads(line)
                except (ValueError, UnicodeError):
                    record["parse_errors"] += 1
                    continue
                if not isinstance(row, dict):
                    record["parse_errors"] += 1
                    continue
                payload = row.get("payload") or {}
                if row.get("type") == "session_meta":
                    if not isinstance(payload, dict):
                        record["parse_errors"] += 1
                        continue
                    record.update(id=payload.get("id") or payload.get("session_id") or record["id"], cwd=payload.get("cwd", ""), source=payload.get("source", ""), child=isinstance(payload.get("source"), dict))
                    continue
                timestamp = row.get("timestamp")
                if not in_window(timestamp):
                    continue
                record["active"] = True
                record["first"] = min(record["first"] or timestamp, timestamp)
                record["last"] = max(record["last"] or timestamp, timestamp)
                if agent == "codex":
                    if row.get("type") != "response_item" or not isinstance(payload, dict):
                        continue
                    typ = payload.get("type")
                    if typ in ["function_call", "custom_tool_call"]:
                        observe(record, payload.get("name", ""), payload.get("arguments", payload.get("input", "")), timestamp, line_no, payload.get("call_id", payload.get("id")), pending)
                    elif typ in ["function_call_output", "custom_tool_call_output"]:
                        output(record, payload.get("output", ""), timestamp, line_no, payload.get("call_id"), pending)
                else:
                    record["id"] = row.get("sessionId") or record["id"]
                    record["cwd"] = row.get("cwd") or record["cwd"]
                    record["child"] = record["child"] or row.get("isSidechain", False) or "subagents" in str(path)
                    message = row.get("message") or {}
                    content = message.get("content", []) if isinstance(message, dict) else []
                    if not isinstance(content, list):
                        continue
                    for part in content:
                        if not isinstance(part, dict):
                            continue
                        if part.get("type") == "tool_use":
                            observe(record, part.get("name", ""), part.get("input", {}), timestamp, line_no, part.get("id"), pending)
                        elif part.get("type") == "tool_result":
                            output(record, part.get("content", ""), timestamp, line_no, part.get("tool_use_id"), pending,
                                   is_error=bool(part.get("is_error")))
    except (OSError, UnicodeError) as exc:
        record["read_error"] = type(exc).__name__
    return record

def main():
    home = Path.home()
    jobs = []
    for agent, root in [("codex", home / ".codex/sessions"), ("codex", home / ".codex/archived_sessions"), ("claude_code", home / ".claude/projects")]:
        if root.exists():
            for path in root.rglob("*.jsonl"):
                if path.stat().st_mtime >= SINCE.timestamp():
                    jobs.append((agent, path))
    records = []
    with ThreadPoolExecutor(max_workers=2) as pool:
        for i, record in enumerate(pool.map(scan_file, jobs), 1):
            if record["active"] and record["id"] != CURRENT:
                records.append(record)
            if i % 150 == 0:
                print(json.dumps({"progress": i, "files": len(jobs)}, ensure_ascii=False), flush=True)
    db = home / ".local/share/opencode/opencode.db"
    if db.exists():
        connection = sqlite3.connect(db.as_uri() + "?mode=ro", uri=True, timeout=10)
        cutoff = int(SINCE.timestamp() * 1000)
        for sid, directory, parent in connection.execute("select distinct s.id,s.directory,s.parent_id from session s join message m on m.session_id=s.id where m.time_created>=?", (cutoff,)):
            record = new_record("opencode", sid, str(db) + "\\" + sid, directory, child=bool(parent))
            pending = {}
            for line_no, (timestamp, data) in enumerate(connection.execute("select time_created,data from part where session_id=? and time_created>=? order by time_created", (sid, cutoff)), 1):
                if not in_window(timestamp):
                    continue
                record["active"] = True
                part = json.loads(data)
                if part.get("type") == "tool":
                    state = part.get("state") or {}
                    observe(record, part.get("tool", ""), state.get("input", {}), timestamp, line_no, part.get("callID", line_no), pending)
                    output(record, state.get("output", ""), timestamp, line_no, part.get("callID", line_no), pending)
            if record["active"]:
                records.append(record)
        connection.close()
    # Повторные файлы одной сессии не увеличивают знаменатель.
    unique = {}
    for record in records:
        key = (record["agent"], record["id"], record["child"])
        if key not in unique or record["tool_calls"] > unique[key]["tool_calls"]:
            unique[key] = record
    records = list(unique.values())
    summary = {"since": SINCE.isoformat(), "until": UNTIL.isoformat(), "excluded_session": CURRENT, "host": os.environ.get("COMPUTERNAME"), "input_files": len(jobs), "agents": {}, "projects": [], "error_categories": dict(Counter(c for r in records for e in r["errors"] for c in e["categories"]))}
    for agent in sorted({r["agent"] for r in records}):
        group = [r for r in records if r["agent"] == agent and not r["child"]]
        summary["agents"][agent] = {"sessions": len(group), "tool_sessions": sum(r["tool_calls"] > 0 for r in group), "read_attempt_sessions": sum(bool(r["read_attempts"]) for r in group), "read_confirmed_sessions": sum(bool(r["read_confirmed"]) for r in group), "helper_sessions": sum(r["helper_calls"] > 0 for r in group), "read_or_helper_sessions": sum(bool(r["read_attempts"]) or r["helper_calls"] > 0 for r in group), "child_sessions": sum(r["agent"] == agent and r["child"] for r in records)}
    for cwd in sorted({r["cwd"] for r in records if r["agent"] == "codex" and not r["child"]}):
        group = [r for r in records if r["agent"] == "codex" and r["cwd"] == cwd and not r["child"]]
        summary["projects"].append({"cwd": cwd, "sessions": len(group), "read_attempt_sessions": sum(bool(r["read_attempts"]) for r in group), "helper_sessions": sum(r["helper_calls"] > 0 for r in group)})
    (OUT / "history-records.json").write_text(json.dumps(records, ensure_ascii=False, indent=2), encoding="utf-8")
    (OUT / "history-summary.json").write_text(json.dumps(summary, ensure_ascii=False, indent=2), encoding="utf-8")
    print(json.dumps(summary, ensure_ascii=False))

if __name__ == "__main__":
    main()
