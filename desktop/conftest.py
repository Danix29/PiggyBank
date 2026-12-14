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
