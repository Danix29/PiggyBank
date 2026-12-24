# Changelog

## Unreleased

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

## 1.16.0

Phases 6 and 7 of the roadmap: analysis, reports, statements, automatic backup, two-way Excel sync, customizable home.
