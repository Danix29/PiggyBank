# Search syntax

The box in the history understands more than words. Accents and case never matter, and the order of the words does not either.

| You type | It finds |
|---|---|
| `cafe ana` | movements that contain both words anywhere: concept, note, category, account, tags, amount |
| `"bar de la esquina"` | that exact phrase |
| `cafe -leche` | `cafe` but not the ones with `leche` (the minus must touch a letter: `-12,50` is just text) |
| `>50` | amounts of 50 € or more, income or expense |
| `<5` | amounts of 5 € or less |
| `cena >60 <100` | all of them together |
| `12,50` or `12.50` | movements of that amount |

The amount limits use the absolute value, so `>50` also finds a payment of -80 €.
