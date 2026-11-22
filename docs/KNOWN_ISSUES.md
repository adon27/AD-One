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

## Added in 1.2.0 (phase 2 tools)

Not possible by design
- **No tap-to-pay / NFC card payments** (Samsung Pay / Google Pay style). That needs agreements with card networks and banks.
  Payments go through UPI hand-off: AD ONE opens your UPI app and never sees your PIN or bank details.
- **No Dolby Digital recording.** Dolby encoders are licensed. The recorder offers lossless WAV (48 kHz stereo) and high-bitrate AAC.
- **ID Wallet cards are reference copies only**, not official digital IDs, and cannot be used over NFC.
- **No built-in maps or routing.** Places hands off to the maps app on the phone.

Not built yet
- **Passkeys and Android autofill** for the password manager.
- **Files are in manual backups (since 1.2.1) but not in sync or automatic backups.** "Back up now" can include scanned
  documents, PDFs, processed images, receipt photos, recordings and ID wallet pictures. Sync and the automatic daily backup
  still carry database records only. ID wallet pictures are included, and restored, only while the vault is unlocked.
- Steam and counter-based (HOTP) authenticator codes; encrypted exports from other authenticator / password apps
  (export unencrypted from the other app, import, then delete the file).
- Scanned PDFs have no hidden text layer; recognised text is stored beside the file for search and copy.

Needs checking on a real phone (emulator cannot prove these)
- QR scanning, receipt text recognition quality, document edge detection on real photos, voice recording quality,
  the UPI app hand-off and what UPI apps report back, the maps hand-off, fingerprint/face unlock.
- **Receipt parsing** was developed against typed text samples, not real camera output: expect to correct fields on the review screen.
- **Merchant UPI QR codes**: AD ONE replaces the QR's own reference with a fresh one and drops its signature; some UPI apps may
  refuse such dynamic merchant QRs.
- **Importers** (Bitwarden, Aegis, 2FAS, browser CSV, Google Authenticator export) were tested on hand-made samples, not on real export files.
- **Memory**: straightening a 12-megapixel scan page peaks around 100 MB; low-memory phones may struggle with many pages.

Other
- **Text recognition and telemetry.** The recognition library (Google ML Kit) bundles Google's telemetry uploader. Since 1.2.1
  the uploader and both of its schedulers are removed from the app and are absent from the release manifest. Whether 1.2.0
  transmitted anything was never measured; no network capture has been done on either version, so "nothing is sent" rests on
  the removed components, not on a traffic test.
- **Text recognition is the one machine-learning component** (on-device, no cloud). The original brief excluded AI; this was added
  at the owner's request for receipt and document reading. Everything built on it is plain rules.
- **Weather needs the internet** and sends the searched place name or coordinates rounded to about 1 km to Open-Meteo. Nothing else leaves the phone.
- **App size** grew from 5 MB to about 44 MB because of the text-recognition and PDF libraries. Only 64-bit phones are supported (all Android 14+ phones are).
- PDFs containing JPEG-2000 images are not decoded for those images.
- Opening a system file picker locks the vault, authenticator and wallet; import/export ask you to unlock again afterwards.
- A photo taken for the ID wallet exists briefly as an unencrypted temporary file before it is encrypted and deleted.
- Resetting the vault also removes authenticator accounts and ID wallet cards on that phone (they share one encryption key).

## Crash protection and self-repair (1.3.0): what it does not cover

"AD ONE does not crash" is true for errors in AD ONE's own code that Android lets an app catch. It is not, and cannot be, true for:

- **The system ending the process**: low memory, "Force stop", a battery manager, a reboot. Nothing runs at that moment.
  On the next start AD ONE checks its records file, rebuilds alarms and reports what happened in Settings > Health and diagnostics.
- **Faults inside native libraries** (text recognition, camera, Android's PDF renderer, SQLite itself). The process ends;
  the same next-start check applies.
- **Hangs.** A screen that stops responding for long enough is closed by Android ("isn't responding"). The guard handles
  exceptions, not code that never returns.
- **Out of memory is best effort.** One oversized allocation is caught and reported; a truly exhausted heap can still fail elsewhere.
- **State after a recovery.** After the first failure the app reopens on the home screen in the same process; whatever you
  had typed on the failed screen and not saved is lost. A second failure within a minute restarts the app; a third opens safe mode.
- **Safety copies are not backups.** The last three daily copies of the records file live in the app's private storage on the
  same phone. They protect against a damaged file, not a lost, reset or broken phone, and they hold records only (not
  documents, photos or recordings). Going back to a copy loses records changed after it was made (up to about a day).
- **Automatic record repair is deliberately narrow**: entries whose parent item was deleted are marked deleted too, and UPI
  payments left "in progress" for over an hour become "unconfirmed". Nothing is ever removed outright.
- **A damaged settings file is reset to defaults**, which switches the app lock, sync and automatic backup off until you turn
  them on again. AD ONE tells you when this happens.
- **Verified by fault injection on the Android 14 emulator with the debug build only** (the injector is disabled in release
  builds). Not verified on a physical phone; real storage faults and real low-memory kills were simulated, not observed.

## Shortcuts and widget (1.3.0)

- The widget has eight fixed buttons (Scan & Pay, Calendar & Tasks, Knowledge, Authenticator, Document Scanner, Receipts,
  Voice Recorder, Vault); it cannot be customised yet and shows no data, by design (nothing private on the home screen).
- Shortcut icons are generated letter icons, not the module icons.
- "Add to home screen" depends on the launcher. Some launchers do not let apps request shortcuts or widgets; add the widget
  from the launcher's own widget list in that case. Tested with the stock Android 14 emulator launcher only.


## Added in 1.4.0: limits and what is not verified

All of 1.4.0 was built quickly and verified only by unit tests and a smoke test on the Android 14 emulator. None of it has run on a physical phone.

Appearance
- Light theme and accent colours are new. Screens were written for the dark look first; an individual screen may have a colour that reads poorly in light mode. Scanned documents, receipts, generated QR codes and the home-screen widget keep fixed colours on purpose.
- The app's launch splash stays black in every theme.

Password autofill
- Usernames and passwords only. **No passkeys, no one-time codes, no keyboard (inline) suggestions**; Android shows its dropdown instead.
- Chrome and Chromium browsers need "Autofill using another service" switched on in the browser's own settings. Apps that block autofill get nothing.
- Websites are matched by registrable domain with a small built-in suffix list, not the full Public Suffix List. Browsers are recognised by package name. Native apps are never guessed: you pick the login once and confirm it.
- Not tested in any real browser or app; the save prompt may appear at odd moments or not at all in some apps.

Bank SMS capture
- Parsing rules were written from knowledge of how Indian banks word their alerts, not from captured messages. Expect misses and occasional wrong counterparties; every entry is reviewed before it is added.
- Any message mentioning an OTP, an offer or a future debit is ignored, even if it also reports a real transaction.
- Foreign-currency amounts must be corrected by hand. Card-bill payments appear as two entries. The permission may need "Allow restricted settings" on phones that block it for sideloaded apps.
- Messages are read only while the screen is open; nothing is stored except the transactions you add.

Daily News
- Needs the internet. Requests go to Google News and the listed publishers, which see your IP address and the section or search words, including a town you type. Only headlines are shown; stories open in your browser.
- "+N more sources" and the Today digest use a similarity rule that can merge or miss stories. The Malayalam feed was not verified. No images, no background refresh, no notifications. Headlines older than three days are dropped from the offline copy.

Reading Corner
- 70 books, 392 idea cards written for this app in its own words; they introduce a book's ideas and are not a replacement for it. A few books' cards (Business Sutra, Sadhana, How I Taught My Grandmother to Read, Let's Talk Money, Wings of Fire) were written from memory and deserve a read-through. Some authors' claims (Why We Sleep, Breath) are disputed and are worded as the author's view.
- Read marks and the streak are not in backups; saved ideas are (as notes).

Storage Cleaner
- Needs "All files access". Without root it **cannot** clear other apps' caches, read `Android/data` or `Android/obb`, find leftovers of uninstalled apps, clean system areas or freeze apps. It links to each app's storage page instead.
- Deletion is permanent; there is no recycle bin. Protected: `Android/`, hidden files and folders, backup and key files; DCIM, Pictures and Documents are never treated as junk.
- Never run against a real phone's storage.

Network Diagnostics
- Speed tests use Cloudflare's public endpoints (or your own LibreSpeed server). Long and stress tests use a lot of data; a cap (default 2 GB) and an extra confirmation on metered connections apply. Tests stop when you leave the screen.
- Ping and traceroute use the phone's `ping` program, with a TCP fallback; some phones restrict it. Traceroute hop times are estimates. The Wi-Fi analyser needs location permission and location switched on, and Android limits how often it may scan.
- The port checker tests one host you confirm you are authorised to test, at most 100 ports.

Websites & Security
- Background checks run at most every 15 minutes (Android's limit) and only while the phone allows background work; this is not a replacement for a hosted uptime monitor.
- The security review is passive (configuration, headers, TLS, DNS, well-known exposed paths). It is **not a penetration test**.
- Screenshot comparison is the least certain part and was not verified. Core Web Vitals depend on Google's PageSpeed API and its quota. Domain data depends on the registry offering RDAP. Monitoring notifications use the reminders channel.
- Sites, history and alerts are stored in the app's private files and are **not in backups or sync**.

IT Toolbox
- The MAC vendor table (about 1,500 prefixes) was written from memory, not generated from the IEEE registry; treat a vendor name as a hint.
- SSH and remote shortcuts hand off to other apps (`ssh://`, `rdp://`, `vnc://`); there is no built-in terminal and passwords or keys are never stored. Hand-offs and Wake-on-LAN were not tested.
- A runaway regular expression is abandoned after 2 seconds but may keep one processor core busy until the app restarts.
- Saved connections are not in backups or sync.

Fixed in 1.4.0
- Finance never created its default categories (present since 1.1.0).
