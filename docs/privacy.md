# What leaves the phone

Nothing, unless you turn something on. This is every case.

| Feature | What is sent | To whom | Never sent |
|---|---|---|---|
| Reading notices | nothing (stays on the phone) | nobody | the text of the notice leaves no copy outside the app |
| Sync (optional) | date, shop, category, amount, account, own note | your own private Google Sheet, with a secret only you hold | the text of the notice |
| Prices of investments | a public symbol or ISIN | Yahoo Finance or Financial Times | units, amounts, accounts |
| Updates | the request for the latest release | GitHub, this repository | any data of yours |
| Backup | nothing: a file you choose, encrypted with your password | wherever you put it | — |
| Automatic backup | the same file, in the folder you chose, only when the app is open | that folder | — |

## On the phone

- Only the apps enabled in Settings are read. Any other notification is dropped before its content is looked at.
- Logs hold class names and counters, never an amount, a concept, an account, a note or the text of a notice.
- The lock hides the app in the recent list. Screenshots are allowed; on Android 14 and later the app warns that they hold sensitive information (on Android 12, which cannot tell the two apart, the lock blocks them). Discreet mode hides every amount on screen.
- Alerts can be set to carry no amounts at all.
- The pairing secret and the backup password are kept encrypted with a key of the Android Keystore.

## On the PC

The desktop tool keeps its settings in `~/.piggybank`, readable only by your user and the system. The secret is encrypted for your Windows
account. The log never quotes bank data. The workbook is always changed through a verified copy, with backups.

## In this repository

No real data: tests use invented shops and amounts, and `scripts/privacy-check.ps1` fails the build if keys, workbooks, addresses of a
sheet or pairing codes are tracked.
