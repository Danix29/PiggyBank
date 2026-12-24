# PiggyBank

Personal finance tracker for Android that builds your ledger from bank and wallet notifications. No bank credentials and no third-party server.

- **One payment, one entry.** A wallet notification and the bank one for the same purchase are merged. Two identical coffees stay as two. When in doubt it asks, and every merge can be undone.
- **Categories that learn** from your corrections, monthly summary and budgets with alerts.
- **Bank statements** in PDF or CSV, also shared straight from the app of the bank, read on the phone and added to the account you choose without repeating anything.
- **Investments**: funds, ETFs, shares, crypto and pension plans with their value, gain and net worth. Prices are public and only requested while the app is open.
- **Fast to use**: search ignores accents and finds amounts, amount fields calculate (`12,5+3`), select many movements and export them.
- **Charts and calendar**: net per day, income against expenses, spending pace, month forecast and year summary.
- **Recurring payments** with a warning when an account will not have enough balance.
- **Encrypted backup** in a file of your own, protected with a password.
- **True black theme**, fingerprint lock and self-updates from this repository.

The interface is in Spanish. Supported sources: B100, Santander, Revolut, Trade Republic, MyInvestor, Google Wallet and Samsung Wallet.

## How it is built

| Module | Content |
|---|---|
| `core` | Pure Kotlin rules: amounts, notice parsing, deduplication, budgets, recurring payments and investments |
| `app` | Android app: Compose, Room, WorkManager |
| `bridge` | Apps Script behind an optional private Google Sheet |
| `desktop` | Windows tool that copies the sheet into an Excel workbook, always through a verified working copy |

Raw notices are stored before parsing, so a crash never loses a payment. Each movement keeps the parts it was built from, which is what makes merges reversible.

## Build

Needs JDK 17 and the Android SDK.

```
./gradlew :core:test :app:testDebugUnitTest
./gradlew :app:assembleDebug
node --test bridge/code.test.mjs
python -m pytest desktop      # the tests that need Excel are skipped when it is not installed
```

More: [what leaves the phone](docs/privacy.md), [sync](docs/sync.md), [FAQ](docs/faq.md), [architecture](docs/architecture.md), [how to contribute](CONTRIBUTING.md), [security](SECURITY.md), [changelog](CHANGELOG.md), [performance](docs/performance.md), [testing](docs/testing.md), [releasing](docs/release.md), [troubleshooting](docs/troubleshooting.md), [search syntax](docs/search-syntax.md), [desktop tool](docs/desktop.md), [accessibility](docs/accessibility.md), [roadmap](docs/roadmap.md).

## Privacy

Only the apps enabled in Settings are read; any other notification is dropped before looking at its content. Synchronization is optional and sends date, shop, category, amount, account and your own note to your own sheet, never the notification text. Asking for a price sends only the public symbol or ISIN to Yahoo Finance or Financial Times, never units or amounts. Logs never include amounts or shop names. All texts in the tests are synthetic.
