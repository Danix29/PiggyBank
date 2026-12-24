# 1. Everything stays on the devices

**Decision.** The data lives in the phone's database, the sheet of the user and their workbook. There is no server of ours and no third-party analytics. The only requests that leave the phone are public prices (symbol or ISIN) and the check for updates.

**Why.** It is financial data of a person and their family. A service would be a cost, a target and a promise to keep.

**Consequences.** Sync is a Google Apps Script the user owns; the secret travels once, by QR, in front of the screen; there is no account recovery besides a backup file.
