"""Usage: python -m piggybank_desktop sync | prepare | connect <address>"""

from __future__ import annotations

import hashlib
import logging
import secrets
import sys
from logging.handlers import RotatingFileHandler
from pathlib import Path

from .bridge import Bridge, BridgeError
from .config import HOME, Config
from .sync import sync
from .workbook import WorkbookBusy, WorkbookDamaged

log = logging.getLogger("piggybank")


def _start_log() -> None:
    HOME.mkdir(exist_ok=True)
    handlers: list[logging.Handler] = [RotatingFileHandler(HOME / "desktop.log", maxBytes=200_000, backupCount=2, encoding="utf-8")]
    if sys.stdout:
        handlers.append(logging.StreamHandler(sys.stdout))
    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(message)s", handlers=handlers)


def run_sync() -> int:
    config = Config.load()
    if not config.url:
        log.info("Sin conectar todavía con la hoja de Google.")
        return 0
    try:
        done = sync(config, Bridge(config.url, config.get_secret()))
        config.save()
    except WorkbookBusy as reason:
        log.info("%s", reason)
        return 0
    except (BridgeError, WorkbookDamaged) as error:
        log.error("%s", error)
        return 1
    log.info("Añadidos %(added)d, cambiados %(updated)d, borrados %(removed)d.", done)
    return 0


def prepare() -> int:
    """Creates the secret and the script to paste in Google. The script only carries the hash of the secret."""
    config = Config.load()
    if not config.secret:
        config.set_secret(secrets.token_hex(32))
        config.save()
    template = (Path(__file__).parent.parent / "Code.gs").read_text(encoding="utf-8")
    script = HOME / "pegar-en-google.txt"
    script.write_text(
        template.replace("__SECRET_SHA256__", hashlib.sha256(config.get_secret().encode()).hexdigest()), encoding="utf-8",
    )
    print(f"Script preparado en {script}")
    return 0


def connect(url: str) -> int:
    """Saves the address given by Google once it answers with the right secret."""
    config = Config.load()
    if not config.secret:
        print("Ejecuta antes: prepare")
        return 1
    try:
        Bridge(url, config.get_secret()).ping()
    except BridgeError as error:
        print(error)
        return 1
    config.url = url
    config.save()
    print("Conectado.")
    return 0


if __name__ == "__main__":
    _start_log()
    arguments = sys.argv[1:]
    try:
        match arguments:
            case ["sync"]:
                sys.exit(run_sync())
            case ["prepare"]:
                sys.exit(prepare())
            case ["connect", address]:
                sys.exit(connect(address.strip()))
            case _:
                sys.exit(__doc__)
    except Exception as error:  # The log never includes the message: it could quote bank data.
        log.error("Error inesperado: %s", type(error).__name__)
        sys.exit(1)
