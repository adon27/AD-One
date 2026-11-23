# AD ONE 1.6.0 — Release Notes

Android 14 or newer, 64-bit phones. Installs over earlier versions and keeps your data.

| | |
|---|---|
| File | `release/AD-ONE-release.apk` |
| Version | 1.6.0 (versionCode 8) |
| Size | 61,673,898 bytes |
| SHA-256 | `58d6e300a2c49e0e130ed1afcdbd4802f7351f4300f4b7847c59038654243bdb` |
| Signing certificate SHA-256 | `a0dc49c873fe69141c1f3af2a6ff49e27ed2344c274657c9736edfe7f002a948` |
| Database schema | version 3 (unchanged) |
| Developer | ADON DOMINIC |

## What changed since 1.5.0

**Faith** (Modules > Faith)
- **Two complete Catholic Bibles, offline**: Douay-Rheims (1899) and the Catholic Public Domain Version, all 73 books, with Malayalam book names. Bookmarks, highlights with notes, copy and share, search, text size, "Bible in a year" and "Gospels in 90 days" plans.
- **Today's readings in the Syro-Malabar calendar**, from the Commission for Liturgy's published calendar, with the passages shown in the app and buttons to read them in the ESV online (the text used at Mass in India) or open the official calendar.
- **Prayers in English and Malayalam** (67 prayers in 12 groups) and a **guided Rosary** with the day's mysteries.
- **Saint of the day** for every day of the year (408 saints, with Kerala and Indian saints on their days) and, where the source is well known, the saint's own words.
- The Malayalam Bible (POC) is under copyright, so it is linked online rather than included.

**Reading Corner**
- The library grows from 70 to **300 books (1,720 idea cards)**, 230 of them new: self-help, psychology and human nature, relationships and family, money and work, health and wisdom, and Catholic faith and spiritual classics.
- Book covers (a drawn cover by default, real covers from Open Library if you switch them on), "New" badges, sorting, preferred shelves for the daily five.
- New books can arrive without an app update: a weekly check of the AD ONE library on GitHub (off until you choose), or add a pack from a file.

**Apertus AI** (Tools > Everyday)
- A private AI assistant built on **Apertus**, the open Swiss model, that runs **on the phone**. Download the Main model (8B, about 5 GB) and/or a Mini model (1.5B or 4B); after that, chats work offline and nothing leaves the phone.
- An optional online mode for anyone with a provider key (Public AI, Swisscom, Infomaniak, Featherless or a custom address).

**Authenticator**: each account shows a letter tile, the matching installed app's icon, or (if you switch it on) the service's own website icon.

## Verification

All on the Android 14 emulator. Nothing in this release has run on a physical phone.

- **Unit tests**: 1,904, all passing, one skipped. One IT Toolbox regex test timed out once while the machine was compiling the AI engine (the regex tool has a safety time limit); it passed when run again.
- **Smoke test on the debug build** (`qa/tests/v16-smoke.ps1`): Faith opens on today with readings and the saint of the day; a reading opens with Bible text; the Bible opens and John 3 shows "For God so loved the world"; prayers list the Our Father; the guided Rosary steps forward; the Reading Corner loads 300 books / 1,720 ideas with no damaged packs and lists the new packs; Apertus AI opens and lists its models; no entries in the problem journal and no fatal exception. Some checks in that script failed on timing; each was then done by hand and worked (Saints screen, reading home, authenticator shows its icon setting after unlock).
- **Apertus on-device, for real**: the Mini 1.5B model (980,773,984 bytes) downloaded inside the emulator, passed its SHA-256 check, loaded in the native engine (llama.cpp b12653, x86_64) and answered "What is the capital of Kerala?" with "The capital of Kerala is Thiruvananthapuram." in 86 seconds including loading, on an emulator without hardware acceleration. Malayalam script streamed without broken characters, but the small model's Malayalam was wrong (asked for "good morning", it did not give സുപ്രഭാതം).
- **Library updates**: the public library repository `adon27/AD-One-Library` (book cards only) is live; on the emulator, "Check now" fetched its index and reported "Your library is up to date" (`qa/evidence/v16-13-library-update-check.png`). No newer pack has been published yet, so a real download-and-install through the update path is not yet exercised.
- **The signed release** (`qa/tests/release-1.6.0.ps1`, `qa/evidence/release-1.6.0-verification.csv`): 33 of 34. Signature, version, permissions; installed over signed 1.5.0 with a record kept; self-check in order; Faith, Reading, Apertus AI, Today, Bills, Snippets, Runbooks, Vault, Finance and Authenticator open after code shrinking; Faith assets, the full reading library and the native engine survive shrinking; bills save, show in Today and in search; share sheet, tiles, widgets, passkey and autofill services registered; fault injector ignored; no fatal exception. The failed check was the About screen, which the script did not reach; checked by hand on the same install it shows "Version 1.6.0 (8)" and ADON DOMINIC (`qa/evidence/release-1.6.0-about.png`).

See `docs/KNOWN_ISSUES.md`, section "Added in 1.6.0", for limits.

# Earlier: AD ONE 1.5.0

Android 14 or newer, 64-bit phones. Installs over earlier versions and keeps your data.

| | |
|---|---|
| File | `release/AD-ONE-release.apk` |
| Version | 1.5.0 (versionCode 7) |
| Size | 47,395,262 bytes |
| SHA-256 | `19f32d639afdb920a64627e488148e45e8309d1835e3e696c848acc88add9fc0` |
| Signing certificate SHA-256 | `a0dc49c873fe69141c1f3af2a6ff49e27ed2344c274657c9736edfe7f002a948` |
| Database schema | version 3 (unchanged) |
| Developer | ADON DOMINIC |

## What changed since 1.4.0

**Your day in one place**
- **Today**: a morning briefing screen with events, tasks due and late, habits, bills and other dated items for the next week, what is expiring, month spend, weather and headlines. The daily notification now carries the same and opens this screen. Also the first quick action on the dashboard.
- **Search everything**: search now also finds tools and screens by name, receipts, UPI payments, places, recordings, documents, and everything the new tools keep (bills, clients, snippets, runbooks…). Vault item titles are included only while the vault is unlocked; passwords are never searched.
- **Home-screen widgets with live data**: Agenda, Money (month, today, next bill), Habits (with one-tap check-in) and Quick add. Add them from the launcher's widget list.

**Money**
- **Bills & Subscriptions**: recurring payments with due dates, reminders, payment history, monthly and yearly totals, and an optional Finance entry when you mark one paid.
- **Split & Lend**: who owes you and whom you owe, part payments, a bill splitter, and a reminder message to share.
- **Expiring soon**: insurance, licence, passport, PUC, warranties and other renewals in one list, together with vehicle documents and the domain and certificate dates of the sites you monitor.

**Capture from anywhere**
- **Save to AD ONE** in other apps' share menus: text and links become a note, task, inbox item or snippet; pictures become a receipt or document; PDFs become documents.
- **Quick Settings tiles**: New task, New expense, New note. Add them by editing the Quick Settings panel.
- **Snippets**: text you paste often, one tap to copy, with a "sensitive" option that hides the text on screen.

**Work**
- **Work Log**: time per client or project with a start/stop timer that keeps running when the app is closed, weekly and monthly summaries, CSV and text export.
- **Clients & Servers**: clients with their servers, websites, services and renewal dates. Not for passwords: those stay in the Vault.
- **Runbooks**: reusable step-by-step checklists with six starter templates, runs with ticked steps and history.

**Vault**
- **Passkeys**: AD ONE can be the phone's passkey provider; passkeys are created on the phone and kept in the vault.

**Backup**
- Backups now include the data of the tools that keep their own files (websites, IT toolbox, network tools and all the new tools above).
- **Automatic backup** gains daily or weekly frequency, 3/7/14/30 copies, optional files, Wi-Fi-only and charging-only conditions, "Back up now", a check that each new copy can be read back before older ones are removed, and a warning when no automatic backup has succeeded for a week.

## Verification

All on the Android 14 emulator. Nothing in this release has run on a physical phone.

- 1,753 unit tests pass (was 1,437), one skipped. The new ones cover the pure logic of every new tool: briefing text, search grouping,
  widget rows, bill cycles and totals, balances and split rounding, expiry grouping, shared-content classification, snippets,
  work-log time maths and export, client rules, runbook steps and templates, the backup archive with tool data, and the passkey core.
- Smoke test on the debug build, 28 of 28 (`qa/tests/v15-smoke.ps1`, `qa/evidence/v15-smoke.csv`): every new tool opens; a bill
  saves, appears in Today and is found by search; search offers tools by name; the work-log timer survives the app being closed;
  shared text opens the save sheet; the quick-capture sheet cannot be opened from outside the app; tiles, widgets and the passkey
  service are registered; nothing in the problem journal.
- The signed release (`qa/tests/release-1.5.0.ps1`, `qa/evidence/release-1.5.0-verification.csv`): 29 of 31 on the first run. The two
  that failed were the upgrade checks, because the script did not wait long enough for 1.4.0 to draw. Run again on their own with
  longer waits (`qa/tests/release-1.5.0-upgrade.ps1`, `qa/evidence/release-1.5.0-upgrade.csv`) they pass 6 of 6: a record made in
  signed 1.4.0 is still there after installing signed 1.5.0 over it. The other 29: signature, version, permissions, self-check, every
  new tool opening after code shrinking, a bill saved and read back after a restart, Today, search, share sheet, tiles, widgets,
  passkey and autofill services, no fatal exception.
- Passkeys: see `docs/KNOWN_ISSUES.md`. The provider is registered and Android offers it; no passkey has been created at or used with
  a real site.

Not exercised beyond opening and unit tests: see "Added in 1.5.0" in `docs/KNOWN_ISSUES.md`.

See `docs/KNOWN_ISSUES.md`, sections "Added in 1.5.0" and "Passkeys", for limits.

# Earlier: AD ONE 1.4.0

Android 14 or newer, 64-bit phones. Installs over earlier versions and keeps your data.

| | |
|---|---|
| File | `release/AD-ONE-release.apk` |
| Version | 1.4.0 (versionCode 6) |
| Size | 46,757,314 bytes |
| SHA-256 | `cf7a9c44014485c4d168c0ac352ff7f80169e144468fa16222f11c7063411bb8` |
| Signing certificate SHA-256 | `a0dc49c873fe69141c1f3af2a6ff49e27ed2344c274657c9736edfe7f002a948` |
| Database schema | version 3 (unchanged) |
| Developer | ADON DOMINIC |

## What changed since 1.3.0

**Look and feel**
- **Dark and light themes** (or follow the phone) and **seven accent colours**, applied at once. Settings > Appearance.
- **Redesigned dashboard**: moving glow header, rolling clock, progress rings for the day, habits and water, count-up tiles, an agenda timeline, an income-against-spending bar, round quick actions, and "Running now" cards that slide in.
- **Motion throughout**: screens slide in, tabs cross-fade, lists arrive in sequence, cards respond to touch. Everything stands still when the phone's "Remove animations" setting is on.
- **About screen** with version and developer (ADON DOMINIC).

**New in Tools**
- **Password autofill**: fill and save vault logins in other apps and browsers (turn it on from the Vault).
- **Bank SMS**: turn bank, card and UPI messages into Finance entries after you review them. Read on demand, on the phone only.
- **Daily News**: a five-minute "Today" digest plus Kerala, your town, India, World, Business, Technology, AI, Science, Health, Sports and your own topics; works from the last copy when offline.
- **Reading Corner**: five ideas a day from 70 books (392 original cards), with a streak, categories, search and save-to-notes.
- **Storage Cleaner**: storage overview, folder analyser, duplicates, large and old files, junk, with a review step before anything is deleted.
- **Network Diagnostics**: speed test (standard, 5-minute, 15-minute, stress), ping, multi-ping, traceroute, DNS lookup, WHOIS, IP checker, subnet calculator, port checker, Wi-Fi analyser, network monitor, packet-loss test.
- **Websites & Security**: watch several sites for uptime, status, response time, SSL and domain expiry, content changes and missing security headers, with alerts; SSL/TLS inspection, DNS, SPF/DKIM/DMARC, security headers, SEO audit, broken links, Core Web Vitals, screenshot comparison, authorised port audit and a passive security review.
- **IT Toolbox**: IP and MAC lookup, DNS compare, file hashes, password and QR generators, JSON formatter, Base64/URL/hex, JWT decoder, regex tester, log analyser, timestamp and cron converter, SSH connection manager, remote-admin shortcuts and Wake-on-LAN.

**Fixed**
- Finance never created its default categories (since 1.1.0).

## Verified for 1.4.0 (Android 14 emulator only)

- 1,437 unit tests pass (was 852). The new ones cover the pure logic of every new tool: bank SMS parsing, news feed parsing and
  de-duplication, the reading library and daily selection, storage-cleaner safety rules on real temporary files, network
  maths and ping parsing, DNS, mail-authentication, certificate and header rules, an HTTP client against a loopback server,
  and the IT toolbox converters with known test vectors.
- Smoke test on the debug build, 29 of 29 (`qa/tests/v14-smoke.ps1`, `qa/evidence/v14-smoke.csv`): themes and accents, About,
  every new tool opening, reading and save-to-notes, live and offline news, no entries in the problem journal.
- By hand on the emulator: a 10-probe ICMP ping, a standard speed test (ping, jitter, loss, data used, live graph) and a
  TLS inspection of example.com.
- The signed release, 28 of 28 (`qa/tests/release-1.4.0.ps1`, `qa/evidence/release-1.4.0-verification.csv`): signature,
  version and permissions; installed over signed 1.3.0 with a record kept; self-check in order; every new tool opening after
  code shrinking; reading library, live news, ping and TLS inspection working in the release build.

Not verified: anything on a physical phone. Not exercised at all, beyond opening the screen and unit tests: password autofill
in a real app or browser, reading real bank messages, deleting files with the storage cleaner, the Wi-Fi analyser, traceroute,
5-minute, 15-minute and stress speed tests, background website monitoring and its alerts, screenshot comparison, Core Web
Vitals, the port audit and passive review against a real site, SSH and remote hand-offs, Wake-on-LAN. The 41 on-device tests
and the fault-injection and shortcut scripts from 1.3.0 were not re-run on 1.4.0.

Read `docs/KNOWN_ISSUES.md` ("Added in 1.4.0") before relying on the new tools: most of them were verified by unit tests and a smoke test only.

---
# Earlier: AD ONE 1.3.0

Android 14 or newer, 64-bit phones. Installs over 1.1.0, 1.2.0 and 1.2.1 and keeps your data.

| | |
|---|---|
| File | `release/AD-ONE-release.apk` |
| Version | 1.3.0 (versionCode 5) |
| Size | 45,186,999 bytes |
| SHA-256 | `f5d4b7e893aa88f91450ebf2b50e443807da38b1d3808c6ef89b8a8faf784de9` |
| Signing certificate SHA-256 | `a0dc49c873fe69141c1f3af2a6ff49e27ed2344c274657c9736edfe7f002a948` |
| Database schema | version 3 (unchanged) |

## What changed since 1.2.1

**Stays up, recovers, repairs itself**
- An error in AD ONE's own code no longer closes the app. A failed background action stops by itself and you are told;
  a failed screen is thrown away and the app reopens on the home screen. A second failure within a minute restarts the app
  cleanly; a third opens **safe mode**, a plain screen that needs no database or settings, where you can try again, go back
  to a safety copy, share diagnostics or start with empty records (the old file is kept aside).
- **The records file is checked every time the app starts.** A damaged or missing file is replaced by the newest good
  **safety copy**; AD ONE keeps the last three daily copies on the phone. The damaged file is kept, never deleted.
- **Start-up self-check**: database opens, how the previous run ended (including system kills and native faults, which cannot
  be caught while they happen), leftovers of interrupted operations, records left behind by deleted items, UPI payments stuck
  "in progress", alarms and scheduled jobs.
- **Settings > Health and diagnostics** shows the self-check, the safety copies and a list of problems AD ONE handled. The
  list stays on the phone, holds error types and code locations only, and is sent nowhere unless you share it.
- A damaged settings file is reset to defaults with a notice instead of breaking every screen.
- **Hostile or broken files**: imports (vault, authenticator, notes), PDF tools, image tools, scanner, receipts, wallet, UPI
  QR pictures, recorder and weather now refuse over-deep or oversized input and turn every failure, including out-of-memory
  and stack overflow, into a plain message. Limits: JSON nesting 200, 20,000 vault items, 2,000 authenticator accounts, 5,000 PDF pages.

**Shortcuts**
- **Long-press the AD ONE icon** for Scan & Pay, Calendar & Tasks, Knowledge and Authenticator.
- **Home-screen widget** with eight direct buttons (shows no personal data).
- **Any module or tool as its own home-screen icon**: Settings > Home screen shortcuts, or long-press its tile.
  With the app lock on, a shortcut asks you to unlock first.

**Fixed**
- **UPI: a QR in a picture from the gallery was not found** when the picture was a dark-mode screenshot (light code on black),
  a coloured or styled code, or a small code inside a tall screenshot. The still-image decoder now tries inverted and several
  other conversions, sizes and crops. Also used by the authenticator and ID wallet.

## Verified for 1.3.0 (Android 14 emulator only)

- 852 unit tests pass (was 798), including 12 for picture QR decoding, the crash policy, journal, safety-copy rules and hostile inputs.
- 41 on-device tests pass, 10 of them new: a damaged, truncated or missing records file is replaced by the newest good safety
  copy, a damaged newest copy is skipped, and record repairs only ever mark entries deleted.
- Fault injection on the debug build, 44 of 44 checks (`qa/tests/resilience.ps1`, `qa/evidence/resilience.csv`): exceptions on
  background threads, in coroutines, on the main thread, while drawing a screen, an out-of-memory error and a stack overflow;
  recover, clean restart and safe mode in that order; a fault repeating at every start reaches safe mode by itself; then a
  corrupted database, settings file, journal and guard preferences, a killed process and a deleted database file.
- Shortcuts, 17 of 17 checks on the stock emulator launcher (`qa/evidence/shortcuts.csv`): app-icon shortcuts, pinned
  shortcuts, long-press on a tile, the widget and opening screens from each. Run before the widget labels were renamed
  (Scan & Pay, Tasks, Notes, 2FA codes, Scanner, Recorder); the renamed labels were not re-checked on screen.
- The signed release, 14 of 14 checks (`qa/evidence/release-1.3.0-verification.csv`): signature and version, installed over
  signed 1.2.1 with a record kept, self-check "Everything is in order", a safety copy made, shortcut intent and app-icon
  shortcuts working, and the fault injector ignored.
- The picture QR fix was confirmed with generated codes and with the reported screenshot on the JVM, not through the phone's
  gallery picker.

Not verified: anything on a physical phone; fault injection on the release build (the injector is debug-only, so the release
guard is the same code but was exercised only through normal use); the hardened import, PDF and image paths against real
hostile files on a device (unit tests only); other launchers.

What crash protection cannot do (system kills, native faults, hangs) is listed in `docs/KNOWN_ISSUES.md`.

---
# Earlier: AD ONE 1.2.1


Android 14 or newer, 64-bit phones. Installs over 1.1.0 and 1.2.0 and keeps your data.

| | |
|---|---|
| File | `release/AD-ONE-release.apk` |
| Version | 1.2.1 (versionCode 4) |
| Size | 45,099,047 bytes |
| SHA-256 | `706e303b46b9a0844882495ccb90b1d8a08b5edf4268e3a43e52ffd7c8087bc4` |
| Signing certificate SHA-256 | `a0dc49c873fe69141c1f3af2a6ff49e27ed2344c274657c9736edfe7f002a948` |
| Database schema | version 3 (unchanged from 1.2.0) |

## What changed since 1.2.0

- **Backups can now include your files.** "Back up now" has a switch to include scanned documents, PDFs, processed images,
  receipt photos, recordings and ID wallet pictures in the same encrypted file. A damaged, cut-off or wrong-passphrase backup
  changes nothing on the phone. Backups from 1.1.0 and 1.2.0 still restore. Automatic daily backups and sync stay records-only.
- **Text recognition fixed in the release build** (it returned nothing in the first 1.2.0 candidate) **and its telemetry uploader removed.**
- **UPI:** a "success" reply is trusted only when it carries AD ONE's own payment reference; otherwise you are asked.
  Invisible characters are stripped from payee names.
- **ID wallet:** shared pictures no longer linger in a cache; a capture that cannot be attached is deleted.
- **Erase all data** also stops a running recording and clears caches and the clipboard.
- **Files whose records were deleted** by a restore or sync are removed from the phone.
- Cancelling an authenticator or vault export never deletes a file you already had.
- Cosmetic: PDF merge size label, notes list preview, wallet form error.

## Verified for 1.2.1 (Android 14 emulator only)

798 unit tests; 31 on-device tests including seven for backup with files; signed 1.2.1 installed over signed 1.2.0 with data
kept; a receipt image read and fully parsed in the signed release; a backup with one file made and restored through the
Settings screen. The full tool-by-tool pass was done on the 1.2.0 candidate, not repeated on 1.2.1.
Not verified: anything on a physical phone, and no network traffic capture. See `docs/KNOWN_ISSUES.md`.

---
# Earlier: AD ONE 1.2.0

Android 14 or newer, 64-bit phones. Offline-first, no accounts, no analytics. Installs over 1.1.0 and keeps your data.

| | |
|---|---|
| File | `release/AD-ONE-release.apk` |
| Version | 1.2.0 (versionCode 3) |
| Size | 45,099,239 bytes (was 5 MB: text-recognition and PDF libraries) |
| SHA-256 | `1dc383564ec4cc4b23af3b9d232fa6b58a5576609874097bae454f009fa4bb02` |
| Signing certificate SHA-256 | `a0dc49c873fe69141c1f3af2a6ff49e27ed2344c274657c9736edfe7f002a948` |
| Database schema | version 3 (migrates from 1 and 2) |

## New: Tools tab (ten tools)

Money
- **Scan & Pay (UPI)** — scan a UPI QR (or type a UPI ID), confirm, pay in your own UPI app, and log the expense in Finance. AD ONE never sees your PIN.
- **Receipts** — photograph a bill; merchant, GSTIN, bill number, date, items, taxes and total are read on the phone into an editable digital receipt, with the photo and raw text kept.

Security
- **Authenticator** — two-factor codes behind the vault lock; import from Google Authenticator, `otpauth://` files, Aegis and 2FAS; export.
- **ID Wallet** — encrypted copies of Aadhaar, PAN, licence, passport and other cards, with barcodes for memberships and expiry reminders.
- **Vault as a password manager** — multiple websites, built-in 2FA code, custom fields, folders, favourites, password history and health; import/export for Bitwarden and browser CSV.

Documents
- **Document Scanner** — multi-page capture, edge correction, clean-up modes, PDF or JPEG output, optional text recognition for search.
- **PDF Tools** — merge, split, rotate, delete, reorder, compress, images↔PDF, protect, remove password, page numbers, watermark, extract text.
- **Image Tools** — resize, compress (also to a target size), convert, crop, rotate, remove metadata, watermark, adjust, batch.

Everyday
- **Voice Recorder** — lossless WAV (48 kHz stereo) or high-quality AAC, keeps recording in the background.
- **Weather** — forecast for any place (needs internet), last forecast kept for offline.
- **Places & Navigation** — saved places handed to your maps app.

## Upgraded

- **Dashboard** — greeting, live clock, one-line summary of the day, tool shortcuts, and a "Running now" strip for an active focus session, safety check-in or voice recording.
- **Notes** — full-screen editor with autosave, undo/redo, Markdown preview with tickable checklists, archive, tag manager, import/export.
- **Tasks** — plain-text quick add, projects and sections, sub-tasks, repeating tasks, Today / Upcoming / Inbox / Completed views.

## What was verified, and what was not

Verified on an Android 14 emulator: 785 unit tests; 24 on-device tests including the database migration; upgrade from signed 1.1.0
with data kept; every tool opened and exercised by an independent tester in the signed release candidate built just before this
one (a PDF really produced and opened, PDF tools run, authenticator codes matched an independent calculation, background
recording, live weather). That pass found one major defect (text recognition dead in the release build). This final build adds the
fix for it and three cosmetic fixes; on this build only receipt reading was re-run (a receipt image was read and parsed correctly)
and the app was installed over the candidate without problems. The full tool pass was not repeated on the final build.
Evidence: `qa/evidence/p2-*.csv`, `qa/defects-p2.md`.

Not verified: anything on a physical phone — real QR scanning, receipt reading on real bills, edge detection on real paper,
recording quality, hand-off to real UPI and maps apps, fingerprint/face. Three cosmetic fixes in this build (PDF merge size label,
notes list preview, wallet form error) were not re-checked on a device. See `docs/KNOWN_ISSUES.md`, section "Added in 1.2.0".

Not possible / not built: NFC tap-to-pay, Dolby Digital recording, official digital IDs, passkeys, autofill, and files in backup or sync.