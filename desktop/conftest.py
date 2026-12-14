"""Puts this folder in the path, so `python -m pytest desktop` works from the root, and skips what needs Excel."""

import winreg

import pytest


def _has_excel() -> bool:
    try:
        winreg.CloseKey(winreg.OpenKey(winreg.HKEY_CLASSES_ROOT, "Excel.Application"))
        return True
    except OSError:
        return False


def pytest_collection_modifyitems(items: list[pytest.Item]) -> None:
    if _has_excel():
        return
    skip = pytest.mark.skip(reason="Necesita Excel")
    for item in items:
        if "book" in getattr(item, "fixturenames", ()):
            item.add_marker(skip)


@pytest.fixture(autouse=True)
def _private_state(tmp_path: pytest.TempPathFactory, monkeypatch: pytest.MonkeyPatch) -> None:
    """The tests never write in the real folder of the user."""
    from piggybank_desktop import edits

    monkeypatch.setattr(edits, "STATE", tmp_path / "excel-state.json")
