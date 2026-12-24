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
