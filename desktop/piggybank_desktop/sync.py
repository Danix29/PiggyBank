"""Writes the changes of the phone into the movements sheet."""

from __future__ import annotations

import hashlib
import json
import logging
import time
from collections.abc import Sequence
from datetime import date
from pathlib import Path
from typing import Any

from .bridge import Bridge, BridgeError, Change, Holding
from .config import Config
from .edits import EditState, detect_edits
from .workbook import WorkbookBusy, WorkbookDamaged, edit, peek

log = logging.getLogger("piggybank")

# Fixed layout of the sheet: date, icon, concept, category, type, amount, internal, weight, notes, account, ID.
DATE, ICON, CONCEPT, CATEGORY, TYPE, AMOUNT, INTERNAL, WEIGHT, NOTES, ACCOUNT, UID = range(1, 12)
_EURO_PER_BAR = 562.5
_MAX_BARS = 40  # an unusual amount must not fill the cell with hundreds of bars


def _text(value: str) -> str:
    """The apostrophe stops Excel from running a text as a formula."""
    return "'" + value if value else value


def excel_day(iso: str) -> int:
    """Day number used by Excel. A datetime would be shifted to UTC on the way and land on the day before."""
    return (date.fromisoformat(iso) - date(1899, 12, 30)).days


def read_rows(sheet: Any, first: int) -> list[tuple]:
    used = sheet.UsedRange
    last = max(used.Row + used.Rows.Count - 1, first)
    return list(sheet.Range(sheet.Cells(first, 1), sheet.Cells(last + 1, UID)).Value)


def _is_empty(row: tuple) -> bool:
    return all(row[column - 1] in (None, "") for column in (DATE, CONCEPT, AMOUNT, UID))


def _cents(rows: Sequence[tuple]) -> int:
    return sum(round(row[AMOUNT - 1] * 100) for row in rows if isinstance(row[AMOUNT - 1], (int, float)))


def validate_header(sheet: Any, config: Config) -> None:
    """If the user moved or renamed the columns, writing by position would damage the sheet."""
    if not config.header:
        return
    found = [str(sheet.Cells(config.first_row - 1, column).Value or "").strip().lower() for column in range(1, UID + 1)]
    if found != [title.strip().lower() for title in config.header]:
        raise WorkbookDamaged("Las columnas del Excel ya no son las de antes. No se ha tocado el Excel.")


def apply_changes(sheet: Any, changes: Sequence[Change], config: Config, seen: dict[str, list[str]] | None = None) -> dict[str, int]:
    """Updates by ID, so running it twice leaves the sheet the same. With [seen], a note of the user in the workbook is never replaced."""
    validate_header(sheet, config)
    first = config.first_row
    rows = read_rows(sheet, first)
    row_of = {row[UID - 1]: first + i for i, row in enumerate(rows) if row[UID - 1]}
    filled = {first + i: row[TYPE - 1] for i, row in enumerate(rows) if not _is_empty(row)}
    # Expenses and income have their own colors, and rows alternate between two shades.
    models = {(kind, row % 2): row for row, kind in filled.items()}
    next_row = max(filled, default=first - 1) + 1
    expected = _cents(rows)
    date_format = sheet.Cells(first, DATE).NumberFormatLocal
    done = {"added": 0, "updated": 0, "removed": 0}

    for change in changes:
        row = row_of.get(change.uid)
        old = round((sheet.Cells(row, AMOUNT).Value or 0) * 100) if row else 0
        if change.deleted:
            if seen is not None:
                seen.pop(change.uid, None)
            if row:
                sheet.Range(sheet.Cells(row, DATE), sheet.Cells(row, UID)).ClearContents()
                del row_of[change.uid]
                filled.pop(row, None)
                expected -= old
                done["removed"] += 1
            continue
        if row is None:
            row, next_row = next_row, next_row + 1
            row_of[change.uid] = row
            done["added"] += 1
        else:
            done["updated"] += 1
        if filled.get(row) != change.type:
            _dress(sheet, row, models.get((change.type, row % 2)))
        filled[row] = change.type
        models.setdefault((change.type, row % 2), row)
        _write(sheet, row, change, config, date_format, seen)
        expected += change.amount_minor - old

    if _cents(read_rows(sheet, first)) != expected:
        raise WorkbookDamaged("La suma de los movimientos no cuadra. No se ha tocado el Excel.")
    return done


def _dress(sheet: Any, row: int, model: int | None) -> None:
    """Gives a row the format and drop-downs of a similar one, keeping the notes of the user."""
    if model is None or model == row:
        return
    notes = sheet.Cells(row, NOTES).Formula
    target = sheet.Range(sheet.Cells(row, DATE), sheet.Cells(row, UID))
    # Copying straight to the target does not touch the clipboard.
    sheet.Range(sheet.Cells(model, DATE), sheet.Cells(model, UID)).Copy(target)
    target.ClearContents()
    if notes:
        sheet.Cells(row, NOTES).Formula = notes


def _write(sheet: Any, row: int, change: Change, config: Config, date_format: str, seen: dict[str, list[str]] | None = None) -> None:
    """Two blocks instead of ten cells, around the notes, where only a note written in the app is copied."""
    amount = change.amount_minor / 100
    sheet.Range(sheet.Cells(row, DATE), sheet.Cells(row, WEIGHT)).Value = ((
        excel_day(change.date), config.icons.get(change.category, ""), _text(change.concept),
        _text(config.labels.get(change.category, change.category)), _text(change.type), amount,
        "SI" if change.internal else "NO", "▮" * min(_MAX_BARS, max(1, round(abs(amount) / _EURO_PER_BAR))),
    ),)
    sheet.Range(sheet.Cells(row, ACCOUNT), sheet.Cells(row, UID)).Value = ((_text(change.account), _text(change.uid)),)
    label = config.labels.get(change.category, change.category)
    if seen is None:
        if change.note:
            sheet.Cells(row, NOTES).Value = _text(change.note)
    else:
        # The note of the app goes in only when the cell is empty or still holds the last one the app put there.
        known = seen.get(change.uid, ["", "", ""])
        current = str(sheet.Cells(row, NOTES).Value or "").strip()
        if change.note and current in ("", known[2]):
            sheet.Cells(row, NOTES).Value = _text(change.note)
            current = change.note
            known[2] = change.note
        seen[change.uid] = [label, current, known[2]]
    sheet.Cells(row, DATE).NumberFormatLocal = date_format


def write_investments(book: Any, name: str, holdings: Sequence[Holding]) -> None:
    """A tab with the picture of the investments at this moment. Written whole, and nothing else in the workbook points at it."""
    try:
        sheet = book.Worksheets(name)
    except Exception:  # noqa: BLE001 - COM raises its own error type when the sheet does not exist
        sheet = book.Worksheets.Add(After=book.Worksheets(book.Worksheets.Count))
        sheet.Name = name
    sheet.Cells.ClearContents()
    header = ("Nombre", "Tipo", "Cuenta", "Invertido", "Valor", "Participaciones", "Símbolo", "Actualizado")
    body = [
        (_text(h.name), _text(h.type), _text(h.account), h.invested_minor / 100, h.value_minor / 100, h.units, _text(h.symbol), _text(h.updated)) for h in holdings
    ]
    total = ("Total", "", "", sum(h.invested_minor for h in holdings) / 100, sum(h.value_minor for h in holdings) / 100, "", "", "")
    values = (header, *body, total)
    sheet.Range(sheet.Cells(1, 1), sheet.Cells(len(values), len(header))).Value = values
    sheet.Range(sheet.Cells(2, 4), sheet.Cells(len(values), 5)).NumberFormat = "#,##0.00 [$€-es-ES]"


def _digest(holdings: Sequence[Holding]) -> str:
    return hashlib.sha256(json.dumps([vars(h) for h in holdings], sort_keys=True).encode()).hexdigest()


def sync(config: Config, bridge: Bridge, state: EditState | None = None, dry_run: bool = False) -> dict[str, int]:
    """With [state] the workbook is also read: what the user changed there goes to the phone before anything is written."""
    sent = 0
    if state is not None:
        try:
            with peek(Path(config.workbook)) as book:
                rows = read_rows(book.Worksheets(config.sheet), config.first_row)
            edits, seen = detect_edits(rows, state.seen, config, int(time.time() * 1000))
            if edits and not dry_run:
                sent = bridge.send_edits(edits)
            if not dry_run:
                state.seen = seen
        except WorkbookBusy:
            pass
    changes = bridge.pull(config.since)
    holdings: list[Holding] = []
    if state is not None and config.investments:
        try:
            holdings = bridge.investments()
        except BridgeError:
            log.info("La hoja de Google aún no tiene la pestaña de inversiones: actualiza Code.gs.")
    fresh = bool(holdings) and _digest(holdings) != state.investments  # type: ignore[union-attr]
    done = {"added": 0, "updated": 0, "removed": 0}
    if dry_run:
        return {"pending": len(changes), "investments": int(fresh), "edits_sent": sent}
    if changes or fresh:
        with edit(Path(config.workbook)) as book:
            if changes:
                done = apply_changes(book.Worksheets(config.sheet), changes, config, state.seen if state is not None else None)
            if fresh:
                write_investments(book, config.investments, holdings)
        # Only now: if the workbook was busy, the same changes are read again next time.
        if changes:
            config.since = changes[-1].order
        if fresh and state is not None:
            state.investments = _digest(holdings)
    if state is not None:
        state.save()
    return done
