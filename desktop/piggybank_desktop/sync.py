"""Writes the changes of the phone into the movements sheet."""

from __future__ import annotations

from collections.abc import Sequence
from datetime import date
from pathlib import Path
from typing import Any

from .bridge import Bridge, Change
from .config import Config
from .workbook import WorkbookDamaged, edit

# Fixed layout of the sheet: date, icon, concept, category, type, amount, internal, weight, notes, account, ID.
DATE, ICON, CONCEPT, CATEGORY, TYPE, AMOUNT, INTERNAL, WEIGHT, NOTES, ACCOUNT, UID = range(1, 12)
_EURO_PER_BAR = 562.5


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


def apply_changes(sheet: Any, changes: Sequence[Change], config: Config) -> dict[str, int]:
    """Updates by ID, so running it twice leaves the sheet the same."""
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
        _write(sheet, row, change, config, date_format)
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


def _write(sheet: Any, row: int, change: Change, config: Config, date_format: str) -> None:
    """Two blocks instead of ten cells, around the notes, where only a note written in the app is copied."""
    amount = change.amount_minor / 100
    sheet.Range(sheet.Cells(row, DATE), sheet.Cells(row, WEIGHT)).Value = ((
        excel_day(change.date), config.icons.get(change.category, ""), _text(change.concept),
        _text(config.labels.get(change.category, change.category)), _text(change.type), amount,
        "SI" if change.internal else "NO", "▮" * max(1, round(abs(amount) / _EURO_PER_BAR)),
    ),)
    sheet.Range(sheet.Cells(row, ACCOUNT), sheet.Cells(row, UID)).Value = ((_text(change.account), _text(change.uid)),)
    if change.note:
        sheet.Cells(row, NOTES).Value = _text(change.note)
    sheet.Cells(row, DATE).NumberFormatLocal = date_format


def sync(config: Config, bridge: Bridge) -> dict[str, int]:
    changes = bridge.pull(config.since)
    if not changes:
        return {"added": 0, "updated": 0, "removed": 0}
    with edit(Path(config.workbook)) as book:
        done = apply_changes(book.Worksheets(config.sheet), changes, config)
    # Only now: if the workbook was busy, the same changes are read again next time.
    config.since = changes[-1].order
    return done
