# AD ONE 1.1.0 — Release Notes

First delivered release. Android 14 or newer. Offline-first, no accounts, no analytics, no AI.

| | |
|---|---|
| File | `release/AD-ONE-release.apk` |
| Version | 1.1.0 (versionCode 2) |
| Size | 5,152,680 bytes |
| SHA-256 | `2ef721c4571c268b412b8b7e858e127558102d9c4d2b830d87c8f07ee1aeb0f8` |
| Signing certificate SHA-256 | `a0dc49c873fe69141c1f3af2a6ff49e27ed2344c274657c9736edfe7f002a948` |
| Database schema | version 2 (migrates from 1) |

## What is in it

1. **Dashboard** — today's tasks, events, habits, water, month income/spend, upcoming reminders, alerts.
2. **Finance** — accounts with computed balances, income/expense/transfers, monthly budgets, categories.
3. **Health & Fitness** — water, steps, sleep, weight, heart rate, blood pressure, workouts, goals, 7-day charts.
4. **Habits** — schedules by weekday, daily targets, streaks, 5-week history, reminders.
5. **Calendar & Tasks** — events (all-day, timed, recurring), reminders, month and agenda views, tasks with priorities.
6. **Knowledge** — notes with tags, learning items with progress, flashcards with spaced repetition.
7. **Journal** — dated entries with mood and tags, stats, optional privacy lock.
8. **Vault** — encrypted logins, cards, identities and notes behind the device credential.
9. **Relationships** — people, birthdays with yearly reminders, contact log, keep-in-touch flag.
10. **Vehicles** — fuel logs with economy and cost per km, service records, document expiry reminders.
11. **Shopping & Home** — shopping lists, home inventory with low-stock and expiry flags, recurring chores.
12. **Travel** — trips, itinerary, packing lists, expenses with optional posting to Finance.
13. **Assistant** — reminders, plain-text quick add ("in 45 min check oven"), inbox, daily briefing. Rule-based, no AI.
14. **Safety** — emergency contacts, medical profile, SOS message with optional location, check-in timer.
15. **Digital Wellbeing** — screen time, per-app limits (informational), focus timer.

Across modules: global search, encrypted backup and restore, CSV export, optional end-to-end encrypted sync
(WebDAV over HTTPS or a folder), app lock, exact-time reminders that survive reboot.

## Changes since the internal 1.0.0 baseline

Security
- Backups and sync use a stronger key derivation (600,000 iterations); passphrases need at least 10 characters. Older backups still open.
- Backup, restore, export, sync changes and "Erase all data" ask for the device credential.
- "Erase all data" turns sync off first and removes stored secrets and keys.
- App lock and vault timers cannot be bypassed by changing the clock; the app is hidden in the recents screen while app lock is on.
- Deleted vault and journal entries no longer keep their content; reminder text is hidden on the lock screen.

Data safety
- Resetting the vault no longer affects other synced devices.
- A restore now wins the next sync instead of being reverted.
- Repeating reminders no longer drift (for example monthly on the 31st, or 29 February).
- The app refreshes itself when the date changes, so nothing is recorded against yesterday.
- "12,50" is read as 12.50, not 1,250.00.

Usability and accessibility
- Form buttons stay above the keyboard; option chips wrap instead of running off-screen.
- Date, time and dropdown fields can be opened with a screen reader; switches announce on/off; selected chips are clearly marked.
- Search covers more record types.
- The app keeps your place when it locks and unlocks.

## Before you rely on it

Read `docs/KNOWN_ISSUES.md`. In short: tested on Android 14 emulators only, not on a physical phone; reminders due while
the phone is still locked after a reboot arrive only after the first unlock; sync is whole-snapshot and last-writer-wins;
removing the phone's screen lock makes existing vault items unreadable.

Installation: `docs/INSTALL.md`.
