<p align="center"><a href="README.md">🇪🇸 Español</a> · 🇬🇧 <b>English</b></p>

<div align="center">

<img src="docs/images/hero-banner.png" alt="PiggyBank — Personal finance on autopilot, 100% local with zero bank credentials" width="100%" />

<br /><br />

<a href="https://github.com/Danix29/PiggyBank/releases/latest">
  <img src="https://img.shields.io/github/v/release/Danix29/PiggyBank?style=for-the-badge&color=FF9EB0&labelColor=0D0D0D&label=Release" alt="Latest release" />
</a>
<a href="https://github.com/Danix29/PiggyBank/actions/workflows/ci.yml">
  <img src="https://img.shields.io/github/actions/workflow/status/Danix29/PiggyBank/ci.yml?branch=main&style=for-the-badge&label=CI&labelColor=0D0D0D" alt="CI status" />
</a>
<img src="https://img.shields.io/badge/Android-12%2B%20(API%2031)-3987E5?style=for-the-badge&labelColor=0D0D0D&logo=android&logoColor=white" alt="Android 12+" />
<img src="https://img.shields.io/badge/Kotlin-Compose%20%2B%20Room-9887EF?style=for-the-badge&labelColor=0D0D0D&logo=kotlin&logoColor=white" alt="Kotlin Compose + Room" />
<img src="https://img.shields.io/badge/Privacy-100%25_local-0AAC23?style=for-the-badge&labelColor=0D0D0D" alt="100% local" />
<a href="LICENSE"><img src="https://img.shields.io/badge/License-MIT-0AAC23?style=for-the-badge&labelColor=0D0D0D" alt="License MIT" /></a>

<br /><br />

<a href="https://github.com/Danix29/PiggyBank/releases/latest">
  <img src="https://img.shields.io/badge/Download_APK-Latest_Release-FF9EB0?style=for-the-badge&labelColor=1C1C1C&logo=github&logoColor=white" alt="Download APK" />
</a>

</div>

---

## Why PiggyBank?

Most personal finance apps ask for **open-banking credentials**, send every receipt to third-party servers, or lock basic budgeting behind subscriptions. **PiggyBank takes the opposite approach:**

- **Zero bank credentials:** it builds your ledger locally by reading your incoming bank payment notifications on-device — never logging into your bank.
- **Zero double counting:** deterministic deduplication prevents duplicate entries across cards, wallets (Google Wallet), and bank notifications.
- **100% local & private:** your financial history stays strictly on your phone (and optionally synced to *your own* private Google Sheet via the lightweight Apps Script bridge).
- **Minimal battery & RAM:** event-driven notification parsing with no heavy polling loops.

---

## Visual demo

### 1. Home & History — frictionless daily tracking
<img src="docs/images/demo-home-and-history.png" alt="Home and History screens" width="100%" />

### 2. Investments & Analysis — net worth and trends at a glance
<img src="docs/images/demo-investments-and-analysis.png" alt="Investments and Analysis screens" width="100%" />

### 3. Planning & Settings — useful alerts, AMOLED black theme & full control
<img src="docs/images/demo-planning-and-security.png" alt="Planning and Security screens" width="100%" />

---

## Features

- **Automatic expense ingestion** from Android bank notifications (configurable filters & rules).
- **Smart deduplication** so paying with Google Wallet + receiving a bank SMS/push never logs twice.
- **Categories, budgets, recurring bills & savings goals.**
- **Investments & net-worth tracking** with historical charts.
- **Biometric app lock** (`FLAG_SECURE`), configurable auto-lock, **discreet mode** (one-tap balance masking), and amount-free lockscreen notifications.
- **Optional encrypted export & Google Sheets bridge** (`bridge/`) controlled entirely by you.

---

## Architecture

```mermaid
flowchart LR
    Notif["Bank & Wallet Notifications"] --> Listener["NotificationListenerService"]
    Listener --> Parser["Parser & Deduplication Engine"]
    Parser --> Room[("Encrypted / Local Room DB")]
    Room --> UI["Jetpack Compose UI (AMOLED Theme)"]
    Room -. optional .-> Bridge["Your private Google Sheet (bridge/)"]
```

- **Tech stack:** Kotlin, Jetpack Compose, Material 3, Room, SQLite, Coroutines/Flow, BiometricPrompt.
- **Repository governance:** includes [`CHANGELOG.md`](CHANGELOG.md), [`CONTRIBUTING.md`](CONTRIBUTING.md), [`CODE_OF_CONDUCT.md`](CODE_OF_CONDUCT.md), and [`SECURITY.md`](SECURITY.md).
- **Detailed docs (in Spanish):** [`docs/README.md`](docs/README.md) · [`docs/cifrado-en-reposo.md`](docs/cifrado-en-reposo.md).

---

## Installation

1. Download `piggybank.apk` from the [**latest Release**](https://github.com/Danix29/PiggyBank/releases/latest) and install it (Android 12+ / API 31+).
2. Grant notification access if you want automatic ledger capture (or use it manually).
3. Build from source with `./gradlew test assembleDebug`.

---

## License

Licensed under the [MIT License](LICENSE).
