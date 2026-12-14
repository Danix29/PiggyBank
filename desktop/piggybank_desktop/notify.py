"""A Windows notice for a problem that does not go away by itself."""

from __future__ import annotations

import logging
import subprocess
from xml.sax.saxutils import escape

log = logging.getLogger("piggybank")

FAILURES_BEFORE_NOTICE = 3
_APP = "{1AC14E77-02E7-4E5D-B744-2EB1AE5198B7}\\WindowsPowerShell\\v1.0\\powershell.exe"


def should_notify(failures: int) -> bool:
    """Only at the third failure in a row: a closed laptop or no network is not worth a notice, and it is not repeated every time."""
    return failures == FAILURES_BEFORE_NOTICE


def toast(title: str, text: str) -> None:
    script = (
        "[Windows.UI.Notifications.ToastNotificationManager, Windows.UI.Notifications, ContentType = WindowsRuntime] | Out-Null;"
        "$x = New-Object Windows.Data.Xml.Dom.XmlDocument;"
        f"$x.LoadXml('<toast><visual><binding template=\"ToastText02\"><text id=\"1\">{escape(title)}</text><text id=\"2\">{escape(text)}</text></binding></visual></toast>');"
        f"[Windows.UI.Notifications.ToastNotificationManager]::CreateToastNotifier('{_APP}').Show([Windows.UI.Notifications.ToastNotification]::new($x))"
    )
    try:
        subprocess.run(["powershell", "-NoProfile", "-NonInteractive", "-Command", script], timeout=20, check=False, capture_output=True)
    except (OSError, subprocess.SubprocessError) as error:
        log.warning("No se ha podido mostrar el aviso: %s", type(error).__name__)
