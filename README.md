# PiggyBank

Personal finance tracker for Android that builds your ledger from bank and wallet notifications. No bank credentials and no third-party server.

- **One payment, one entry.** A wallet notification and the bank one for the same purchase are merged. Two identical coffees stay as two. When in doubt it asks, and every merge can be undone.
- **Categories that learn** from your corrections, monthly summary and budgets with alerts.
- **Bank statements** in PDF or CSV, read on the phone and added to the account you choose without repeating anything.
- **Charts and calendar**: net per day, income against expenses and spending pace.
- **Recurring payments** with a warning when an account will not have enough balance.
- **True black theme**, fingerprint lock and self-updates from this repository.

The interface is in Spanish. Supported sources: B100, Santander, Revolut, Trade Republic, MyInvestor, Google Wallet and Samsung Wallet.

## How it is built

| Module | Content |
|---|---|
| `core` | Pure Kotlin rules: amounts, notice parsing, deduplication, budgets and recurring payments |
| `app` | Android app: Compose, Room, WorkManager |
| `bridge` | Apps Script behind an optional private Google Sheet |
| `desktop` | Windows tool that copies the sheet into an Excel workbook, always through a verified working copy |

Raw notices are stored before parsing, so a crash never loses a payment. Each movement keeps the parts it was built from, which is what makes merges reversible.

## Build

Needs JDK 17 and the Android SDK.

```
./gradlew :core:test :app:testDebugUnitTest
./gradlew :app:assembleDebug
```

## Privacy

Only the apps enabled in Settings are read; any other notification is dropped before looking at its content. Synchronization is optional and sends date, shop, category, amount and account to your own sheet, never the notification text. Logs never include amounts or shop names. All texts in the tests are synthetic.
