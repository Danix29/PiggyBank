"""Local settings. The file holds personal data, so it lives in the user folder and never in the repository."""

from __future__ import annotations

import base64
import json
import os
from dataclasses import asdict, dataclass, field, fields
from pathlib import Path

import win32crypt

HOME = Path.home() / ".piggybank"
CONFIG = HOME / "desktop.json"


@dataclass
class Config:
    workbook: str
    sheet: str
    first_row: int = 4
    url: str = ""
    """Secret of the bridge, encrypted for this Windows user."""
    secret: str = ""
    """Order of the last change already written to the workbook."""
    since: int = 0
    """Category in the app -> category in the workbook, when they differ."""
    labels: dict[str, str] = field(default_factory=dict)
    icons: dict[str, str] = field(default_factory=dict)
    """Titles of the columns the tool writes. When set, a sheet whose header changed is not touched."""
    header: list[str] = field(default_factory=list)
    """Sheet of the workbook that receives the summary of the investments."""
    investments: str = "Inversiones"
    """Runs in a row that failed; the Windows notice comes only at the third."""
    failures: int = 0
    """When the last sync finished well (ISO, local time)."""
    last_ok: str = ""

    @classmethod
    def load(cls, path: Path = CONFIG) -> Config:
        """Keys from a newer or older version are ignored, so changing version never leaves the tool unable to start."""
        known = {f.name for f in fields(cls)}
        return cls(**{key: value for key, value in json.loads(path.read_text(encoding="utf-8")).items() if key in known})

    def save(self, path: Path = CONFIG) -> None:
        path.parent.mkdir(parents=True, exist_ok=True)
        temporary = path.with_suffix(".tmp")
        temporary.write_text(json.dumps(asdict(self), ensure_ascii=False, indent=2), encoding="utf-8")
        os.replace(temporary, path)

    def set_secret(self, plain: str) -> None:
        blob = win32crypt.CryptProtectData(plain.encode(), "PiggyBank", None, None, None, 0)
        self.secret = base64.b64encode(blob).decode()

    def get_secret(self) -> str:
        return win32crypt.CryptUnprotectData(base64.b64decode(self.secret), None, None, None, 0)[1].decode()
