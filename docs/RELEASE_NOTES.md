# AD ONE 1.2.1 — Release Notes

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