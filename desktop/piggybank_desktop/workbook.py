"""Safe edits of a live workbook through Excel itself, which keeps charts and formats intact."""

from __future__ import annotations

import logging
import os
import shutil
from collections.abc import Iterator
from contextlib import contextmanager
from datetime import datetime
from pathlib import Path
from typing import Any

import pythoncom
import win32com.client

log = logging.getLogger("piggybank")

BACKUPS = "Copias PiggyBank"
KEEP = 10
_MANUAL, _AUTOMATIC = -4135, -4105
_NO_MACROS = 3
_FIRST_ERROR, _LAST_ERROR = -2146826288, -2146826245


class WorkbookBusy(Exception):
    pass


class WorkbookDamaged(Exception):
    pass


def ensure_closed(path: Path) -> None:
    """Excel keeps an exclusive lock while a workbook is open."""
    if path.with_name("~$" + path.name).exists():
        raise WorkbookBusy("El Excel está abierto. Se actualizará en la próxima ejecución.")
    try:
        with path.open("r+b"):
            pass
    except PermissionError:
        raise WorkbookBusy("El Excel está en uso. Se actualizará en la próxima ejecución.") from None


def back_up(path: Path, keep: int = KEEP) -> Path:
    folder = path.parent / BACKUPS
    folder.mkdir(exist_ok=True)
    target = folder / f"{path.stem} {datetime.now():%Y-%m-%d %H.%M.%S.%f}{path.suffix}"
    shutil.copy2(path, target)
    for old in sorted(folder.glob(f"{path.stem} ????-??-?? *{path.suffix}"))[:-keep]:
        old.unlink()
    return target


def count_errors(book: Any) -> int:
    """Cells showing #REF!, #NAME? and the like."""
    total = 0
    for sheet in book.Worksheets:
        values = sheet.UsedRange.Value
        rows = values if isinstance(values, tuple) else ((values,),)
        total += sum(
            1 for row in rows for value in row
            if isinstance(value, int) and not isinstance(value, bool) and _FIRST_ERROR <= value <= _LAST_ERROR
        )
    return total


def shut_down(book: Any, excel: Any) -> None:
    """Each step on its own: a book that does not close must not leave a hidden Excel running."""
    for target, close in ((book, lambda: book.Close(False)), (excel, lambda: excel.Quit())):
        if target is None:
            continue
        try:
            close()
        except Exception as error:  # noqa: BLE001 - the original error matters more than this one
            log.warning("Excel no ha respondido al cerrar: %s", type(error).__name__)


@contextmanager
def edit(path: Path) -> Iterator[Any]:
    """Opens a working copy. The original is replaced only if the block ends well and no new error shows up."""
    ensure_closed(path)
    before = path.stat()
    work = path.with_name(f".piggybank-{os.getpid()}{path.suffix}")
    shutil.copy2(path, work)
    pythoncom.CoInitialize()
    excel = book = None
    try:
        # A separate hidden Excel: the user's own windows are never touched.
        excel = win32com.client.DispatchEx("Excel.Application")
        excel.Visible = excel.DisplayAlerts = excel.ScreenUpdating = excel.EnableEvents = False
        excel.AutomationSecurity = _NO_MACROS
        book = excel.Workbooks.Open(str(work), UpdateLinks=0)
        errors = count_errors(book)
        excel.Calculation = _MANUAL
        yield book
        excel.Calculation = _AUTOMATIC
        excel.CalculateFull()
        if count_errors(book) > errors:
            raise WorkbookDamaged("El cambio provocaría errores en las fórmulas. No se ha tocado el Excel.")
        book.Save()
        book.Close(False)
        book = None
        ensure_closed(path)
        now = path.stat()
        if (now.st_mtime_ns, now.st_size) != (before.st_mtime_ns, before.st_size):
            raise WorkbookBusy("El Excel ha cambiado mientras se actualizaba. Se reintentará.")
        back_up(path)
        os.replace(work, path)
    finally:
        shut_down(book, excel)
        book = excel = None
        pythoncom.CoUninitialize()
        work.unlink(missing_ok=True)
