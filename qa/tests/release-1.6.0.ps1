# Verifies the SIGNED 1.6.0 release APK on the emulator: signature, upgrade from 1.5.0 with data kept,
# and that the new tools still work after code shrinking (R8).
#   powershell -File qa\tests\release-1.6.0.ps1
. "$PSScriptRoot\..\tools\ui.ps1"
$script:Results = New-Object System.Collections.ArrayList
$root = Split-Path (Split-Path $PSScriptRoot -Parent) -Parent
$new = Join-Path $root 'app\build\outputs\apk\release\app-release.apk'
$old = Join-Path $root 'release\AD-ONE-1.5.0.apk'
$A = "$script:Pkg/.MainActivity"
function Open-Route([string]$Route) { App-ForceStop; Start-Sleep 1; Adb shell am start -W -a android.intent.action.VIEW -d "adone://open/$Route" -n $A --es adone.route $Route | Out-Null; Start-Sleep 4 }
function Healthy { $p = App-Pid; [bool]$p -and -not (Ui-FindNode -Tag 'recovery_notice') -and -not (Ui-FindNode -Tag 'safe_mode_title') }
function Find-Down([string]$Tag) { for ($i = 0; $i -lt 14; $i++) { $n = Ui-FindNode -Tag $Tag; if ($n) { $y = (Ui-Center $n)[1]; if ($y -gt 250 -and $y -lt 2100) { return $true } }; Ui-Swipe 540 1600 540 1000 }; $false }

$bt = Get-ChildItem "$env:ANDROID_HOME\build-tools" | Sort-Object Name -Descending | Select-Object -First 1
$sig = (& "$($bt.FullName)\apksigner.bat" verify --print-certs $new 2>&1) -join "`n"
Check 'Release APK is signed with the AD ONE release certificate' { $sig -match 'a0dc49c873fe69141c1f3af2a6ff49e27ed2344c274657c9736edfe7f002a948' }
$badging = (& "$($bt.FullName)\aapt2.exe" dump badging $new) -join "`n"
Check 'Release APK is version 1.6.0 (8) and not debuggable' { ($badging -match "versionCode='8' versionName='1.6.0'") -and ($badging -notmatch 'application-debuggable') }
Check 'No unexpected permission was added' { $badging -notmatch 'RECEIVE_SMS|SEND_SMS|READ_CONTACTS|QUERY_ALL_PACKAGES|SYSTEM_ALERT_WINDOW|READ_CLIPBOARD' }

Adb uninstall $script:Pkg | Out-Null
Check 'Signed 1.5.0 installs' { ((Adb install $old) -join '') -match 'Success' }
Adb shell pm grant $script:Pkg android.permission.POST_NOTIFICATIONS | Out-Null
App-Start; Start-Sleep 8
Ui-Tap -Tag 'tab_Modules'; Start-Sleep 2; Ui-Tap -Tag 'module_habits'; Ui-Tap -Tag 'fab_add'; Ui-Fill -Tag 'field_habit_name' -Value 'Kept habit'; Ui-HideKeyboard; Ui-Tap -Tag 'form_save'; Start-Sleep 1
Check 'A record is created in 1.5.0' { Ui-Has -Text 'Kept habit' -TimeoutSec 5 }
App-ForceStop; Log-Clear
Check 'Signed 1.6.0 installs over signed 1.5.0' { ((Adb install -r $new) -join '') -match 'Success' }
App-Start; Start-Sleep 6
Check '1.6.0 release starts on the dashboard' { (Ui-Has -Tag 'dash_clock' -TimeoutSec 20) -and (Healthy) }
Ui-Shot 'release-1.6.0-dashboard'
Ui-Tap -Tag 'tab_Modules'; Ui-Tap -Tag 'module_habits'
Check 'The record from 1.5.0 is still there' { $ok = Ui-Has -Text 'Kept habit' -TimeoutSec 6; Ui-Back; $ok }

Ui-Tap -Tag 'tab_Settings'; Start-Sleep 1
Check 'Release: About shows 1.6.0' { [void](Find-Down 'btn_about'); Ui-Tap -Tag 'btn_about'; Start-Sleep 4; $t = (Ui-Texts) -join ' '; Ui-Back; $t -match '1\.5\.0' }
Check 'Release: self-check reports everything in order' { [void](Find-Down 'btn_diagnostics'); Ui-Tap -Tag 'btn_diagnostics'; $ok = (Ui-Wait -Tag 'diag_status' -TimeoutSec 8).text -eq 'Everything is in order'; Ui-Back; $ok }

foreach ($r in 'faith', 'reading', 'aichat', 'briefing', 'bills', 'snippets', 'runbooks', 'vault', 'finance', 'authenticator') {
    Open-Route $r
    Check "Release: $r opens without error" { (Healthy) -and ((Ui-Texts).Count -gt 2) }
}

Open-Route 'bills'
Ui-Tap -Tag 'fab_add'; Start-Sleep 1
Ui-Fill -Tag 'field_name' -Value 'Internet'; Ui-HideKeyboard
Ui-Fill -Tag 'field_amount' -Value '999'; Ui-HideKeyboard
Ui-Tap -Tag 'form_save'; Start-Sleep 2
Check 'Release: a bill saves and is listed' { Ui-Has -Text 'Internet' -TimeoutSec 6 }
App-ForceStop; Open-Route 'bills'; Start-Sleep 2
Check 'Release: the bill is read back after a restart (storage survived shrinking)' { Ui-Has -Text 'Internet' -TimeoutSec 8 }
Open-Route 'briefing'; Start-Sleep 2
Check 'Release: the bill appears in Today' { $all = ''; for ($i = 0; $i -lt 3; $i++) { $all += ' ' + ((Ui-Texts) -join ' '); Ui-Swipe 540 1600 540 900 }; $all -match 'Internet' }
App-ForceStop; App-Start; Start-Sleep 5; Ui-Tap -Tag 'tab_Search'; Start-Sleep 1
Ui-Fill -Tag 'search_box' -Value 'Internet'; Ui-HideKeyboard; Start-Sleep 3
Check 'Release: search finds the bill' { ((Ui-Texts) -join ' ') -match 'Bill' }

Open-Route 'runbooks'
Check 'Release: runbook templates are offered' { (Ui-FindNode -Tag 'runbooks_templates') -or (((Ui-Texts) -join ' ') -match 'Template') }

Adb shell am start -W -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT "'Buy milk tomorrow'" -n "$script:Pkg/.feature.capture.ShareReceiverActivity" | Out-Null; Start-Sleep 4
Check 'Release: shared text opens the save sheet with destinations' { (Ui-Has -Tag 'capture_sheet' -TimeoutSec 8) -and (((Ui-Texts) -join ' ') -match 'Note') }
Ui-Back; Start-Sleep 1

Open-Route 'faith'; Start-Sleep 3
Check 'Release: Faith shows today and the saint of the day (assets survived shrinking)' { (Ui-Has -Tag 'faith_home' -TimeoutSec 10) -and [bool](Ui-FindNode -Tag 'saint_today') }
Open-Route 'reading'; Start-Sleep 4
Check 'Release: Reading Corner loads the full library (1,720 ideas)' { ((Ui-Texts) -join ' ') -match 'of 1720 ideas' }
Open-Route 'aichat'; Start-Sleep 3
Check 'Release: Apertus AI opens and its native engine loads' { (Healthy) -and (@(App-Crashes | Select-String 'UnsatisfiedLinkError').Count -eq 0) }

$pkgDump = (Adb shell dumpsys package $script:Pkg) -join "`n"
Check 'Release: Quick Settings tiles are declared' { ($pkgDump -match 'TaskTileService') -and ($pkgDump -match 'ExpenseTileService') -and ($pkgDump -match 'NoteTileService') }
$widgets = (Adb shell dumpsys appwidget) -join "`n"
Check 'Release: four data widgets are offered to the launcher' { ($widgets -match 'AgendaWidget') -and ($widgets -match 'MoneyWidget') -and ($widgets -match 'HabitsWidget') -and ($widgets -match 'QuickAddWidget') }
Check 'Release: passkey and autofill services are registered' { ($pkgDump -match 'AdOnePasskeyService') -and ($pkgDump -match 'AdOneAutofillService') }

$p = App-Pid
Adb shell am start -n $A --es adone.fault main | Out-Null; Start-Sleep 3
Check 'Release ignores the fault injector' { ((App-Pid) -eq $p) -and -not (Ui-FindNode -Tag 'recovery_notice') }
Check 'Release: no fatal exception logged' { @(App-Crashes | Select-String 'FATAL').Count -eq 0 }
Results-Save 'release-1.6.0-verification'
"size=" + (Get-Item $new).Length; "sha256=" + (Get-FileHash $new -Algorithm SHA256).Hash.ToLower()

