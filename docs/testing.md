# Testing

| Suite | Command | What it covers |
|---|---|---|
| Core (pure Kotlin) | `./gradlew :core:test` | parsing, totals, analytics, calculator, search syntax |
| App (Robolectric, Compose) | `./gradlew :app:testDebugUnitTest` | screens, Room, sync, backup, migrations |
| Bridge (Node) | `node --test bridge/code.test.mjs` | `Code.gs` against a fake `SpreadsheetApp` |
| Desktop (pytest) | `~/.piggybank/venv/Scripts/python.exe -m pytest desktop` | sync with a real Excel through COM; needs Excel installed |
| Privacy | `scripts/privacy-check.ps1` | nothing private is tracked by git |

`scripts/check.ps1` runs all of them.

## Conventions

- Tests use made-up shops, names and amounts. Never real data.
- A Compose test that needs a sheet looks for it as a second root; `hasText` is an exact match unless `substring = true`.
- Pass the Gradle tasks explicitly when you count results: reports of tasks that did not run are stale.
- Android lint is not part of the checks: it crashes inside with the current Kotlin.
- `test_backup_is_made_and_only_ten_are_kept` can fail once under load and passes on its own.
