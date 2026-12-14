"""What the user changed in the workbook (category, own note) and sends back to the phone through the sheet."""

from __future__ import annotations

import json
import os
from collections.abc import Iterable, Sequence
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any

from .config import HOME, Config

STATE = HOME / "excel-state.json"
CATEGORY, NOTES, UID = 4, 9, 11


@dataclass(frozen=True)
class Edit:
    uid: str
    edited_at: int
    category: str | None = None
    note: str | None = None


@dataclass
class EditState:
    """What each row looked like the last time this tool wrote it or read it: [category, note in the cell, note of the app]."""

    seen: dict[str, list[str]] = field(default_factory=dict)
    investments: str = ""

    @classmethod
    def load(cls, path: Path | None = None) -> EditState:
        path = path or STATE
        try:
            data = json.loads(path.read_text(encoding="utf-8"))
        except (OSError, ValueError):
            return cls()
        return cls({k: list(v) for k, v in data.get("seen", {}).items() if isinstance(v, list) and len(v) == 3}, str(data.get("investments", "")))

    def save(self, path: Path | None = None) -> None:
        path = path or STATE
        path.parent.mkdir(parents=True, exist_ok=True)
        temporary = path.with_suffix(".tmp")
        temporary.write_text(json.dumps({"seen": self.seen, "investments": self.investments}, ensure_ascii=False), encoding="utf-8")
        os.replace(temporary, path)


def _text(value: Any) -> str:
    return "" if value is None else str(value).strip()


def detect_edits(rows: Iterable[Sequence[Any]], seen: dict[str, list[str]], config: Config, now_ms: int) -> tuple[list[Edit], dict[str, list[str]]]:
    """Compares the workbook with what it looked like before. Rows never seen are only noted down, never taken as edits."""
    reverse = {excel: app for app, excel in config.labels.items()}
    updated = {uid: list(values) for uid, values in seen.items()}
    edits: list[Edit] = []
    for row in rows:
        uid = _text(row[UID - 1])
        if not uid:
            continue
        category, note = _text(row[CATEGORY - 1]), _text(row[NOTES - 1])
        known = updated.get(uid)
        if known is None:
            updated[uid] = [category, note, ""]
            continue
        changed_category = category != known[0] and category != ""
        changed_note = note != known[1]
        if not changed_category and not changed_note:
            continue
        edits.append(Edit(uid, now_ms, reverse.get(category, category) if changed_category else None, note if changed_note else None))
        known[0], known[1] = category, note
    return edits, updated
