#!/usr/bin/env python3
"""Ограниченный Unicode-поиск в существующем архиве CASS без записи в базу."""

from __future__ import annotations

import argparse
import json
import os
from pathlib import Path
import sqlite3
import sys
import time


def default_db() -> Path:
    directory = os.environ.get("CASS_DATA_DIR")
    if directory:
        return Path(directory) / "agent_search.db"
    if os.name == "nt":
        return Path(os.environ["LOCALAPPDATA"]) / "cass" / "agent_search.db"
    return Path.home() / ".local/share/coding-agent-search/agent_search.db"


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("query", help="Все слова должны встречаться в одном сообщении")
    parser.add_argument("--db", type=Path, default=default_db())
    parser.add_argument("--agent", action="append", default=[])
    parser.add_argument("--workspace", help="Проект или его подкаталог, без соседних проектов")
    parser.add_argument("--limit", type=int, default=5)
    parser.add_argument("--timeout", type=int, default=15000, help="Бюджет в миллисекундах")
    args = parser.parse_args()
    terms = args.query.casefold().split()
    if not terms or len(terms) > 16:
        parser.error("query должен содержать от 1 до 16 слов")
    if not 1 <= args.limit <= 100 or not 1 <= args.timeout <= 60000:
        parser.error("limit: 1..100; timeout: 1..60000")

    started = time.monotonic()
    deadline = started + args.timeout / 1000
    result = {
        "query": args.query,
        "mode": "unicode_substring",
        "order": "archive_message_id_desc",
        "count": 0,
        "hits": [],
        "coverage": "indexed_archive_only",
        "total_matches": None,
        "budget": {"budget_ms": args.timeout, "timed_out": False},
    }
    connection = None
    status = 0
    try:
        db = args.db.resolve(strict=True)
        connection = sqlite3.connect(
            db.as_uri() + "?mode=ro",
            uri=True,
            timeout=min(1.0, args.timeout / 1000),
        )
        connection.execute("PRAGMA query_only=ON")
        connection.set_progress_handler(lambda: time.monotonic() >= deadline, 1000)

        def contains_terms(content: str) -> bool:
            folded = content.casefold()
            return all(term in folded for term in terms)

        connection.create_function("contains_terms", 1, contains_terms, deterministic=True)
        conditions = []
        parameters: list[object] = []
        if args.agent:
            conditions.append("a.slug IN (" + ",".join("?" for _ in args.agent) + ")")
            parameters.extend(args.agent)
        if args.workspace:
            workspace = args.workspace.replace("\\", "/").rstrip("/").casefold()

            def in_workspace(path: str | None) -> bool:
                if path is None:
                    return False
                normalized = path.replace("\\", "/").rstrip("/").casefold()
                return normalized == workspace or normalized.startswith(workspace + "/")

            connection.create_function("in_workspace", 1, in_workspace, deterministic=True)
            conditions.append("in_workspace(w.path)")
        predicate = "contains_terms(m.content)"
        if conditions:
            # Не читай и не casefold содержимое сообщений чужого агента/проекта.
            predicate = "CASE WHEN " + " AND ".join(conditions) + " THEN " + predicate + " ELSE 0 END"
        parameters.append(args.limit)
        cursor = connection.execute(
            "SELECT c.source_path, m.idx + 1, a.slug, c.source_id, c.id, "
            "w.path, m.created_at FROM messages m "
            # CROSS JOIN сохраняет порядок обхода по message id и позволяет
            # остановиться на LIMIT без сортировки всего архива сообщений.
            "CROSS JOIN conversations c ON c.id=m.conversation_id "
            "CROSS JOIN agents a ON a.id=c.agent_id "
            "LEFT JOIN workspaces w ON w.id=c.workspace_id WHERE "
            + predicate
            + " ORDER BY m.id DESC LIMIT ?",
            parameters,
        )
        fields = (
            "source_path", "line_number", "agent", "source_id", "conversation_id",
            "workspace", "created_at",
        )
        for row in cursor:
            result["hits"].append(dict(zip(fields, row)))
    except sqlite3.OperationalError as error:
        if time.monotonic() >= deadline and "interrupt" in str(error).lower():
            result["budget"]["timed_out"] = True
            status = 10
        else:
            result["error"] = str(error)
            status = 2
    except (OSError, sqlite3.Error) as error:
        result["error"] = str(error)
        status = 2
    finally:
        if connection is not None:
            connection.close()
    result["count"] = len(result["hits"])
    result["budget"]["elapsed_ms"] = round((time.monotonic() - started) * 1000)
    if time.monotonic() >= deadline:
        result["budget"]["timed_out"] = True
        status = status or 10
    print(json.dumps(result, ensure_ascii=False))
    return status


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    raise SystemExit(main())
