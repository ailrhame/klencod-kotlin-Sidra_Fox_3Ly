#!/usr/bin/env python3
"""Fetch licensed Arabic ARCD training QA rows for the Sidra Fox bundled knowledge pack."""
from __future__ import annotations
import json
import re
import sys
import time
import urllib.parse
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "app/src/main/assets/sidra_arcd_qa.txt"
DATASET = "hsseinmz/arcd"
BASE = "https://datasets-server.huggingface.co"
USER_AGENT = "SidraFox-KnowledgePack/2.2.0 (dataset ingestion; MIT ARCD)"


def request_json(url: str, attempts: int = 3) -> dict:
    last_error = None
    for attempt in range(attempts):
        try:
            req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT, "Accept": "application/json"})
            with urllib.request.urlopen(req, timeout=25) as response:
                if response.status != 200:
                    raise RuntimeError(f"HTTP {response.status}")
                raw = response.read(12 * 1024 * 1024 + 1)
                if len(raw) > 12 * 1024 * 1024:
                    raise RuntimeError("Dataset response exceeded 12 MiB")
                return json.loads(raw.decode("utf-8"))
        except Exception as exc:  # network failures must not block a build with the bundled curated pack
            last_error = exc
            if attempt + 1 < attempts:
                time.sleep(2 ** attempt)
    raise RuntimeError(f"Dataset download failed: {last_error}")


def normalize(value: str) -> str:
    value = value.casefold().strip()
    value = re.sub(r"[\u064b-\u065f\u0670\u0640]", "", value)
    value = re.sub(r"[أإآ]", "ا", value)
    value = re.sub(r"ى", "ي", value)
    return re.sub(r"\s+", " ", value)


def one_line(value: str) -> str:
    return re.sub(r"\s+", " ", str(value)).strip()


def main() -> int:
    OUT.parent.mkdir(parents=True, exist_ok=True)
    try:
        split_info = request_json(f"{BASE}/splits?dataset={urllib.parse.quote(DATASET, safe='')}")
        splits = split_info.get("splits", [])
        candidate = next((x for x in splits if x.get("split") == "train"), None)
        if not candidate:
            raise RuntimeError("ARCD training split is not available")
        config = candidate.get("config") or "plain_text"
        rows: list[dict] = []
        offset = 0
        total = int(candidate.get("num_rows", 0))
        while offset < total:
            length = min(100, total - offset)
            query = urllib.parse.urlencode({"dataset": DATASET, "config": config, "split": "train", "offset": offset, "length": length})
            payload = request_json(f"{BASE}/rows?{query}")
            batch = payload.get("rows", [])
            if not batch:
                break
            rows.extend(item.get("row", {}) for item in batch)
            offset += len(batch)
            if len(batch) < length:
                break
        seen: set[str] = set()
        pairs: list[tuple[str, str]] = []
        for row in rows:
            question = one_line(row.get("question", "")).lstrip("-–— ")
            answers = row.get("answers") or {}
            answer_values = answers.get("text", []) if isinstance(answers, dict) else []
            answer = one_line(answer_values[0]) if answer_values else ""
            if len(question) < 8 or len(answer) < 2:
                continue
            if not re.search(r"[\u0600-\u06ff]", question) or not re.search(r"[\u0600-\u06ff]", answer):
                continue
            key = normalize(question)
            if key in seen:
                continue
            seen.add(key)
            pairs.append((question, answer))
        if not pairs:
            raise RuntimeError("ARCD returned no valid Arabic question-answer pairs")
        content = "\n\n".join(f"سؤال: {q}\nجواب: {a}" for q, a in pairs) + "\n"
        OUT.write_text(content, encoding="utf-8")
        print(f"ARCD: wrote {len(pairs)} unique Arabic QA pairs from {len(rows)} training rows")
        return 0
    except Exception as exc:
        # Preserve the previous snapshot if present; never erase a valid knowledge pack on a network outage.
        if not OUT.exists():
            OUT.write_text("", encoding="utf-8")
        print(f"WARNING: ARCD refresh skipped; existing knowledge snapshot preserved: {exc}", file=sys.stderr)
        return 0


if __name__ == "__main__":
    raise SystemExit(main())
