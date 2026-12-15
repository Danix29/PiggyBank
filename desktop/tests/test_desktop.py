"""Uses the real Excel with made-up data. Run: python -m pytest desktop"""

from __future__ import annotations

import json
import os
import time
from dataclasses import replace
from datetime import datetime
from pathlib import Path

import openpyxl
import pytest

from piggybank_desktop import bridge as bridge_module
from piggybank_desktop import sync as sync_module
from piggybank_desktop.bridge import Bridge, BridgeError, Change
from piggybank_desktop.config import Config
from piggybank_desktop.workbook import BACKUPS, WorkbookBusy, WorkbookDamaged, back_up, edit, shut_down

SHEET = "📋 Movimientos"
URL = "https://script.google.com/macros/s/abc/exec"


def change(uid: str = "n1", order: int = 1, **rest: object) -> Change:
    base = Change(uid, order, False, "2026-12-13", "Tienda", "Inversión", "Gasto", -1234, "Banco Uno", False)
    return replace(base, **rest)


@pytest.fixture
def book(tmp_path: Path) -> Path:
    path = tmp_path / "Libro.xlsx"
    wb = openpyxl.Workbook()
    ws = wb.active
    ws.title = SHEET
    for row, (uid, amount) in enumerate([("h1", -10.5), ("h0", -1.0), ("h2", 99.99), ("h3", 1.0)], start=4):
        for column, value in enumerate([datetime(2026, 1, row), "📦", "Viejo", "Otros", "Gasto" if amount < 0 else "Ingreso", amount, "NO", "▮", "mi nota", "Banco Uno", uid], start=1):
            ws.cell(row, column, value)
        ws.cell(row, 1).number_format = "dd/mm/yyyy"
        ws.cell(row, 6).fill = openpyxl.styles.PatternFill("solid", fgColor="FF0000" if amount < 0 else "00FF00")
    wb.create_sheet("Resumen")["A1"] = f"=SUM('{SHEET}'!$F$4:$F$5000)"
    chart = openpyxl.chart.BarChart()
    chart.add_data(openpyxl.chart.Reference(ws, min_col=6, min_row=4, max_row=5))
    wb["Resumen"].add_chart(chart, "C3")
    wb.save(path)
    return path


class FakeBridge:
    def __init__(self, *changes: Change) -> None:
        self.changes = changes

    def pull(self, since: int) -> list[Change]:
        return [c for c in self.changes if c.order > since]


def run(path: Path, *changes: Change, since: int = 0) -> tuple[dict, Config]:
    config = Config(str(path), SHEET, labels={"Inversión": "Inversión (X)"}, icons={"Inversión": "📈"}, since=since)
    return sync_module.sync(config, FakeBridge(*changes)), config


def rows(path: Path) -> list[tuple]:
    sheet = openpyxl.load_workbook(path, data_only=True)[SHEET]
    return [row for row in sheet.iter_rows(min_row=4, max_col=11, values_only=True) if row[10]]


def total(path: Path) -> float:
    return openpyxl.load_workbook(path, data_only=True)["Resumen"]["A1"].value


def test_adds_updates_and_removes(book: Path) -> None:
    done, config = run(book, change(), change("h1", 2, concept="Corregido", amount_minor=-2000), change("h2", 3, deleted=True))
    assert done == {"added": 1, "updated": 1, "removed": 1}
    assert config.since == 3
    found = {row[10]: row for row in rows(book)}
    assert set(found) == {"n1", "h1", "h0", "h3"}
    assert found["n1"][:10] == (datetime(2026, 12, 13), "📈", "Tienda", "Inversión (X)", "Gasto", -12.34, "NO", "▮", None, "Banco Uno")
    assert found["h1"][2] == "Corregido" and found["h1"][8] == "mi nota"
    assert total(book) == pytest.approx(-32.34)  # -20 - 1 + 1 - 12.34


@pytest.mark.parametrize("day", ["2026-03-29", "2026-07-01", "2026-10-25", "2026-12-31"])
def test_dates_do_not_move(day: str) -> None:
    assert openpyxl.utils.datetime.from_excel(sync_module.excel_day(day)) == datetime.fromisoformat(day)


def test_running_twice_gives_the_same_sheet(book: Path) -> None:
    run(book, change())
    before = rows(book)
    done, _ = run(book, change())
    assert done["added"] == 0 and rows(book) == before


def test_shop_name_is_never_a_formula(book: Path) -> None:
    run(book, change(concept='=HYPERLINK("http://example.com")'))
    sheet = openpyxl.load_workbook(book)[SHEET]
    assert sheet["C8"].value == '=HYPERLINK("http://example.com")' and sheet["C8"].data_type != "f"


def test_no_text_becomes_a_formula(book: Path) -> None:
    texts = {"category": "=1+1", "type": "=2+2", "account": "@SUM(A1)"}
    run(book, change("=3+3", **texts))
    sheet = openpyxl.load_workbook(book)[SHEET]
    cells = [sheet.cell(8, column) for column in (4, 5, 10, 11)]
    assert [cell.value for cell in cells] == ["=1+1", "=2+2", "@SUM(A1)", "=3+3"]
    assert all(cell.data_type != "f" for cell in cells)


def test_only_a_note_from_the_app_touches_the_notes(book: Path) -> None:
    run(book, change("h1", 1, concept="Corregido"), change("h2", 2, note="con Ana"), change("n1", 3, note="=1+1"), change("n2", 4))
    assert {row[10]: row[8] for row in rows(book)} == {"h1": "mi nota", "h0": "mi nota", "h2": "con Ana", "h3": "mi nota", "n1": "=1+1", "n2": None}
    sheet = openpyxl.load_workbook(book)[SHEET]
    assert all(sheet.cell(row, 9).data_type != "f" for row in range(4, 10))


def test_old_sheets_without_notes_are_read(monkeypatch: pytest.MonkeyPatch) -> None:
    row = {"uid": "a", "order": 1, "deleted": False, "date": "2026-12-13", "concept": "x", "category": "Otros", "type": "Gasto", "amountMinor": 1, "account": "B", "internal": False}
    reply = {"ok": True, "more": False, "changes": [row, {**row, "uid": "b", "order": 2, "note": "hola"}]}
    monkeypatch.setattr(bridge_module.urllib.request, "urlopen", lambda request, timeout: Response(reply))
    assert [c.note for c in Bridge(URL, "s").pull(0)] == ["", "hola"]


class Stubborn:
    """Excel objects that refuse to close."""

    def __init__(self) -> None:
        self.calls: list[str] = []

    def Close(self, _save: bool) -> None:
        self.calls.append("close")
        raise RuntimeError

    def Quit(self) -> None:
        self.calls.append("quit")
        raise RuntimeError


def test_excel_quits_even_when_the_book_does_not_close() -> None:
    stubborn = Stubborn()
    shut_down(stubborn, stubborn)
    assert stubborn.calls == ["close", "quit"]


def test_chart_and_formats_survive(book: Path) -> None:
    run(book, change())
    wb = openpyxl.load_workbook(book)
    assert len(wb["Resumen"]._charts) == 1
    assert wb[SHEET]["A8"].number_format == wb[SHEET]["A5"].number_format


def test_each_row_gets_the_color_of_its_type(book: Path) -> None:
    run(book, change("n1", 1), change("n2", 2, type="Ingreso", amount_minor=500), change("n3", 3), change("h1", 4, type="Ingreso", amount_minor=700))
    sheet = openpyxl.load_workbook(book)[SHEET]
    color = {sheet.cell(row, 11).value: sheet.cell(row, 6).fill.fgColor.rgb[-6:] for row in range(4, 11)}
    assert color == {"h1": "00FF00", "h0": "FF0000", "h2": "00FF00", "h3": "00FF00", "n1": "FF0000", "n2": "00FF00", "n3": "FF0000"}
    assert sheet["I4"].value == "mi nota"


def test_no_changes_does_not_touch_the_file(book: Path) -> None:
    before = book.stat().st_mtime_ns
    run(book, change(), since=1)
    assert book.stat().st_mtime_ns == before and not (book.parent / BACKUPS).exists()


def test_open_workbook_is_left_for_later(book: Path) -> None:
    (book.parent / "~$Libro.xlsx").touch()
    before = book.read_bytes()
    with pytest.raises(WorkbookBusy):
        run(book, change())
    assert book.read_bytes() == before


def test_new_formula_error_discards_everything(book: Path) -> None:
    before = book.read_bytes()
    with pytest.raises(WorkbookDamaged), edit(book) as wb:
        wb.Worksheets("Resumen").Range("B1").Formula = "=1/0"
    assert book.read_bytes() == before
    assert not list(book.parent.glob(".piggybank-*"))


def test_old_working_copies_are_removed(book: Path) -> None:
    old, recent, other = (book.parent / name for name in (".piggybank-1.xlsx", ".piggybank-2.xlsx", "piggybank-3.xlsx"))
    for path in (old, recent, other):
        path.touch()
    two_days_ago = time.time() - 48 * 3600
    for path in (old, other):
        os.utime(path, (two_days_ago, two_days_ago))
    run(book, change())
    assert [path.exists() for path in (old, recent, other)] == [False, True, True]


def test_failure_halfway_leaves_the_original(book: Path) -> None:
    before = book.read_bytes()
    with pytest.raises(RuntimeError), edit(book) as wb:
        wb.Worksheets(SHEET).Range("F4").Value = 0
        raise RuntimeError
    assert book.read_bytes() == before


def test_backup_is_made_and_only_ten_are_kept(book: Path) -> None:
    original = book.read_bytes()
    run(book, change())
    assert [copy.read_bytes() for copy in (book.parent / BACKUPS).iterdir()] == [original]
    for _ in range(12):
        back_up(book)
    assert len(list((book.parent / BACKUPS).iterdir())) == 10


class Response:
    def __init__(self, body: dict) -> None:
        self.body = body

    def __enter__(self) -> "Response":
        return self

    def __exit__(self, *_: object) -> None: ...

    def read(self, limit: int) -> bytes:
        return json.dumps(self.body).encode()[:limit]


def test_pull_that_does_not_advance_stops(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setattr(bridge_module.urllib.request, "urlopen", lambda request, timeout: Response({"ok": True, "more": True, "changes": []}))
    with pytest.raises(BridgeError):
        Bridge(URL, "s").pull(0)


def test_oversized_reply_is_refused(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setattr(bridge_module, "MAX_REPLY", 20)
    monkeypatch.setattr(bridge_module.urllib.request, "urlopen", lambda request, timeout: Response({"ok": True, "more": False, "changes": []}))
    with pytest.raises(BridgeError):
        Bridge(URL, "s").pull(0)


def test_pull_joins_pages_and_keeps_the_latest(monkeypatch: pytest.MonkeyPatch) -> None:
    def row(uid: str, order: int, amount: int) -> dict:
        return {"uid": uid, "order": order, "deleted": False, "date": "2026-12-13", "concept": "x", "category": "Otros",
                "type": "Gasto", "amountMinor": amount, "account": "B", "internal": False}

    pages = {0: {"ok": True, "more": True, "changes": [row("a", 1, 1), row("b", 2, 2)]}, 2: {"ok": True, "more": False, "changes": [row("a", 3, 9)]}}

    monkeypatch.setattr(bridge_module.urllib.request, "urlopen", lambda request, timeout: Response(pages[json.loads(request.data)["since"]]))
    assert [(c.uid, c.amount_minor) for c in Bridge(URL, "s").pull(0)] == [("b", 2), ("a", 9)]


@pytest.mark.parametrize("url", ["http://script.google.com/macros/s/a/exec", "https://evil.com/macros/s/a/exec", "file:///c:/x", ""])
def test_other_addresses_are_refused(url: str) -> None:
    with pytest.raises(BridgeError):
        Bridge(url, "s")


def test_secret_is_stored_encrypted(tmp_path: Path) -> None:
    config = Config("x", "y")
    config.set_secret("very-secret")
    config.save(tmp_path / "c.json")
    assert "very-secret" not in (tmp_path / "c.json").read_text(encoding="utf-8")
    assert Config.load(tmp_path / "c.json").get_secret() == "very-secret"


# ---------- phase 6: edits from the workbook, investments, header, dry run, notices, pairing

from piggybank_desktop import __main__ as main_module  # noqa: E402
from piggybank_desktop.bridge import Holding  # noqa: E402
from piggybank_desktop.edits import Edit, EditState, detect_edits  # noqa: E402
from piggybank_desktop.notify import should_notify  # noqa: E402


class SpyBridge(FakeBridge):
    def __init__(self, *changes: Change, holdings: list | None = None) -> None:
        super().__init__(*changes)
        self.sent: list[Edit] = []
        self.holdings = holdings or []

    def send_edits(self, edits: list) -> int:
        self.sent += edits
        return len(edits)

    def investments(self) -> list:
        return self.holdings


def stateful(path: Path, bridge: SpyBridge, state: EditState, **config_rest: object) -> tuple[dict, Config]:
    config = Config(str(path), SHEET, labels={"Inversión": "Inversión (X)"}, icons={"Inversión": "📈"}, **config_rest)
    return sync_module.sync(config, bridge, state), config


def test_detect_edits_ignores_rows_never_seen_and_reports_changes() -> None:
    config = Config("x", "y", labels={"Comida/Ocio": "Comida (X)"})
    row = lambda uid, category, note: (None,) * 3 + (category,) + (None,) * 4 + (note, None, uid)  # noqa: E731
    edits, seen = detect_edits([row("a", "Otros", "n"), row("", "x", "x")], {}, config, 5)
    assert edits == [] and seen == {"a": ["Otros", "n", ""]}
    edits, seen = detect_edits([row("a", "Comida (X)", "n"), row("b", "Otros", "")], seen, config, 7)
    assert edits == [Edit("a", 7, "Comida/Ocio", None)] and seen["b"] == ["Otros", "", ""]
    edits, _ = detect_edits([row("a", "", "nueva")], seen, config, 9)
    assert edits == [Edit("a", 9, None, "nueva")], "a cleared category is not an edit"


def test_edit_made_in_excel_goes_to_the_sheet_once(book: Path) -> None:
    state, bridge = EditState(), SpyBridge()
    stateful(book, bridge, state)  # first run only notes down how the rows look
    assert bridge.sent == [] and state.seen["h1"][0] == "Otros"
    wb = openpyxl.load_workbook(book)
    wb[SHEET].cell(4, 4).value, wb[SHEET].cell(5, 9).value = "Gaming", "mi cambio"
    wb.save(book)
    stateful(book, bridge, state)
    assert sorted((e.uid, e.category, e.note) for e in bridge.sent) == [("h0", None, "mi cambio"), ("h1", "Gaming", None)]
    sent = len(bridge.sent)
    stateful(book, bridge, state)
    assert len(bridge.sent) == sent, "the same edit is not sent twice"


def test_the_note_of_the_user_is_not_replaced_by_the_one_of_the_app(book: Path) -> None:
    state = EditState()
    stateful(book, SpyBridge(), state)
    config = Config(str(book), SHEET)
    sync_module.sync(config, SpyBridge(change("h1", 1, note="de la app"), change("n1", 2, note="nueva")), state)
    found = {row[10]: row[8] for row in rows(book)}
    assert found["h1"] == "mi nota", "the cell already had a note of the user"
    assert found["n1"] == "nueva"
    sync_module.sync(config, SpyBridge(change("n1", 3, note="cambiada en la app")), state)
    assert {row[10]: row[8] for row in rows(book)}["n1"] == "cambiada en la app", "its own earlier note can be updated"


def test_dry_run_writes_nothing(book: Path) -> None:
    before = book.read_bytes()
    config = Config(str(book), SHEET)
    result = sync_module.sync(config, SpyBridge(change()), EditState(), dry_run=True)
    assert result["pending"] == 1 and book.read_bytes() == before and config.since == 0


def test_investments_tab_is_created_and_not_rewritten_when_equal(book: Path) -> None:
    holdings = [Holding("Fondo Uno", "Fondo", "Banco Uno", 10_000, 12_000, 2.5, "", "2026-12-14"), Holding("=Plan", "Plan", "Banco Uno", 5_000, 4_000, 0.0, "", "2026-12-14")]
    state = EditState()
    stateful(book, SpyBridge(holdings=holdings), state)
    sheet = openpyxl.load_workbook(book)["Inversiones"]
    assert [sheet.cell(r, 1).value for r in range(1, 5)] == ["Nombre", "Fondo Uno", "=Plan", "Total"]
    assert sheet.cell(2, 1).data_type != "f" and sheet.cell(4, 5).value == 160
    stamp = book.stat().st_mtime_ns
    stateful(book, SpyBridge(holdings=holdings), state)
    assert book.stat().st_mtime_ns == stamp


def test_changed_columns_stop_the_writing(book: Path) -> None:
    config = Config(str(book), SHEET, header=["Fecha", "x", "Concepto", "Categoría", "Tipo", "Importe", "Interno", "Peso", "Notas", "Cuenta", "ID"])
    before = book.read_bytes()
    with pytest.raises(WorkbookDamaged):
        sync_module.sync(config, FakeBridge(change()))
    assert book.read_bytes() == before


def test_the_notice_comes_only_at_the_third_failure() -> None:
    assert [should_notify(n) for n in range(0, 6)] == [False, False, False, True, False, False]


def test_pairing_code_carries_the_address_and_the_secret_only() -> None:
    payload = main_module.pairing_payload(URL, "abc123")
    assert payload == "piggybank://pair?u=https%3A%2F%2Fscript.google.com%2Fmacros%2Fs%2Fabc%2Fexec&k=abc123"


def test_bridge_sends_edits_in_batches_and_reads_investments(monkeypatch: pytest.MonkeyPatch) -> None:
    calls: list[dict] = []

    def fake(request: object, timeout: float) -> Response:
        body = json.loads(request.data)  # type: ignore[attr-defined]
        calls.append(body)
        if body["action"] == "edits":
            return Response({"ok": True, "applied": len(body["edits"])})
        return Response({"ok": True, "rows": [{"name": "A", "type": "Fondo", "account": "B", "investedMinor": 1, "valueMinor": 2, "units": 3}]})

    monkeypatch.setattr(bridge_module.urllib.request, "urlopen", fake)
    bridge = Bridge(URL, "s")
    assert bridge.send_edits([Edit(f"u{i}", 1, "Otros", None) for i in range(201)]) == 201
    assert [len(c["edits"]) for c in calls] == [200, 1] and "note" not in calls[0]["edits"][0]
    assert bridge.investments() == [Holding("A", "Fondo", "B", 1, 2, 3.0, "", "")]


def test_state_survives_a_bad_file(tmp_path: Path) -> None:
    path = tmp_path / "s.json"
    path.write_text("no json", encoding="utf-8")
    assert EditState.load(path).seen == {}
    state = EditState({"a": ["x", "y", ""]}, "d")
    state.save(path)
    assert EditState.load(path).seen == {"a": ["x", "y", ""]}


def test_toast_passes_title_and_text_only_through_the_environment(monkeypatch):
    from piggybank_desktop import notify

    seen = {}

    def fake_run(args, **kwargs):
        seen["script"] = args[-1]
        seen["env"] = kwargs["env"]

    monkeypatch.setattr(notify.subprocess, "run", fake_run)
    nasty_title = "it's'); Remove-Item -Recurse C:\\x; ('"
    nasty_text = "<b>&\"'`$(calc)</b> {0}"
    notify.toast(nasty_title, nasty_text)
    assert seen["env"]["PIGGY_TITLE"] == nasty_title and seen["env"]["PIGGY_TEXT"] == nasty_text
    assert "Remove-Item" not in seen["script"] and "calc" not in seen["script"] and "it's" not in seen["script"]
    assert "SecurityElement]::Escape($env:PIGGY_TITLE)" in seen["script"]
    assert "SecurityElement]::Escape($env:PIGGY_TEXT)" in seen["script"]
    assert seen["script"] == notify._SCRIPT


def test_toast_survives_a_missing_powershell(monkeypatch):
    from piggybank_desktop import notify

    def broken(*_a, **_k):
        raise OSError("no powershell")

    monkeypatch.setattr(notify.subprocess, "run", broken)
    notify.toast("a", "b")
