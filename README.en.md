<div align="center">

[![Español](https://img.shields.io/badge/Idioma-Espa%C3%B1ol-161616?style=flat-square)](README.md) [![English](https://img.shields.io/badge/Language-English-FF9EB0?style=flat-square&labelColor=0D0D0D)](README.en.md)

</div>

<div align="center">

<img src="docs/images/hero-banner.png" alt="PiggyBank — Personal finance on autopilot, 100% local and zero bank credentials" width="100%" />

<br /><br />

<a href="https://github.com/Danix29/PiggyBank/releases/latest">
  <img src="https://img.shields.io/github/v/release/Danix29/PiggyBank?style=for-the-badge&color=FF9EB0&labelColor=0D0D0D&label=Release" alt="Latest release" />
</a>
<a href="https://github.com/Danix29/PiggyBank/actions/workflows/ci.yml">
  <img src="https://img.shields.io/github/actions/workflow/status/Danix29/PiggyBank/ci.yml?branch=main&style=for-the-badge&label=CI&labelColor=0D0D0D" alt="CI status" />
</a>
<img src="https://img.shields.io/badge/Android-12%2B%20(API%2031)-3987E5?style=for-the-badge&labelColor=0D0D0D&logo=android&logoColor=white" alt="Android 12+" />
<img src="https://img.shields.io/badge/Kotlin-Compose%20%2B%20Room-9887EF?style=for-the-badge&labelColor=0D0D0D&logo=kotlin&logoColor=white" alt="Kotlin, Jetpack Compose and Room" />
<img src="https://img.shields.io/badge/Privacy-100%25%20local-0AAC23?style=for-the-badge&labelColor=0D0D0D" alt="100% local" />
<img src="https://img.shields.io/badge/Theme-AMOLED%20Black-FF9EB0?style=for-the-badge&labelColor=0D0D0D" alt="AMOLED black theme" />
<a href="LICENSE"><img src="https://img.shields.io/badge/License-MIT-0AAC23?style=for-the-badge&labelColor=0D0D0D" alt="License MIT" /></a>

<br /><br />

[**Why PiggyBank**](#why-piggybank) · [**Visual Demo**](#visual-demo) · [**Features**](#key-features) · [**Battery & RAM**](#background-efficiency) · [**Architecture**](#architecture) · [**Install**](#installation) · [**Privacy**](#privacy--security) · [**Docs**](#governance--technical-docs)

<br />

<a href="https://github.com/Danix29/PiggyBank/releases/latest">
  <img src="https://img.shields.io/badge/Download%20Signed%20APK-Latest%20Release-FF9EB0?style=for-the-badge&labelColor=1C1C1C&logo=github&logoColor=white" alt="Download latest signed APK" />
</a>

</div>

---

## Why PiggyBank?

Most personal finance apps force you into three bad trade-offs: **handing bank credentials** to a third-party aggregator, **paying a subscription** to view your own data on someone else's cloud, or **typing every coffee manually** into a spreadsheet. **PiggyBank** solves it differently:

- **No bank logins or expiring PSD2 tokens:** reads the payment notifications already arriving on your phone from your banks and wallets.
- **No double counting:** if you tap with Google Wallet or Samsung Wallet and your bank notifies 5 seconds later, both merge into one transaction—while two consecutive identical coffees stay separate.
- **No third-party servers:** your ledger lives solely on your device (and optionally syncs to *your own* private Google Sheet and Windows Excel workbook).
- **Built for battery & RAM:** zero polling and minimal background footprint.
- **Accessible by design:** pure **AMOLED `#000000`**, light and auto modes, plus a **colorblind-safe blue/coral** chart palette.

| Feature | PiggyBank | Aggregator apps | Manual Excel |
| :--- | :---: | :---: | :---: |
| Bank credentials required | ❌ Never | ⚠️ Yes (or PSD2 token) | ❌ Never |
| Data on third-party servers | ❌ Never (100% local) | ⚠️ Yes | ❌ Never |
| Real-time automatic logging | ✅ Via notifications | ⚠️ Hours/days delayed | ❌ Manual |
| Reversible wallet + bank merge | ✅ 1-to-1 & undoable | ❌ N/A | ❌ N/A |
| PDF, CSV & `.xlsx` statements | ✅ Parsed on-device | ⚠️ Limited | ⚠️ Manual import |
| Investment tracking | ✅ Funds, ETFs, crypto & plans | ⚠️ Partial / paid | ⚠️ Manual formulas |
| Subscriptions or ads | ❌ Zero | ⚠️ Freemium / ads | ❌ Zero |

> [!IMPORTANT]
> PiggyBank **never connects to your banks**, **never asks for passwords**, and **runs no backend server**. Parsing, statement ingestion, encrypted backups, and merchant categorization execute entirely on your phone.

---

## Visual demo

> *Sample screenshots use **synthetic data only** (no real accounts or transactions).*

### 1. Home & History — frictionless daily tracking

<p align="center">
  <img src="docs/images/demo-home-and-history.png" alt="PiggyBank Home and History screens in AMOLED black" width="100%" />
</p>

<details>
<summary><b>🔎 Explore what Home &amp; History show</b></summary>
<br />

- **Home (left):** monthly net balance with one-tap **discreet mode** (`•••• €`), daily safe-to-spend budget, **Total Net Worth** card (cash + investments), customizable dashboard sections, duplicate review queue, and Monday weekly summary (no push spam).
- **History (right):** instant search by concept, category, account, note, amount, or date range; combinable filter chips (**Expenses**, **Income**, **To review**, **Tags**, accounts); swipe-to-delete (with *Undo*) or categorize; multi-select; and FAB `+` for manual entries, transfers, or encrypted receipt photos.

</details>

### 2. Investments & Analysis — net worth and trends at a glance

<p align="center">
  <img src="docs/images/demo-investments-and-analysis.png" alt="PiggyBank Investments and Analysis screens in AMOLED black" width="100%" />
</p>

<details>
<summary><b>🔎 Explore what Investments &amp; Analysis show</b></summary>
<br />

- **Investments (left):** total portfolio value, absolute/percentage P&amp;L, net-worth curve, multi-portfolio grouping (index funds by ISIN, ETFs/stocks, crypto, pension plans), auto-estimated shares (editable to exact broker figures), dividends, realized gains, target allocation, and foreground-only public quotes (Yahoo Finance, Financial Times, CoinGecko, Stooq).
- **Analysis (right):** 6/12-month income vs. expense bars, cumulative spending pace vs. prior month, end-of-month forecast including upcoming bills, annual summary, net daily calendar, outlier detection, savings rate, and **monthly PDF report export**.

</details>

### 3. Planning & Settings — useful alerts, AMOLED black & full control

<p align="center">
  <img src="docs/images/demo-planning-and-security.png" alt="PiggyBank Planning and Settings screens in AMOLED black" width="100%" />
</p>

<details>
<summary><b>🔎 Explore what Planning &amp; Settings show</b></summary>
<br />

- **Plan (left):** recurring bills &amp; income (weekly to annual), amber alerts for low balance before upcoming charges or subscription price hikes, savings goals, emergency fund runway, debts, shared expenses, travel mode, and monthly budgets with optional rollover.
- **Settings (right):** 3-way theme picker (**Light · Auto · AMOLED Black**), master listener toggle plus **per-bank/wallet toggles**, biometric lock (`FLAG_SECURE`), auto-lock timer, discreet mode, amount-free lockscreen notifications, **encrypted `.piggybank` backups**, and **optional QR-paired Google Sheets / Excel sync**.

</details>

---

## Key features

- **Automatic capture (14 banks & wallets):** B100, Santander, Revolut, Trade Republic, MyInvestor, BBVA, CaixaBank, ING, Openbank, N26, Wise, PayPal, Google Wallet, and Samsung Wallet—strictly package-filtered before inspecting notification payloads.
- **Smart rules & encrypted receipts:** custom categories/subcategories, auto-learned merchant rules, splits, tags, and receipt photos encrypted with AES-GCM via `AndroidKeyStore`.
- **On-device statement importer:** PDF (`pdfbox-android` with 2 MB RAM cache), CSV (UTF-8 / Windows-1252), and lightweight pure-Kotlin `.xlsx` reader with preview, IBAN detection, ISIN share parsing, and batch undo.
- **Encrypted backups & localization:** PBKDF2-HMAC-SHA256 (210k iterations) + AES-256-GCM `.piggybank` backups with AAD header authentication, automatic local folder rotation (last 4), Spanish UI and English resources (`values-en/strings.xml`).
- **Post-quantum where there are public keys:** optional hybrid recovery key (X25519 + ML-KEM-768), so the phone keeps no backup password, and ML-DSA-65 signed updates. Design and limits (in Spanish): [`docs/cifrado-en-reposo.md`](docs/cifrado-en-reposo.md).

---

## Background efficiency

Because `NoticeListener` stays registered for instant payment capture, every layer minimizes idle RAM and battery:

| Technique | Real impact |
| :--- | :--- |
| `disabled_filter_types="ongoing"` | Android never wakes PiggyBank for media players, maps, or downloads |
| Package `HashSet` pre-filter | Unrelated notifications are dropped without unpacking `Bundle` extras |
| `WorkHints` cold-start guard | SQLite is **not even opened** if no notices or uploads are pending |
| `setAutoCloseTimeout(2 min)` | Room closes the database and frees SQLite cache after 2 min idle |
| On-demand `WorkManager` + `MainActivity.finish()` | Default startup initializers removed; Compose UI freed once background-locked |
| Foreground-only quotes & Baseline Profile | Market HTTP calls cancel instantly on exit; faster cold start and scrolling |

---

## Architecture

```mermaid
flowchart LR
    subgraph PHONE["Android Phone (100% Local)"]
        NOTIF["Bank & Wallet Notifications"] --> LISTENER["NoticeListener"]
        FILES["PDF / CSV / XLSX Statements"] --> READER["StatementReader"]
        LISTENER --> LEDGER["Ledger + Pure Kotlin core"]
        READER --> LEDGER
        LEDGER --> DB[("Room SQLite")]
        DB --> UI["Jetpack Compose UI (AMOLED)"]
        UI --> QUOTES["QuoteClient (foreground only)"]
        UI --> BACKUP["AES-256-GCM Backup"]
    end

    subgraph MARKET["Public Quotes"]
        YAHOO["Yahoo Finance / FT / CoinGecko / Stooq"]
    end

    subgraph OPTIONAL["Optional Sync"]
        BRIDGE["Google Apps Script (Code.gs)"]
        SHEET[("Private Google Sheet")]
        DESKTOP["Windows PC (piggybank_desktop)"]
        EXCEL[("Local Excel (.xlsx)")]
    end

    QUOTES -- "Symbol / ISIN only" --> YAHOO
    DB -- "Encrypted SyncWorker" --> BRIDGE
    BRIDGE <--> SHEET
    SHEET <--> DESKTOP
    DESKTOP <--> EXCEL
```

---

## Installation

1. Download `piggybank.apk` from the **[latest Release](https://github.com/Danix29/PiggyBank/releases/latest)** and install it (Android 12+ / API 31+).
2. Follow the in-app **Getting Started** card to enable notification access and pick only your banks/wallets.
3. Build or test from source:

```bash
./gradlew :core:test :app:testDebugUnitTest
./gradlew :app:assembleDebug
node --test bridge/code.test.mjs
python -m pytest desktop
```

> [!TIP]
> **Android 13+:** if notification access appears restricted, open *App Info → ⋮ menu → Allow restricted settings* first.

---

## Privacy & security

| Data | Location | Leaves device? |
| :--- | :--- | :---: |
| Raw bank notification text | Room `notice` table (purged after 90 days) | ❌ **Never** |
| Receipt photos | Internal storage encrypted via `AndroidKeyStore` | ❌ **Never** |
| Bridge secret & backup password | Encrypted via `AndroidKeyStore` (AES-256-GCM) | ❌ **Never** |
| Transactions | Local Room DB | Only if you enable your own Sheet |
| Investment quotes | Local cache | Symbol / ISIN only (never shares or €) |

`allowBackup="false"`, `usesCleartextTraffic="false"`, and `FLAG_SECURE` applied before the first rendered frame.

<details>
<summary><b>📚 Governance & technical documentation</b></summary>
<br />

- **Project governance:** [`CHANGELOG.md`](CHANGELOG.md) · [`CONTRIBUTING.md`](CONTRIBUTING.md) · [`CODE_OF_CONDUCT.md`](CODE_OF_CONDUCT.md) · [`SECURITY.md`](SECURITY.md)
- **Technical docs (in Spanish):** [`docs/README.md`](docs/README.md) · [`docs/architecture.md`](docs/architecture.md) · [`docs/cifrado-en-reposo.md`](docs/cifrado-en-reposo.md) · [`docs/performance.md`](docs/performance.md) · [`docs/privacy.md`](docs/privacy.md) · [`docs/accessibility.md`](docs/accessibility.md) · [`docs/faq.md`](docs/faq.md)

</details>

---

<div align="center">

<img src="docs/images/logo.svg" width="44" height="44" alt="PiggyBank" />

Licensed under the **[MIT License](LICENSE)**.

</div>
