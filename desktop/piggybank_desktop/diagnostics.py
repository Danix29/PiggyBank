"""What the tool can say about itself without touching the workbook or the sheet. Nothing here reads data of the user."""

from __future__ import annotations

import re
from datetime import datetime
from pathlib import Path

from .config import Config

BRIDGE_URL = re.compile(r"https://script\.google\.com/macros/s/[\w-]+/exec")


def age_text(iso: str, now: datetime | None = None) -> str:
    """'hace 5 min', 'hace 2 h', 'ayer', 'hace 4 días'; 'nunca' when there is no date or it cannot be read."""
    try:
        then = datetime.fromisoformat(iso)
    except ValueError:
        return "nunca"
    seconds = int(((now or datetime.now()) - then).total_seconds())
    if seconds < 0:
        return "ahora"
    if seconds < 60:
        return "hace un momento"
    if seconds < 3_600:
        return f"hace {seconds // 60} min"
    if seconds < 86_400:
        return f"hace {seconds // 3_600} h"
    if seconds < 2 * 86_400:
        return "ayer"
    return f"hace {seconds // 86_400} días"


def config_problems(config: Config) -> list[str]:
    """Everything that would make a sync fail before it starts, in words the user can act on."""
    problems: list[str] = []
    if not config.workbook:
        problems.append("No hay libro de Excel configurado.")
    elif not Path(config.workbook).is_file():
        problems.append(f"No existe el libro {Path(config.workbook).name}.")
    if not config.sheet.strip():
        problems.append("Falta el nombre de la hoja.")
    if config.first_row < 2:
        problems.append("La primera fila de datos debe ser la 2 o posterior: encima va la cabecera.")
    if config.url and not BRIDGE_URL.fullmatch(config.url):
        problems.append("La dirección de Google no tiene la forma https://script.google.com/macros/s/…/exec.")
    if config.url and not config.secret:
        problems.append("Hay dirección pero no clave: ejecuta prepare.")
    if not config.header:
        problems.append("Las columnas no están guardadas: ejecuta header.")
    return problems


def status_data(config: Config, now: datetime | None = None) -> dict[str, object]:
    """For `status --json`: the same as the text, with no secret, no address and no names of people."""
    return {
        "connected": bool(config.url),
        "last_ok": config.last_ok or None,
        "last_ok_age": age_text(config.last_ok, now) if config.last_ok else None,
        "failures": config.failures,
        "workbook": Path(config.workbook).name,
        "sheet": config.sheet,
        "first_row": config.first_row,
        "header_saved": bool(config.header),
    }
