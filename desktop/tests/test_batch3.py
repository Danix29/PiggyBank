"""Lock between syncs, tolerant settings, status and the checks of the command line."""

from __future__ import annotations

import json
import os
import time
from pathlib import Path

import pytest

from piggybank_desktop import __main__ as main_module
from piggybank_desktop.config import Config
from piggybank_desktop.lock import AlreadyRunning, SyncLock


def test_second_sync_waits_and_the_lock_is_released(tmp_path: Path) -> None:
    path = tmp_path / "sync.lock"
    with SyncLock(path):
        with pytest.raises(AlreadyRunning), SyncLock(path):
            pass
        assert path.exists()
    assert not path.exists()
    with SyncLock(path):
        pass


def test_the_lock_is_released_when_the_sync_fails(tmp_path: Path) -> None:
    path = tmp_path / "sync.lock"
    with pytest.raises(RuntimeError), SyncLock(path):
        raise RuntimeError
    assert not path.exists()


def test_a_lock_left_by_a_crash_is_ignored_after_a_while(tmp_path: Path) -> None:
    path = tmp_path / "sync.lock"
    path.write_text("")
    old = time.time() - 3_600
    os.utime(path, (old, old))
    with SyncLock(path, stale=900):
        assert path.exists()
    assert not path.exists()


def test_a_fresh_lock_is_respected(tmp_path: Path) -> None:
    path = tmp_path / "sync.lock"
    path.write_text("")
    with pytest.raises(AlreadyRunning), SyncLock(path, stale=900):
        pass
    assert path.exists()


def test_settings_from_another_version_still_load(tmp_path: Path) -> None:
    path = tmp_path / "c.json"
    path.write_text(json.dumps({"workbook": "x.xlsx", "sheet": "Hoja", "from_the_future": 1}), encoding="utf-8")
    config = Config.load(path)
    assert (config.workbook, config.sheet, config.last_ok) == ("x.xlsx", "Hoja", "")


def test_status_shows_no_address_and_no_amounts(monkeypatch: pytest.MonkeyPatch, capsys: pytest.CaptureFixture[str]) -> None:
    config = Config("C:/Users/x/Finanzas.xlsx", "Movimientos", url="https://script.google.com/macros/s/abc/exec", last_ok="2026-12-15T09:00:00", failures=2)
    monkeypatch.setattr(main_module.Config, "load", classmethod(lambda cls, path=None: config))
    assert main_module.status() == 0
    out = capsys.readouterr().out
    assert "2026-12-15T09:00:00" in out and "Fallos seguidos: 2" in out and "Finanzas.xlsx" in out
    assert "script.google.com" not in out and "C:/Users" not in out


@pytest.mark.parametrize("text,expected", [("2", 2), ("50", 50), ("0", None), ("51", None), ("-1", None), ("abc", None), ("", None), ("2.5", None)])
def test_archive_years_are_checked(text: str, expected: int | None) -> None:
    assert main_module.parse_years(text) == expected


def test_a_running_sync_makes_the_second_one_exit_quietly(monkeypatch: pytest.MonkeyPatch, tmp_path: Path) -> None:
    config = Config("x.xlsx", "Hoja", url="https://script.google.com/macros/s/abc/exec")
    monkeypatch.setattr(main_module.Config, "load", classmethod(lambda cls, path=None: config))
    monkeypatch.setattr(main_module, "SyncLock", lambda: SyncLock(tmp_path / "sync.lock"))
    monkeypatch.setattr(config, "get_secret", lambda: "s")
    with SyncLock(tmp_path / "sync.lock"):
        assert main_module.run_sync() == 0


# ---- diagnostics ----

from datetime import datetime  # noqa: E402

from piggybank_desktop.diagnostics import age_text, config_problems, status_data  # noqa: E402

NOW = datetime(2026, 12, 24, 12, 0, 0)


@pytest.mark.parametrize(
    ("then", "expected"),
    [
        ("2026-12-24T11:59:40", "hace un momento"),
        ("2026-12-24T11:55:00", "hace 5 min"),
        ("2026-12-24T10:00:00", "hace 2 h"),
        ("2026-12-23T08:00:00", "ayer"),
        ("2026-12-20T12:00:00", "hace 4 días"),
        ("2027-01-01T00:00:00", "ahora"),
        ("", "nunca"),
        ("no es una fecha", "nunca"),
    ],
)
def test_age_text(then: str, expected: str) -> None:
    assert age_text(then, NOW) == expected


def _config(tmp_path: Path, **changes: object) -> Config:
    book = tmp_path / "libro.xlsx"
    book.write_text("")
    values: dict[str, object] = {"workbook": str(book), "sheet": "Movimientos", "header": ["a"]}
    values.update(changes)
    return Config(**values)  # type: ignore[arg-type]


def test_a_good_config_has_no_problems(tmp_path: Path) -> None:
    assert config_problems(_config(tmp_path, url="https://script.google.com/macros/s/AKfycbExample-123/exec", secret="x")) == []


def test_problems_are_named_so_they_can_be_fixed(tmp_path: Path) -> None:
    problems = config_problems(_config(tmp_path, workbook=str(tmp_path / "falta.xlsx"), sheet=" ", first_row=1, url="http://otro.example/exec", header=[]))
    text = " ".join(problems)
    for expected in ("No existe el libro falta.xlsx", "nombre de la hoja", "primera fila", "forma https://script.google.com", "forma https:", "header"):
        assert expected in text


def test_status_json_has_no_secret_nor_address(tmp_path: Path) -> None:
    data = status_data(_config(tmp_path, url="https://script.google.com/macros/s/AKfycbExample-123/exec", secret="SECRETO", last_ok="2026-12-24T11:00:00"), NOW)
    assert data["connected"] is True and data["last_ok_age"] == "hace 1 h" and data["workbook"] == "libro.xlsx"
    assert "SECRETO" not in json.dumps(data) and "script.google.com" not in json.dumps(data)


def test_version_and_doctor_commands(tmp_path: Path, monkeypatch: pytest.MonkeyPatch, capsys: pytest.CaptureFixture[str]) -> None:
    from piggybank_desktop import __version__

    assert __version__.count(".") == 2
    monkeypatch.setattr(Config, "load", classmethod(lambda cls, path=None: _config(tmp_path, header=[])))
    assert main_module.doctor() == 1
    assert "header" in capsys.readouterr().out
    monkeypatch.setattr(Config, "load", classmethod(lambda cls, path=None: _config(tmp_path)))
    assert main_module.doctor() == 0
    assert main_module.status(as_json=True) == 0
    assert json.loads(capsys.readouterr().out.splitlines()[-1])["sheet"] == "Movimientos"


def test_the_weight_bar_of_a_huge_amount_is_capped() -> None:
    from types import SimpleNamespace

    from piggybank_desktop import sync as sync_module

    written: list[object] = []

    class Cell:
        def __init__(self) -> None:
            self.NumberFormatLocal = ""
            self.Value = None

    class Rng:
        def __init__(self) -> None:
            self.Value = None

    class Sheet:
        def Cells(self, *_: int) -> Cell:  # noqa: N802 - COM naming
            return Cell()

        def Range(self, *_: object) -> Rng:  # noqa: N802
            rng = Rng()
            written.append(rng)
            return rng

    change = SimpleNamespace(amount_minor=-100_000_000_00, date="2026-12-24", category="x", type="Gasto", concept="c", internal=False, account="a", uid="u1", note="")
    config = SimpleNamespace(icons={}, labels={})
    sync_module._write(Sheet(), 5, change, config, "dd/mm/yyyy")  # type: ignore[arg-type]
    weight = written[0].Value[0][7]
    assert weight == "▮" * 40
