# Contributing

## Before a change

1. `git fetch` first: the repository is also edited from other tools.
2. Branches: `feature/…`, `fix/…`, `chore/…`.
3. Commits in the form `type: short description` (`feat`, `fix`, `refactor`, `docs`, `test`, `chore`), in Spanish like the history.

## Rules that are not negotiable

- **Privacy.** No real data in the repository: tests and examples use invented names, amounts and ISINs. Run `scripts/privacy-check.ps1`.
- **Logs.** Never write an amount, a concept, an account, a note, units or the text of a notice. Class names and counters only.
- **Nothing in the background.** No polling, no foreground service, no periodic work. Features run while the app is open or on the hooks that already exist.
- **One migration per change of schema**, with its file in `app/schemas`, and a test in `MigrationTest`.
- **Tests with the code**, edge cases included. All suites must pass:
  `./gradlew :core:test :app:testDebugUnitTest`, `node --test bridge/code.test.mjs`, `python -m pytest desktop`.

## Releases

`scripts/release.ps1` tests, signs, verifies and publishes. The signing key lives outside the repository.
