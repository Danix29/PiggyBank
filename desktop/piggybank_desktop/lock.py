"""One sync at a time: a manual run and the scheduled one must not write the workbook together."""

from __future__ import annotations

import os
import time
from pathlib import Path

from .config import HOME

LOCK = HOME / "sync.lock"
STALE_SECONDS = 15 * 60


class AlreadyRunning(Exception):
    pass


class SyncLock:
    """File created exclusively. One left behind by a crash is ignored after [stale] seconds."""

    def __init__(self, path: Path | None = None, stale: float = STALE_SECONDS) -> None:
        self._path = path or LOCK
        self._stale = stale
        self._held = False

    def __enter__(self) -> SyncLock:
        self._path.parent.mkdir(parents=True, exist_ok=True)
        for attempt in range(2):
            try:
                descriptor = os.open(self._path, os.O_CREAT | os.O_EXCL | os.O_WRONLY)
            except FileExistsError:
                if attempt == 0 and self._is_stale():
                    self._path.unlink(missing_ok=True)
                    continue
                raise AlreadyRunning("Ya hay otra sincronización en marcha.") from None
            os.close(descriptor)
            self._held = True
            return self
        raise AlreadyRunning("Ya hay otra sincronización en marcha.")

    def _is_stale(self) -> bool:
        try:
            return time.time() - self._path.stat().st_mtime > self._stale
        except FileNotFoundError:
            return True

    def __exit__(self, *_exc: object) -> None:
        if self._held:
            self._path.unlink(missing_ok=True)
            self._held = False
