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


## Passkeys (1.5.0): limits and what is not verified

AD ONE can be chosen as the phone's passkey provider (Android Settings > Passwords, passkeys and accounts). Passkeys are created on the phone, stored as encrypted rows of the vault, and used only after a fresh fingerprint, face or screen-lock check.

Not verified
- **No passkey has been created at, or used to sign in to, a real website or app.** The emulator image has no Chrome and no Google Play services, so no browser could ask for one. The registration and sign-in answers follow the WebAuthn layouts and are covered by 29 unit tests (CBOR and COSE encoding, authenticator data, signatures checked against the stored public key, request parsing including hostile input, site and origin rules), but no real site's server has accepted one yet.
- Verified on the Android 14 emulator only: the provider service is registered; it can be switched on from Android settings (opened from the vault card); Android's own sheet offers "AD ONE vault" when an app asks for a new passkey; AD ONE's screen opens from it, shows the site, the asking app and the account, checks the app against the site and refuses when the site does not list it; closing it returns a normal cancel. Keys generated by the device's own crypto provider sign and verify. The unlock, save, account picker and sign-in steps after that check have not run on a device.
- The browser path (Chrome, Brave, Firefox and others) is unverified on any device. Nothing verified on a physical phone.

Limits
- **ES256 only**, "none" attestation. A site that insists on another algorithm or on attestation of the authenticator model is refused or will refuse.
- **Switching AD ONE on in Android settings also makes it the autofill service** on Android 14, replacing the previous password manager there. Android 14 allows one main provider plus extra ones depending on the phone maker's settings screen.
- **Browsers**: a browser is believed about which website is asking only if it is on a bundled copy of Google's published list of trusted browsers (`assets/passkey/privileged_browsers.json`, fetched 2026-11-23, 73 entries). The list is not updated between app releases; a new or re-signed browser is refused until it is.
- **Apps**: an app gets a passkey for a site only if that site lists the app (package and signing certificate) in its Digital Asset Links file, fetched over the internet each time, without following redirects. No connection, a redirect, or a missing listing means refusal, even for a legitimate app.
- **Not hardware-bound.** The private key is software-held, encrypted with the vault key, and included in encrypted backups made while the vault is unlocked, so it is reported to sites as a multi-device (backup-eligible) passkey. It is never shown, copied or written to vault exports (CSV or Bitwarden JSON), so it cannot be moved to another password manager. Sync carries passkey rows only as it carries other vault rows.
- While the vault is locked AD ONE knows its passkeys only as hashes, so Android's sheet shows one entry per site ("Passkey in AD ONE vault"), not account names; with several accounts for a site you choose after unlocking. After restoring a backup, open the vault once so the passkeys are offered again. A request that names no site id is not offered at all.
- The vault card's On / Off label relies on an Android call that fails inside the system on the emulator image; the card then says "Check settings". It may do the same on some phones.
- Deleting a passkey in AD ONE does not remove it from the site's account. A new passkey for the same account and site replaces the old one. No "last used" date, no renaming, no signal-based sync of deletions.
- One on-device check exists (`PasskeyDeviceTest`); its system-sheet test runs only when asked for (`-e passkeyFlow true`) and has to be driven by hand or over adb.

## Added in 1.4.0: limits and what is not verified

All of 1.4.0 was built quickly and verified only by unit tests and a smoke test on the Android 14 emulator. None of it has run on a physical phone.

Appearance
- Light theme and accent colours are new. Screens were written for the dark look first; an individual screen may have a colour that reads poorly in light mode. Scanned documents, receipts, generated QR codes and the home-screen widget keep fixed colours on purpose.
- The app's launch splash stays black in every theme.

Password autofill
- Usernames and passwords only. **No one-time codes, no keyboard (inline) suggestions**; Android shows its dropdown instead. Passkeys are a separate feature (see "Passkeys" below).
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

## Added in 1.5.0: limits and what is not verified

Not verified
- Nothing in 1.5.0 has run on a physical phone.
- Opened and unit-tested only, not exercised on a device: the four data widgets on a real home screen (layout, sizing, the habit check-in tap, refresh after midnight); the Quick Settings tiles and the quick-capture sheet they open; sharing pictures and PDFs into AD ONE (only shared text was tried); Split & Lend, Expiring soon, Snippets and Clients beyond opening; running a runbook; work-log export; the new automatic-backup options, the read-back check and the stale-backup warning; restoring a backup that contains tool data; reminders for bills and expiry items; the richer briefing notification.
- The 41 on-device tests and the fault-injection and shortcut scripts from 1.3.0, and the 1.4.0 smoke test, were not re-run on 1.5.0.

Limits
- **No clipboard history.** Android does not let an app read the clipboard in the background; Snippets holds only what you save.
- **Widgets and app lock**: with the app lock on, the Agenda, Money and Habits widgets show "Open AD ONE" instead of your data.
- **News in the briefing** appears only if Daily News was opened in the last day; the app does not download news in the background. Weather uses the last saved forecast.
- **Search** opens the tool that owns a result, not always the exact record; totals count what was fetched (up to 200 database rows and 30 per tool).
- **Shared receipts** are saved as a picture with a blank amount; fill in the details in Receipts. No text is read from the picture at that moment.
- **Bills**: "Mark paid" moves one cycle forward even when several were missed. Deleting a bill leaves its Finance entries.
- **Clients & Servers** holds no passwords or keys by design.
- **Work log**: no notification while the timer runs; it shows on the work-log screen and in Today.
- **Restoring tool data replaces each tool's data as a whole** (it does not merge), and the app should be restarted afterwards. Backups made by 1.5.0 cannot be restored by 1.4.0 or older.
- The new tools keep their data in the app's private files, not in the database, so they are **not part of optional sync**; they travel only in backups.
- **Passkeys and backup**: whether passkeys work straight after restoring a backup on a new phone has not been tested.

## Added in 1.6.0: limits and what is not verified

Not verified
- Nothing in 1.6.0 has run on a physical phone.
- **Apertus AI**: only the Mini 1.5B model was run, on the emulator (it answered correctly in English; its Malayalam was poor). The Main (8B) models have not been loaded anywhere: the emulator has too little memory. The community Apertus 1.5 8B file reports the `apertus` architecture, but Apertus 1.5 upstream uses a newer architecture that this engine version (llama.cpp b12653) does not include, so it may fail to load; the 2509 8B is the fallback. Speed on the OnePlus 13s is unmeasured. The online providers were not tried (no key).
- Not exercised beyond opening the screen: Bible search, bookmarks, highlights and reading plans; prayer favourites and the Malayalam view; the daily reading reminder; the saints calendar and favourites; reading-pack import from a file and the weekly update check; real book covers; authenticator website icons.

Content to review
- **Malayalam prayers** were written from memory; a native reader should check the traditional texts, especially the Apostles' Creed, Act of Contrition, Angelus, Hail Holy Queen, Memorare, Fatima prayer and Divine Mercy Chaplet. 31 prayers have no Malayalam text on purpose.
- **Saints**: some dates should be confirmed against the Syro-Malabar calendar (for example Chavara on 3 January, Rani Maria on 25 February, Kunjachan on 16 October), and about 30 lesser-known saints' dates against the Roman Martyrology.
- **Book cards** are original summaries written for this app from published knowledge of each book; the cards that were least certain were noted during writing. Treat them as introductions, not as the books.

Limits
- **Daily readings** run only to 31 December 2026: the Church has not yet published the 2026-27 calendar. A newer calendar file can be added later without an app update. The readings data comes from the Commission for Liturgy's publication, whose site says "All rights reserved": fine for personal use; ask the Commission before the app is shared publicly.
- **Psalms**: both Bibles number the Psalms the old (Vulgate) way. The app maps Hebrew-numbered references, but verse numbers inside a psalm can differ by one or two.
- The **Malayalam Bible** is not included (copyright); the app links to the POC Bible online. The Bible text is English only.
- **Apertus models** are 1 to 5 GB and are downloaded on Wi-Fi by default; the 8B needs a phone with 8 GB of RAM or more. Each reply re-reads the whole conversation, so long chats slow down. No image input.
- The **public library** repository (`adon27/AD-One-Library`) holds only the book cards; the app asks before checking it.
- **Planned, not built**: sharing one Apertus model file with the Treesa app (see `docs/TASK_LEDGER.md`).
