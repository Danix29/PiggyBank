# Performance and resources

PiggyBank is meant to cost nothing while you are not looking at it. These are the rules and where they are enforced.

## In the background

| Rule | Where |
|---|---|
| No foreground service, no polling, no periodic work | `WorkHints`, on-demand WorkManager (`SyncWorker`, `Alerts`) |
| Nothing heavy in `Application.onCreate()`: everything is `by lazy` | `PiggyApp` |
| The database closes by itself after 2 minutes without use | `setAutoCloseTimeout(2, MINUTES)` |
| The app leaves the screen after the lock timeout | `MainActivity.finish()` |
| Exchange rates are dropped when the system asks for memory | `PiggyApp.onTrimMemory` |

## On screen

- `observeUi` reads each table once and keeps the same list until its content changes (`distinctUntilChanged`); balances and suggestions are memoized.
- `UiState` works out only what a screen asks for: `allTags`, `reviews`, `portfolios`, `unassigned`, `netWorth`... are `by lazy`.
- A month is summed once per state (`summary`), in one pass and without intermediate lists (`summarize`).
- The day of every movement is converted once (`dayOf`) and the text a search can match is folded once (`searchText`): typing in the search box only looks for words.
- Lists are paged (200 rows) and keyed; each row computes its date text once.
- `NumberFormat`, `DateTimeFormatter` and `Regex` objects are created once (thread-local for the ones that are not thread-safe).

## In the APK

- R8 with resource shrinking; `Log.v/d` calls are removed from the release.
- Only Spanish and English resources of the libraries are kept (`localeFilters`).

## Guard

`PerformanceBudgetTest` builds 20,000 movements and checks that a search, a sort and a month summary stay cheap and give the same result as the plain way. The time bounds are generous: they catch a return to quadratic behaviour, not a slower phone.
