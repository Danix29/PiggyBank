"""Client for the private Google Sheet."""

from __future__ import annotations

import json
import re
import urllib.request
from dataclasses import dataclass

MAX_REPLY = 10_000_000
URL = re.compile(r"https://script\.google\.com/macros/s/[\w-]+/exec")


class BridgeError(Exception):
    pass


@dataclass(frozen=True)
class Change:
    uid: str
    order: int
    deleted: bool
    date: str
    concept: str
    category: str
    type: str
    amount_minor: int
    account: str
    internal: bool
    note: str = ""


@dataclass(frozen=True)
class Holding:
    name: str
    type: str
    account: str
    invested_minor: int
    value_minor: int
    units: float
    symbol: str
    updated: str


class Bridge:
    def __init__(self, url: str, secret: str, timeout: float = 60) -> None:
        if not URL.fullmatch(url):
            raise BridgeError("La dirección no es la de un script de Google.")
        self._url, self._secret, self._timeout = url, secret, timeout

    def ping(self) -> None:
        self._call("ping")

    def pull(self, since: int) -> list[Change]:
        """Latest state of every movement changed after [since], oldest change first."""
        latest: dict[str, Change] = {}
        while True:
            reply, start = self._call("pull", since=since), since
            for row in reply["changes"]:
                change = Change(
                    row["uid"], row["order"], row["deleted"], row["date"], row["concept"], row["category"],
                    row["type"], row["amountMinor"], row["account"], row["internal"], row.get("note", ""),
                )
                latest[change.uid] = change
                since = max(since, change.order)
            if not reply["more"]:
                return sorted(latest.values(), key=lambda change: change.order)
            if since <= start:
                raise BridgeError("La hoja no avanza al leer los cambios.")

    def send_edits(self, edits: list) -> int:
        """What the workbook changed. The sheet keeps whatever the phone changed later."""
        applied = 0
        for start in range(0, len(edits), 200):
            batch = [{k: v for k, v in {"uid": e.uid, "editedAt": e.edited_at, "category": e.category, "note": e.note}.items() if v is not None} for e in edits[start:start + 200]]
            applied += int(self._call("edits", edits=batch).get("applied", 0))
        return applied

    def investments(self) -> list[Holding]:
        return [
            Holding(r["name"], r["type"], r["account"], r["investedMinor"], r["valueMinor"], float(r["units"]), r.get("symbol", ""), r.get("updated", ""))
            for r in self._call("pullInvestments")["rows"]
        ]

    def stats(self) -> dict:
        reply = self._call("stats")
        return {"rows": reply["rows"], "sum_minor": reply["sumMinor"], "deleted": reply["deleted"]}

    def archive(self, before: str) -> int:
        return int(self._call("archive", before=before)["moved"])

    def _call(self, action: str, **data: object) -> dict:
        body = json.dumps({"secret": self._secret, "action": action, **data}).encode()
        request = urllib.request.Request(self._url, body, {"Content-Type": "application/json"})
        try:
            with urllib.request.urlopen(request, timeout=self._timeout) as response:
                reply = json.loads(response.read(MAX_REPLY))
        except (OSError, ValueError) as error:
            raise BridgeError(f"Sin respuesta válida de Google ({type(error).__name__}).") from None
        if not reply.get("ok"):
            raise BridgeError(f"Google ha rechazado la petición: {reply.get('error')}")
        return reply
