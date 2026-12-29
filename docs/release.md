# Releasing

1. Be on `main`, up to date with `origin/main`, with a clean tree.
2. Move `## Unreleased` of `CHANGELOG.md` under the new version.
3. Raise `version.properties` (`code` always grows; `name` is the visible version).
4. Run `scripts/check.ps1`.
5. `scripts/release.ps1` signs the manifest with ML-DSA-65 (seed in `~/.piggybank/ota-mldsa65.seed`), builds the signed APK, publishes the release with the notes of the changelog and the SHA-256 the app checks before installing.

The signing key and `signing.properties` live outside the repository (`~/.piggybank`). Every release reaches every installed phone: a Room migration must keep the data, and all the schema changes of a phase go in **one** migration (update `app/schemas/`).

If `bridge/Code.gs` changed, paste it again in Apps Script (`python -m piggybank_desktop prepare` fills the hash) and publish a **new version** of the same deployment. `ping` answers the script version, so a stale one is detected.
