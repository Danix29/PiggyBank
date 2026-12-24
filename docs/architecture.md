# Architecture

```mermaid
flowchart LR
    N[Bank and wallet notices] --> L[NoticeListener]
    S[Statements PDF / CSV / XLSX] --> I[StatementImport]
    U[Typed by the user] --> E[Editors]
    L --> P[core: parse, merge, categorize]
    I --> P
    E --> D
    P --> D[(Room database)]
    D --> UI[Compose screens]
    D -- optional, own sheet --> B[bridge/Code.gs in Google Sheets]
    B <--> W[desktop tool] --> X[(Excel workbook)]
    D --> K[Encrypted backup file]
```

## Modules

| Module | Responsibility | Depends on |
|---|---|---|
| `core` | Rules with no Android: amounts, parsing, deduplication, budgets, analytics, statements | nothing |
| `app` | Screens, database, notification listener, sync worker | `core` |
| `bridge` | Apps Script that stores the movements in one private sheet | nothing |
| `desktop` | Copies the sheet into the workbook through a verified working copy | `bridge` protocol |

## Decisions that shape the code

- **Raw notices are stored before parsing**, so a crash never loses a payment.
- **Each movement keeps its parts**, which is why a merge can be undone.
- **Money is an integer in the smallest unit**, never a float.
- **Zero cost in the background.** WorkManager runs on demand only; the lock timeout closes the activity; nothing polls.
- **Sync is last-writer-wins by change time**, and the workbook never overwrites a newer change made on the phone.
- **Everything the bridge receives is checked** (shape, sizes, hash of the secret) and written as text, never as a formula.
