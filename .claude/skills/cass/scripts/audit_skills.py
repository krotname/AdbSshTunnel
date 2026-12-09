"""Воспроизводимый аудит чтений навыков; переписка и секреты не экспортируются."""
from pathlib import Path
from datetime import datetime, timezone
from concurrent.futures import ThreadPoolExecutor
from collections import Counter, defaultdict
import argparse
import importlib.util
import json
import os
import re
import sqlite3

HERE = Path(__file__).parent
READ = re.compile(r"Get-Content|read_text|read_file|read-slices|read-pages|\bcat\b|\bsed\b|\btype\b", re.I)
PATH = re.compile(r"([a-zA-Z0-9_.-]+)[\\/]+SKILL\.md", re.I)
HELPER = re.compile(r"(?:skills|CodexSkills)[\\/]+([a-zA-Z0-9_.-]+)[\\/]+(?:scripts|bin)[\\/]+", re.I)
FAILED = re.compile(r"Command blocked|FileNotFoundError|cannot find path|не удается найти путь|does not exist", re.I)
BLOCKED = re.compile(r"Command blocked|PreToolUse.{0,80}block|Прямое чтение текста превышает", re.I)

def write_json(path, value):
    path.write_text(json.dumps(value, ensure_ascii=False, indent=2), encoding="utf-8")

def inventory(home, repo):
    candidates = []
    roots = [(repo, "canonical"), (home / ".codex/skills", "codex"),
             (home / ".agents/skills", "codex-explicit"), (home / ".claude/skills", "claude"),
             (home / ".config/opencode/skills", "opencode")]
    for root, owner in roots:
        if not root.exists():
            continue
        for folder in root.iterdir():
            if not folder.is_dir() or folder.name in {".git", "node_modules"}:
                continue
            path = folder / "SKILL.md"
            if path.is_file():
                candidates.append((path, owner))
            if folder.name == ".system":
                candidates.extend((p, "system") for p in folder.glob("*/SKILL.md"))
    plugin = home / ".codex/plugins/cache/openai-primary-runtime"
    if plugin.exists():
        candidates.extend((p, "plugin") for p in plugin.glob("*/*/skills/*/SKILL.md"))
    result = []
    for path, owner in candidates:
        try:
            body = path.read_text(encoding="utf-8-sig")
            match = re.search(r"(?m)^name:\s*[\"']?([^\r\n\"']+)", body)
            result.append({"name": (match.group(1).strip() if match else path.parent.name),
                           "folder": path.parent.name, "path": str(path), "resolved": str(path.resolve()),
                           "owner": owner, "bytes": path.stat().st_size,
                           "lines": len(body.splitlines()), "heading": next((x for x in body.splitlines() if x.startswith("# ")), "")})
        except (OSError, UnicodeError):
            pass
    return result

def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--base-parser", default=str(HERE / "history_parser.py"))
    parser.add_argument("--home", type=Path, default=Path.home())
    parser.add_argument("--repo", default=r"C:\AI\repo\krotname\CodexSkills")
    parser.add_argument("--since", required=True, help="Начало периода ISO-8601 с часовым поясом")
    parser.add_argument("--until", default=datetime.now(timezone.utc).isoformat())
    parser.add_argument("--output", required=True, help="Каталог агрегатов, вне Git")
    parser.add_argument("--exclude-session", action="append", default=[], help="Известный fixture/test session ID; повторяемый")
    args = parser.parse_args()
    out = Path(args.output)
    if any((p / '.git').exists() for p in (out.resolve(), *out.resolve().parents)):
        parser.error('--output должен находиться вне Git')
    out.mkdir(parents=True, exist_ok=True)
    spec = importlib.util.spec_from_file_location("audit_base", args.base_parser)
    base = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(base)
    base.SINCE = datetime.fromisoformat(args.since)
    base.UNTIL = datetime.fromisoformat(args.until)
    if base.SINCE.tzinfo is None or base.UNTIL.tzinfo is None or base.SINCE >= base.UNTIL:
        parser.error("Нужен непустой период с часовыми поясами")
    definitions = inventory(args.home, Path(args.repo))
    aliases = {r["folder"].lower(): r["name"].lower() for r in definitions}
    headings = defaultdict(set)
    sizes = {}
    for row in definitions:
        key = row["name"].lower()
        headings[key].add(row["heading"])
        if key not in sizes or row["owner"] == "canonical":
            sizes[key] = row["bytes"]
    original_new = base.new_record

    def fresh(*pos, **kw):
        record = original_new(*pos, **kw)
        record["skill_events"] = []
        record["helper_events"] = []
        return record

    def observe(record, name, arguments, timestamp, line_no, callid, pending):
        record["tool_calls"] += 1
        data = arguments if isinstance(arguments, dict) else None
        text = arguments if isinstance(arguments, str) else json.dumps(arguments, ensure_ascii=False)
        if not data:
            try:
                data = json.loads(text)
            except (ValueError, TypeError):
                data = {}
        reads = []
        if "apply_patch" not in name.lower() and (READ.search(text) or re.search(r"(?:^|[_.])read(?:$|_file|_skill)", name, re.I)):
            reads = sorted({aliases.get(x.lower(), x.lower()) for x in PATH.findall(text)})
            if not reads and re.search(r"\bSKILL\.md", text) and isinstance(data, dict):
                folder = Path(data.get("workdir", data.get("cwd", ""))).name.lower()
                if folder in aliases:
                    reads = [aliases[folder]]
        if name.lower() in {"skill", "skill_tool"} and isinstance(data, dict):
            explicit = data.get("skill", data.get("name", ""))
            if explicit:
                reads.append(aliases.get(explicit.lower(), explicit.lower()).split(":")[-1])
        events = []
        for skill in sorted(set(reads)):
            event = {"skill": skill, "time": timestamp, "line": line_no, "call_id": callid,
                     "partial": bool(re.search(r"-Skip|-First|-TotalCount|\bsed\s+-n|read-slices|read-pages", text, re.I)),
                     "confirmed": False, "blocked": False, "failed": False}
            events.append(event)
            record["skill_events"].append(event)
        helpers = sorted({aliases.get(x.lower(), x.lower()) for x in HELPER.findall(text)})
        for skill in helpers:
            record["helper_events"].append({"skill": skill, "time": timestamp, "line": line_no, "call_id": callid,
                                             "inspection": bool(READ.search(text) or re.match(r"\s*(?:rg|Get-Item)", text, re.I))})
        if events:
            pending[callid] = events

    def output(record, result, timestamp, line_no, callid, pending, is_error=False):
        events = pending.pop(callid, None)
        body = result if isinstance(result, str) else json.dumps(result, ensure_ascii=False)
        categories = [name for name, pattern in base.ERRORS.items() if pattern.search(body)]
        if categories:
            record['errors'].append({'categories': categories, 'time': timestamp, 'line': line_no,
                                     'call_id': callid, 'skills': sorted({e['skill'] for e in events or []})})
        if not events:
            return
        failed = bool(is_error or FAILED.search(body))
        for event in events:
            event["result_line"] = line_no
            event["blocked"] = bool(BLOCKED.search(body))
            event["failed"] = failed
            skill = event["skill"]
            names = {skill} | {k for k, v in aliases.items() if v == skill}
            signature = any(re.search(r"name:\s*[\"']?" + re.escape(n) + r"(?:[\"'\s\\]|$)", body, re.I) for n in names)
            signature = signature or any(h and h in body for h in headings.get(skill, ()))
            event["confirmed"] = bool(signature and not failed and not event['blocked'])

    base.new_record = fresh
    base.observe = observe
    base.output = output
    jobs = []
    home = args.home
    for agent, root in [("codex", home / ".codex/sessions"), ("codex", home / ".codex/archived_sessions"), ("claude_code", home / ".claude/projects")]:
        if root.exists():
            jobs.extend((agent, p) for p in root.rglob("*.jsonl") if p.stat().st_mtime >= base.SINCE.timestamp())
    records = []
    # Четыре лёгких потоковых чтения; без повторов, исходные журналы не меняются.
    with ThreadPoolExecutor(max_workers=4) as pool:
        for rec in pool.map(base.scan_file, jobs):
            if rec["active"] and rec["id"] != base.CURRENT:
                records.append(rec)
    db = home / ".local/share/opencode/opencode.db"
    if db.exists():
        con = sqlite3.connect(db.as_uri() + "?mode=ro", uri=True, timeout=10)
        cutoff = int(base.SINCE.timestamp() * 1000)
        ceiling = int(base.UNTIL.timestamp() * 1000)
        query = ("select id,directory,parent_id from session where id in ("
                 "select session_id from message where time_created between ? and ? union "
                 "select session_id from part where time_created between ? and ?)")
        for sid, directory, parent in con.execute(query, (cutoff, ceiling, cutoff, ceiling)):
            rec = fresh("opencode", sid, str(db) + "\\" + sid, directory, child=bool(parent))
            pending = {}
            for line_no, (timestamp, raw) in enumerate(con.execute("select time_created,data from part where session_id=? and time_created>=? order by time_created", (sid, cutoff)), 1):
                if not base.in_window(timestamp):
                    continue
                rec["active"] = True
                try:
                    part = json.loads(raw)
                except (ValueError, TypeError):
                    rec["parse_errors"] += 1
                    continue
                if not isinstance(part, dict):
                    rec["parse_errors"] += 1
                    continue
                if part.get("type") == "tool":
                    state = part.get("state") or {}
                    cid = part.get("callID", line_no)
                    observe(rec, part.get("tool", ""), state.get("input", {}), timestamp, line_no, cid, pending)
                    if state.get("status") in {"completed", "error"} or "output" in state or "error" in state:
                        output(rec, state.get("error") or state.get("output", ""), timestamp, line_no, cid, pending,
                               is_error=state.get("status") == "error")
            if rec["active"]:
                records.append(rec)
        con.close()
    exclusions = set(args.exclude_session)
    eligible = [r for r in records if r['id'] not in exclusions
                and r.get('source') not in ('fixture', 'test-fixture')
                and not ({'fixtures', 'test-fixtures'} & {p.casefold() for p in Path(r['path']).parts})]
    excluded_count = len(records) - len(eligible)
    record_count = len(eligible)
    unique = {}
    for row in eligible:
        key = (row["agent"], row["id"], row["child"])
        if key not in unique or row["tool_calls"] > unique[key]["tool_calls"]:
            unique[key] = row
    deduplicated = list(unique.values())
    records = deduplicated
    summary = {"since": args.since, "until": args.until, "host": os.environ.get("COMPUTERNAME"),
               "excluded_session": base.CURRENT, "input_files": len(jobs), "definitions": len(definitions), "agents": {},
               "coverage": {'local_only': True, 'duplicates': record_count - len(unique),
                            'excluded_fixtures': excluded_count,
                            'read_errors': sum('read_error' in r for r in deduplicated),
                            'parse_errors': sum(r['parse_errors'] for r in deduplicated),
                            'opencode_db_present': db.exists()}}
    for agent in sorted({r["agent"] for r in records}):
        rows = [r for r in records if r["agent"] == agent and not r["child"]]
        stats = defaultdict(Counter)
        for row in rows:
            by_skill = defaultdict(list)
            helper_skills = {e["skill"] for e in row["helper_events"] if not e["inspection"]}
            for event in row["skill_events"]:
                by_skill[event["skill"]].append(event)
            for skill, events in by_skill.items():
                stats[skill].update(sessions=1, confirmed_sessions=any(e["confirmed"] for e in events),
                                    calls=len(events), partial_calls=sum(e["partial"] for e in events),
                                    confirmed_calls=sum(e["confirmed"] for e in events),
                                    blocked_calls=sum(e["blocked"] for e in events),
                                    failed_calls=sum(e["failed"] for e in events),
                                    repeated_sessions=len(events)>1, read_and_helper_sessions=skill in helper_skills)
            for skill in helper_skills:
                stats[skill]["helper_path_sessions"] += 1
        summary["agents"][agent] = {"sessions": len(rows), "tool_sessions": sum(r["tool_calls"]>0 for r in rows),
                                    "child_sessions": sum(r["agent"] == agent and r["child"] for r in records),
                                    "error_categories": dict(Counter(c for r in rows for e in r['errors'] for c in e['categories'])),
                                    "skills": [{"name":k, **v, "current_bytes":sizes.get(k,0),
                                                "current_bytes_times_calls":sizes.get(k,0)*v["calls"]}
                                               for k,v in sorted(stats.items(), key=lambda x:-x[1]["sessions"])]}
    write_json(out / "definitions.json", definitions)
    event_fields = {"agent", "id", "path", "cwd", "child", "active", "first", "last", "tool_calls",
                    "helper_calls", "errors", "parse_errors", "read_error", "skill_events", "helper_events"}
    write_json(out / "events.json", [{k:v for k,v in r.items() if k in event_fields} for r in records])
    write_json(out / "summary.json", summary)
    print(json.dumps({k:v for k,v in summary.items() if k != "agents"}, ensure_ascii=False))
    for agent, data in summary["agents"].items():
        print(json.dumps({"agent":agent, "sessions":data["sessions"], "tools":data["tool_sessions"], "skills":data["skills"][:18]},ensure_ascii=False))

if __name__ == "__main__":
    main()
