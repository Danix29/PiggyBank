# Sync with a Google Sheet and Excel

Optional. The phone sends each change to a private sheet that only you can write to; a Windows tool copies the sheet into your workbook.

```mermaid
sequenceDiagram
    participant P as Phone
    participant S as Sheet (Code.gs)
    participant W as PC tool
    participant X as Excel
    P->>S: push changes (secret + data)
    W->>S: pull changes since last time
    W->>X: write through a verified copy
    X-->>W: edits of category or note
    W->>S: edits
    P->>S: pull edits (applied unless the phone has a newer change)
```

## Set up

1. On the PC: `desktop\install.ps1` (add `-OnACOnly` to skip batteries), then `python -m piggybank_desktop prepare`.
2. Paste `~/.piggybank/pegar-en-google.txt` into Apps Script, publish it as a web app (access: anyone) and copy its address.
3. `python -m piggybank_desktop connect <address>`, then `header` to remember the columns of your workbook.
4. `python -m piggybank_desktop qr` and scan it from Settings → Sync.

## Commands

| Command | Does |
|---|---|
| `sync [--dry-run]` | Copies what is new; with `--dry-run` only says what it would do |
| `status` | When it last worked and how it is set, without any data |
| `check` | Compares rows and sum of the sheet with the workbook |
| `archive [years]` | Moves old rows to the Archivo tab |
| `rotate` / `qr` | New secret / the code to pair a phone |
| `--verbose` | More detail in the log (before the command) |

Only one sync runs at a time. `install.ps1 -Uninstall` removes the schedule and the code and leaves your settings.

## When something fails

See [the FAQ](faq.md).
