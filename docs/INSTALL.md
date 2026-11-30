# AD ONE — Installation

AD ONE is distributed as a signed APK and installed with `adb`. It needs Android 14 (API 34) or newer.

## 1. Prepare the phone

1. Settings → About phone → tap **Build number** seven times to enable Developer options.
2. Settings → System → Developer options → turn on **USB debugging**.
3. Connect the phone by USB and accept the "Allow USB debugging?" prompt.

## 2. Verify the file

The release folder contains `AD-ONE-release.apk` and `AD-ONE-release.apk.sha256`.

```powershell
Get-FileHash .\release\AD-ONE-release.apk -Algorithm SHA256
```

The hash must equal the one in the `.sha256` file. To check the signature:

```powershell
. .\scripts\env.ps1
& "$env:ANDROID_HOME\build-tools\36.0.0\apksigner.bat" verify --print-certs .\release\AD-ONE-release.apk
```

The signer certificate SHA-256 must be
`a0dc49c873fe69141c1f3af2a6ff49e27ed2344c274657c9736edfe7f002a948`.

## 3. Install

```powershell
. .\scripts\env.ps1
adb devices
adb install .\release\AD-ONE-release.apk
```

To update an existing installation and keep your data:

```powershell
adb install -r .\release\AD-ONE-release.apk
```

An update only installs over a copy signed with the same key. If Android reports `INSTALL_FAILED_UPDATE_INCOMPATIBLE`, the installed
copy was signed with a different key (for example a debug build): back up from inside the app, uninstall, install, restore.

## 4. First run

- Allow notifications when asked, otherwise reminders cannot be shown.
- The Vault needs a screen lock (PIN, pattern or password) on the phone.
- Digital Wellbeing → Screen time needs "Usage access": the screen has a button that opens the right Android setting.
- Settings → Backup and restore → **Back up now** creates an encrypted backup file. Choose a passphrase of at least 10 characters
  and keep it safe: without it the backup cannot be opened.

## 5. Uninstall

```powershell
adb uninstall com.adone.app
```

Uninstalling deletes all AD ONE data on the phone. Backup files you saved elsewhere are not touched.

## Building from source

Requirements are installed per-user without changing PATH: a JDK 17 in `%USERPROFILE%\.jdks` and the Android SDK in
`%LOCALAPPDATA%\Android\Sdk` (NDK 28.2.13676358 and CMake 4.1.2 for the on-device AI engine). `local.properties` must contain `sdk.dir=…`.

```powershell
. .\scripts\env.ps1
.\gradlew.bat :app:testDebugUnitTest          # JVM unit tests
.\gradlew.bat :app:connectedDebugAndroidTest  # instrumented tests (needs an emulator or device)
.\scripts\make-keystore.ps1                   # once: creates the signing key OUTSIDE the repo
.\gradlew.bat :app:assembleRelease            # signed release APK in app\build\outputs\apk\release
```

The signing key and its password live in `%USERPROFILE%\.adone-signing\` and are never committed. Back that folder up:
without it you cannot publish an update that installs over an existing AD ONE.
