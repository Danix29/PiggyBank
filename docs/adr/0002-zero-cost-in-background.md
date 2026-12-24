# 2. Zero cost in the background

**Decision.** No foreground service, no polling, no periodic work. Work is scheduled on demand when something changes and is debounced; the database closes after two minutes idle.

**Why.** Battery and memory are the user's. An app for money should not be the one that drains the phone.

**Consequences.** Sync is triggered by changes and by opening the app. Heavy code must not run in `Application.onCreate()`; everything is lazy.
