## What changes and why

## Checklist
- [ ] `./gradlew :core:test :app:testDebugUnitTest`, `node --test bridge/code.test.mjs` and `python -m pytest desktop` pass
- [ ] Tests for the new behaviour, edge cases included
- [ ] No real data, names, ISINs or amounts in code, tests or examples (`scripts/privacy-check.ps1`)
- [ ] Nothing is logged that could hold an amount, a concept, an account or a note
- [ ] No new work in the background: no polling, no foreground service, no periodic work
- [ ] Schema changes are in a single Room migration with its `app/schemas` file
