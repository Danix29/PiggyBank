"""A Windows notice for a problem that does not go away by itself."""

from __future__ import annotations

import logging
import os
import subprocess

log = logging.getLogger("piggybank")

FAILURES_BEFORE_NOTICE = 3
_APP = "{1AC14E77-02E7-4E5D-B744-2EB1AE5198B7}\\WindowsPowerShell\\v1.0\\powershell.exe"


def should_notify(failures: int) -> bool:
    """Only at the third failure in a row: a closed laptop or no network is not worth a notice, and it is not repeated every time."""
    return failures == FAILURES_BEFORE_NOTICE


# The script is a constant: title and text reach PowerShell only through the environment, so no quote or
# character of theirs can ever become part of the code.
_SCRIPT = (
    "[Windows.UI.Notifications.ToastNotificationManager, Windows.UI.Notifications, ContentType = WindowsRuntime] | Out-Null;"
    "$title = [System.Security.SecurityElement]::Escape($env:PIGGY_TITLE);"
    "$text = [System.Security.SecurityElement]::Escape($env:PIGGY_TEXT);"
    "$x = New-Object Windows.Data.Xml.Dom.XmlDocument;"
    "$x.LoadXml(('<toast><visual><binding template=\"ToastText02\"><text id=\"1\">{0}</text><text id=\"2\">{1}</text></binding></visual></toast>' -f $title, $text));"
    f"[Windows.UI.Notifications.ToastNotificationManager]::CreateToastNotifier('{_APP}').Show([Windows.UI.Notifications.ToastNotification]::new($x))"
)


def toast(title: str, text: str) -> None:
    env = {**os.environ, "PIGGY_TITLE": title, "PIGGY_TEXT": text}
    try:
        subprocess.run(["powershell", "-NoProfile", "-NonInteractive", "-Command", _SCRIPT], timeout=20, check=False, capture_output=True, env=env)
    except (OSError, subprocess.SubprocessError) as error:
        log.warning("No se ha podido mostrar el aviso: %s", type(error).__name__)
