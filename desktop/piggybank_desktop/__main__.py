"""Usage: python -m piggybank_desktop [--verbose] sync [--dry-run] | status [--json] | doctor | version | prepare | connect <address> | qr | rotate | header | archive [years] | check

Exit codes: 0 well done, 1 something failed (see desktop.log), 2 wrong usage."""

from __future__ import annotations

import hashlib
import logging
import secrets
import sys
from logging.handlers import RotatingFileHandler
from pathlib import Path

import os
import time
from datetime import date, datetime
from urllib.parse import quote

from .bridge import Bridge, BridgeError
from . import __version__
from .config import HOME, Config
from .diagnostics import age_text, config_problems, status_data
from .edits import EditState
from .lock import AlreadyRunning, SyncLock
from .notify import should_notify, toast
from .sync import read_rows, sync
from .workbook import WorkbookBusy, WorkbookDamaged, peek

log = logging.getLogger("piggybank")


def _start_log(verbose: bool = False) -> None:
    HOME.mkdir(exist_ok=True)
    handlers: list[logging.Handler] = [RotatingFileHandler(HOME / "desktop.log", maxBytes=200_000, backupCount=2, encoding="utf-8")]
    if sys.stdout:
        handlers.append(logging.StreamHandler(sys.stdout))
    logging.basicConfig(level=logging.DEBUG if verbose else logging.INFO, format="%(asctime)s %(levelname)s %(message)s", handlers=handlers)


def run_sync(dry_run: bool = False) -> int:
    config = Config.load()
    if not config.url:
        log.info("Sin conectar todavía con la hoja de Google.")
        return 0
    started = time.monotonic()
    try:
        with SyncLock():
            done = sync(config, Bridge(config.url, config.get_secret()), EditState.load(), dry_run)
        if not dry_run:
            config.failures = 0
            config.last_ok = datetime.now().isoformat(timespec="seconds")
            config.save()
    except AlreadyRunning as reason:
        log.info("%s", reason)
        return 0
    except WorkbookBusy as reason:
        log.info("%s", reason)
        return 0
    except (BridgeError, WorkbookDamaged) as error:
        log.error("%s", error)
        if not dry_run:
            config.failures += 1
            config.save()
            if should_notify(config.failures):
                toast("PiggyBank", "El Excel no se actualiza desde hace varias ejecuciones. Mira ~/.piggybank/desktop.log")
        return 1
    if dry_run:
        log.info("Simulación: %(pending)d cambios por escribir, %(investments)d resumen de inversiones, %(edits_sent)d cambios del Excel no enviados.", done)
    else:
        log.info("Añadidos %(added)d, cambiados %(updated)d, borrados %(removed)d.", done)
        log.debug("Sincronización terminada en %.1f s.", time.monotonic() - started)
    return 0


def status(as_json: bool = False) -> int:
    """What the tool knows about itself, with nothing of the data: when it last worked and how it is set."""
    config = Config.load()
    if as_json:
        import json

        print(json.dumps(status_data(config), ensure_ascii=False))
        return 0
    print(f"Conectado: {'sí' if config.url else 'no'}")
    print(f"Última sincronización correcta: {age_text(config.last_ok)}" + (f" ({config.last_ok})" if config.last_ok else ""))
    print(f"Fallos seguidos: {config.failures}")
    print(f"Libro: {Path(config.workbook).name} · hoja {config.sheet} · desde la fila {config.first_row}")
    print(f"Columnas guardadas: {'sí' if config.header else 'no (ejecuta header)'}")
    return 0


def doctor() -> int:
    """Looks for what would make the next sync fail, without running it."""
    problems = config_problems(Config.load())
    for problem in problems:
        print(f"- {problem}")
    print("Todo en orden." if not problems else f"{len(problems)} cosas por arreglar.")
    return 1 if problems else 0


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


def pairing_payload(url: str, secret: str) -> str:
    """What the QR holds. The phone reads it in front of the screen and nothing else sees it."""
    return f"piggybank://pair?u={quote(url, safe='')}&k={secret}"


def qr() -> int:
    """Shows the code to scan from the app. The image stays only in the protected folder and only until Intro is pressed."""
    import segno

    config = Config.load()
    if not config.url or not config.secret:
        print("Ejecuta antes: prepare y connect")
        return 1
    image = HOME / "pairing.png"
    segno.make(pairing_payload(config.url, config.get_secret()), error="m").save(str(image), scale=8, border=4)
    try:
        os.startfile(image)  # noqa: S606 - the picture viewer of the user
        input("Escanéalo con PiggyBank (Ajustes > Sincronización > Escanear QR) y pulsa Intro. ")
    finally:
        image.unlink(missing_ok=True)
    return 0


def rotate() -> int:
    """New secret. The sheet only accepts it once the new script is pasted and published again."""
    config = Config.load()
    config.set_secret(secrets.token_hex(32))
    config.failures = 0
    config.save()
    prepare()
    print("Pega el nuevo script en Apps Script, publica una nueva versión y ejecuta: qr")
    return 0


def header() -> int:
    """Remembers the titles of the columns as they are now."""
    config = Config.load()
    from .sync import UID

    with peek(Path(config.workbook)) as book:
        sheet = book.Worksheets(config.sheet)
        config.header = [str(sheet.Cells(config.first_row - 1, column).Value or "").strip() for column in range(1, UID + 1)]
    config.save()
    print("Columnas guardadas. Si cambian, el Excel no se tocará.")
    return 0


def archive(years: int = 2) -> int:
    """Moves to the Archivo tab of the sheet what is older than [years]."""
    config = Config.load()
    today = date.today()
    before = today.replace(year=today.year - years, day=28 if today.month == 2 and today.day == 29 else today.day)
    moved = Bridge(config.url, config.get_secret()).archive(before.isoformat())
    print(f"Archivados {moved} movimientos anteriores a {before}.")
    return 0


def check() -> int:
    """Compares the sheet with the workbook: number of rows and sum."""
    from .sync import AMOUNT, UID

    config = Config.load()
    remote = Bridge(config.url, config.get_secret()).stats()
    with peek(Path(config.workbook)) as book:
        rows = [r for r in read_rows(book.Worksheets(config.sheet), config.first_row) if r[UID - 1]]
    local = {"rows": len(rows), "sum_minor": sum(round(r[AMOUNT - 1] * 100) for r in rows if isinstance(r[AMOUNT - 1], (int, float)))}
    same = local["rows"] == remote["rows"] and local["sum_minor"] == remote["sum_minor"]
    print("Coincide." if same else f"No coincide: hoja {remote['rows']} filas, Excel {local['rows']}; diferencia de suma {local['sum_minor'] - remote['sum_minor']} céntimos.")
    return 0 if same else 1


def parse_years(text: str) -> int | None:
    """Whole years from 1 to 50, or None."""
    return int(text) if text.isdigit() and 1 <= int(text) <= 50 else None


if __name__ == "__main__":
    arguments = sys.argv[1:]
    verbose = "--verbose" in arguments
    arguments = [a for a in arguments if a != "--verbose"]
    _start_log(verbose)
    try:
        match arguments:
            case ["status"]:
                sys.exit(status())
            case ["status", "--json"]:
                sys.exit(status(as_json=True))
            case ["doctor"]:
                sys.exit(doctor())
            case ["version"]:
                print(__version__)
                sys.exit(0)
            case ["sync"]:
                sys.exit(run_sync())
            case ["sync", "--dry-run"]:
                sys.exit(run_sync(dry_run=True))
            case ["qr"]:
                sys.exit(qr())
            case ["rotate"]:
                sys.exit(rotate())
            case ["header"]:
                sys.exit(header())
            case ["archive"]:
                sys.exit(archive())
            case ["archive", years] if parse_years(years):
                sys.exit(archive(parse_years(years)))
            case ["archive", _]:
                print("Los años van de 1 a 50. Ejemplo: archive 2")
                sys.exit(2)
            case ["check"]:
                sys.exit(check())
            case ["prepare"]:
                sys.exit(prepare())
            case ["connect", address]:
                sys.exit(connect(address.strip()))
            case _:
                print(__doc__)
                sys.exit(2)
    except FileNotFoundError:
        print("Todavía no hay configuración. Ejecuta desktop\\install.ps1.")
        sys.exit(1)
    except Exception as error:  # The log never includes the message: it could quote bank data.
        log.error("Error inesperado: %s", type(error).__name__)
        sys.exit(1)
