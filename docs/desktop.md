# Desktop tool

`python -m piggybank_desktop <command>` (from `desktop/`, with the virtual environment `desktop/install.ps1` creates).

| Command | What it does |
|---|---|
| `sync [--dry-run]` | writes what the phone sent into the workbook; `--dry-run` only counts |
| `status [--json]` | when it last worked and how it is set; nothing private |
| `doctor` | lists what would make the next sync fail; exit code 1 if any |
| `version` | the version of the tool |
| `prepare` / `connect <address>` / `qr` / `rotate` | pairing with the Google sheet and the phone |
| `header` | remembers the titles of the columns; a sheet whose header changed is never touched |
| `archive [years]` | moves old movements to the `Archivo` tab (1 to 50 years, 2 by default) |
| `check` | compares rows and sum between the sheet and the workbook |

`--verbose` before the command also logs timings. Exit codes: 0 well done, 1 something failed, 2 wrong usage.
