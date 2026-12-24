# Troubleshooting

Start with `python -m piggybank_desktop doctor`: it names what would make the next sync fail. `status` shows when it last worked and `status --json` is the same for other tools. Neither prints the address, the secret or any data.

| Symptom | Likely cause | What to do |
|---|---|---|
| `doctor` says the workbook does not exist | the file was moved or renamed | edit `workbook` in `~/.piggybank/desktop.json` |
| `doctor` says the columns are not saved | `header` was never run | `python -m piggybank_desktop header` |
| Sync says "otra sincronización en curso" | a previous run is still working, or died less than 15 minutes ago | wait; after 15 minutes the lock is ignored |
| The Excel is busy | it is open with a dialog or in edit mode | close the dialog and run `sync` again |
| The phone says the sheet is busy | Google lock while another run writes | it retries by itself |
| The phone says the script failed inside | a limit of Google was hit | try later; see the Apps Script executions page |

Everything else is in [faq.md](faq.md). The log is `~/.piggybank/desktop.log` (rotated, no amounts and no texts).
