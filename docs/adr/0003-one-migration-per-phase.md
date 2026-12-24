# 3. One Room migration per phase

**Decision.** All the schema changes of a phase go in a single migration, and `app/schemas/` is updated with it.

**Why.** Every release reaches every installed phone, with real data. Fewer steps mean fewer places to lose it, and `MigrationTest` can walk them all.

**Consequences.** A feature that needs a column waits for the next phase's migration or goes in the current one before it ships.
