# AD ONE — Known Issues and Limitations

Honest list of what is not fixed, not built, or not verified in this release. IDs refer to `docs/DEFECTS.md` and the audit reports in `docs/audit/`.

## Not verified

- **No physical device.** Everything was tested on the Android 14 (API 34) x86_64 emulator. Behaviour on real hardware
  (OEM battery managers that kill alarms, real fingerprint/face sensors, StrongBox/TEE Keystore, real GPS, real SMS/dialer apps) is unverified.
- **Biometrics.** The emulator exercises the device-PIN path of the system prompt. Fingerprint/face were not tested.
- **TalkBack / Switch Access.** Accessibility fixes were made from a static audit; no screen-reader session was run.
- **Android versions other than 14.** minSdk is 34; Android 15 and 16 were not tested (the app targets API 36).
- **Long-term behaviour.** Battery use over days, large data sets (tens of thousands of rows) and month/year rollovers were not measured.

## Sync (optional feature) — design limits

- **Whole-snapshot sync (PERF-01, PERF-02).** Each run downloads, merges and re-uploads one encrypted file with all data, held in
  memory. Fine for personal data volumes (thousands of rows); not suitable for very large databases. Hard cap 64 MB compressed.
- **Last-writer-wins per record (COR-09, COR-21).** Two devices editing the same record: the later edit wins entirely. Device clocks
  must be roughly correct. A parent restored on one device while its children were deleted on another can end up without them.
- **Tombstones are purged after 90 days (COR-07).** A device that has not synced for more than 90 days can bring back records that
  were deleted elsewhere.
- **Folder sync concurrency** is best-effort (modified-time + size), not a true lock.
- **Sync was tested against the bundled test server** (`qa/tools/sync_test_server.py`) between two emulators, not against a
  production WebDAV server such as Nextcloud. Release builds accept https only.

## Reminders

- **After a reboot, reminders wait for the first unlock (QA2-05).** The app's data is stored in Android's credential-encrypted
  storage, which is unreadable until the phone is unlocked once after boot. A reminder due in that window is delivered right after
  unlocking (67 seconds late in testing), not at its exact time.
- **Force-stopping the app** (from Android settings) cancels its alarms until the app is opened again; Android does this to every app.
- At most 400 reminders are armed at once (the nearest ones); the rest are armed by a daily background job.

## Functional gaps

- **Search opens the module, not the exact record (COR-14)**, and does not cover every table (for example fuel logs, trip expenses,
  health metrics). The vault is never searched; the journal is excluded while its lock is on.
- **Recurring events have no per-occurrence exceptions.** Editing or deleting applies to the whole series.
- **Date-and-time reminders keep the wall-clock time of the zone they were created in (COR-06).** After travelling to another time
  zone they fire at the equivalent instant, not at the same local time, until the item is saved again.
- **Digital Wellbeing reports but cannot enforce.** App limits are informational; AD ONE cannot block other apps. Screen time needs
  the "Usage access" permission and is limited to what Android retains.
- **Safety SOS prepares an SMS; it does not send it or call anyone by itself**, by design (no SMS/call permissions).
- **Travel ↔ Finance (COR-20).** Editing a posted transaction inside Finance does not update the trip expense.
- **Dashboard counts (COR-17)** for vehicle documents and chores use simple rules and can differ slightly from the modules' own labels.
- **Deleting an account (COR-18)** also removes transfers to/from it, which changes the other account's balance. The confirmation says so.
- **Backup flow (COR-30).** If Android destroys the app while the system file picker is open, the backup is not written and an empty
  file may be left behind; start the backup again.
- **English only**, left-to-right layout, system date formats. No tablet-specific layouts.
- **No widgets, no wearable companion, no import from other apps.**

## Engineering

- Lint is not a release gate (`abortOnError = false`).
- Multi-step deletes inside feature repositories are not wrapped in a single database transaction; a crash in between could leave
  children of a deleted parent visible until the next cleanup. (Backup restore and sync merges are transactional.)
- Finance loads the month's transactions and aggregates in Kotlin (PERF-05); adequate for personal volumes.
