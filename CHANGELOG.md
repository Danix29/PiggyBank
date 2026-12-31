# Changelog

## 1.17.3

No database changes: no migration.

- A Bizum can be linked to the expense it pays part of, from either side: only your share counts as spent, and it no longer counts as income. The balance does not change.
- Shop refunds are paired with their purchase on their own, also the ones read from a statement, and each side says who the other is.
- The history lists days closed, each with its own tone and fading into the color of its net.
- Analysis picks accounts from one sliding line, with all and none; the month calendar is redrawn.
- The export buttons no longer stretch into a tall empty box.
- Movements saved before 1.17.1 with your own account number as their concept are renamed when the app opens.

## 1.17.2

No database changes: no migration.

- Screenshots are allowed; on Android 14 and later a notice reminds you that they hold sensitive information. With the lock on, the recent apps list still shows no content.
- Easier to read: each section sits in its own card with a clearer title, days are marked apart in the history, and the month totals stand on their own.

## 1.17.1

No database changes: no migration.

- Importing a statement no longer duplicates card payments the bank charges days later: the value date is used too.
- Copies left by earlier imports are offered for review when the statement is imported again.
- Rows added without copying the statement balance now move the balance when they are newer than it.
- A transfer notice no longer takes your own account number as its concept, and a payment with no concept takes the one of the statement.

## 1.17.0

No database changes: no migration.

- Fixes from the review: a notice that fails no longer blocks the ones behind it; a runaway reading template gives up instead of freezing the listener; a downloaded update that the system cleared is fetched again; an unreadable answer from the sheet no longer fails the whole sync; the weight bar of the workbook is capped.

- Search ignores accents, finds amounts and accepts words in any order; day titles say "Hoy" and "Ayer" with the day's total.
- Amount fields accept operations (`12,5+3`, `9,99*3`); more currencies; negative amounts in brackets.
- Home shows the savings rate, the pace of the month and what was spent today; payments say when they are due.
- Screen readers get a sentence for each movement and progress bars report their value.
- Desktop tool: one sync at a time, `status` command, `--verbose`, settings from other versions still load.
- Bridge: version in `ping`, control characters replaced, formulas and oversized bodies refused.

- Search in the settings knows the words people use ("excel", "contraseña"), says when nothing matches and has a clear button.
- History: select all, total of the selection, CSV of the selection, tags in the rows, haptic feedback on long press, custom actions for screen readers.
- Editor: operation keys with a live result, "save and add another", hints in the amount and date fields, limits for the concept.
- Analysis: "El mes en cifras" (daily average, busiest day, days without spending, five largest expenses) and a way back to this month.
- CSV export is right for currencies without cents and has a currency column. Alerts that carry amounts show them in discreet mode.
- A busy or failing script is told apart in the sync status.
- Tooling: `release.ps1` checks branch, origin and `gh` and uses these notes; `install.ps1 -Uninstall`; privacy check covers more files and patterns; docs on privacy, sync and FAQ.

- Performance: a month is summed in one pass and once per state; searches use an index folded once; the day of each movement is converted once; derived figures of the state are lazy; formats and regexes are created once; release strips verbose logs and unused library languages. `PerformanceBudgetTest` guards it with 20,000 movements.
- Search syntax: `"exact phrase"`, `-word` to leave out, `>50` and `<5` for amounts.
- Calculator: parentheses, unary minus and percentages (`200-10%`, `80*25%`).
- Dates in words: "anteayer", "hace 3 días", "lunes", "15 dic", "15 de diciembre de 2025". Amounts with a space or an apostrophe for thousands ("1 234,56 €", "1'234.50 CHF").
- Analysis: "Cómo gastas" (streak without spending, longest run, average and median purchase, weekend share, months saving, best and worst month, rounding savings). Home: days without spending and days to the usual payday.
- Core helpers: `splitEvenly`, `savingsAfter`, `monthsToTarget`, `inflationAdjusted`, `isValidIban`, `maskIban`, `ago`, `plural`.
- Desktop tool: `doctor`, `version`, `status --json`, last success as "hace 2 h", clear message when there is no configuration.
- Docs: performance, testing, release, troubleshooting, search syntax, desktop tool, accessibility, glossary, roadmap and three decision records. `scripts/check.ps1` runs every suite; `scripts/size-report.ps1` prints the APK size.

## 1.16.0

Phases 6 and 7 of the roadmap: analysis, reports, statements, automatic backup, two-way Excel sync, customizable home.
