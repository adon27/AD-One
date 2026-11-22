# Verifies the SIGNED 1.4.0 release APK on the emulator: signature, upgrade from 1.3.0 with data kept,
# and that every new tool still works after code shrinking (R8).
#   powershell -File qa\tests\release-1.4.0.ps1
. "$PSScriptRoot\..\tools\ui.ps1"
$script:Results = New-Object System.Collections.ArrayList
$root = Split-Path (Split-Path $PSScriptRoot -Parent) -Parent
$new = Join-Path $root 'app\build\outputs\apk\release\app-release.apk'
$old = Join-Path $root 'release\AD-ONE-1.3.0.apk'
$A = "$script:Pkg/.MainActivity"
function Open-Route([string]$Route) { Adb shell am start -W -a android.intent.action.VIEW -d "adone://open/$Route" -n $A --es adone.route $Route | Out-Null; Start-Sleep 4 }
function Healthy { $p = App-Pid; [bool]$p -and -not (Ui-FindNode -Tag 'recovery_notice') -and -not (Ui-FindNode -Tag 'safe_mode_title') }
function Find-Down([string]$Tag) { for ($i = 0; $i -lt 12; $i++) { $n = Ui-FindNode -Tag $Tag; if ($n) { $y = (Ui-Center $n)[1]; if ($y -gt 250 -and $y -lt 2100) { return $true } }; Ui-Swipe 540 1600 540 1000 }; $false }

$bt = Get-ChildItem "$env:ANDROID_HOME\build-tools" | Sort-Object Name -Descending | Select-Object -First 1
$sig = (& "$($bt.FullName)\apksigner.bat" verify --print-certs $new 2>&1) -join "`n"
Check 'Release APK is signed with the AD ONE release certificate' { $sig -match 'a0dc49c873fe69141c1f3af2a6ff49e27ed2344c274657c9736edfe7f002a948' }
$badging = (& "$($bt.FullName)\aapt2.exe" dump badging $new) -join "`n"
Check 'Release APK is version 1.4.0 (6) and not debuggable' { ($badging -match "versionCode='6' versionName='1.4.0'") -and ($badging -notmatch 'application-debuggable') }
Check 'Declared permissions include the new ones and nothing unexpected' { ($badging -match 'READ_SMS') -and ($badging -match 'MANAGE_EXTERNAL_STORAGE') -and ($badging -match 'ACCESS_WIFI_STATE') -and ($badging -notmatch 'RECEIVE_SMS|SEND_SMS|READ_CONTACTS|QUERY_ALL_PACKAGES') }

Adb uninstall $script:Pkg | Out-Null
Check 'Signed 1.3.0 installs' { ((Adb install $old) -join '') -match 'Success' }
Adb shell pm grant $script:Pkg android.permission.POST_NOTIFICATIONS | Out-Null
App-Start; Start-Sleep 5
Ui-Tap -Tag 'tab_Modules'; Ui-Tap -Tag 'module_habits'; Ui-Tap -Tag 'fab_add'; Ui-Fill -Tag 'field_habit_name' -Value 'Kept habit'; Ui-HideKeyboard; Ui-Tap -Tag 'form_save'; Start-Sleep 1
Check 'A record is created in 1.3.0' { Ui-Has -Text 'Kept habit' -TimeoutSec 5 }
App-ForceStop; Log-Clear
Check 'Signed 1.4.0 installs over signed 1.3.0' { ((Adb install -r $new) -join '') -match 'Success' }
App-Start; Start-Sleep 6
Check '1.4.0 release starts on the new dashboard' { (Ui-Has -Tag 'dash_clock' -TimeoutSec 20) -and (Healthy) }
Ui-Shot 'release-1.4.0-dashboard'
Check 'The habit from 1.3.0 shows on the dashboard after the upgrade' { ((Ui-Texts) -join ' ') -match 'habit' }
Ui-Tap -Tag 'tab_Modules'; Ui-Tap -Tag 'module_habits'
Check 'The record from 1.3.0 is still there' { $ok = Ui-Has -Text 'Kept habit' -TimeoutSec 6; Ui-Back; $ok }

Ui-Tap -Tag 'tab_Settings'; Start-Sleep 1
Check 'Release: theme and accent can be changed' { Ui-Tap -Tag 'theme_light'; Start-Sleep 1; Ui-Tap -Tag 'accent_cyan'; Start-Sleep 1; $ok = Healthy; Ui-Tap -Tag 'theme_dark'; Ui-Tap -Tag 'accent_blue'; $ok }
Check 'Release: About shows 1.4.0 and developer ADON DOMINIC' { [void](Find-Down 'btn_about'); Ui-Tap -Tag 'btn_about'; Start-Sleep 2; $t = (Ui-Texts) -join ' '; Ui-Back; ($t -match '1\.4\.0') -and ($t -match 'ADON DOMINIC') }
Check 'Release: self-check reports everything in order' { [void](Find-Down 'btn_diagnostics'); Ui-Tap -Tag 'btn_diagnostics'; $ok = (Ui-Wait -Tag 'diag_status' -TimeoutSec 8).text -eq 'Everything is in order'; Ui-Back; $ok }

foreach ($r in 'reading', 'smscapture', 'cleaner', 'nettools', 'ittools', 'webadmin', 'vault', 'finance') {
    Open-Route $r
    Check "Release: $r opens without error" { (Healthy) -and ((Ui-Texts).Count -gt 3) }
}
Open-Route 'reading'
Check 'Release: the reading library loads (asset parsing survived shrinking)' { (Ui-Has -Tag 'reading_today' -TimeoutSec 8) -and (((Ui-Texts) -join ' ') -match 'ideas') }
Open-Route 'news'; if (Ui-Has -Tag 'news_privacy_ok' -TimeoutSec 3) { Ui-Tap -Tag 'news_privacy_ok' }; Start-Sleep 10
Check 'Release: news headlines load from the internet' { Ui-Has -Tag 'news_item_0' -TimeoutSec 25 }
Open-Route 'nettools'; [void](Find-Down 'net_card_ping'); Ui-Tap -Tag 'net_card_ping'; Start-Sleep 2
Ui-Fill -Tag 'net_ping_host' -Value '1.1.1.1'; Ui-HideKeyboard; Ui-Tap -Tag 'net_ping_start'; Start-Sleep 10
Check 'Release: ping to 1.1.1.1 gets replies' { $t = (Ui-Texts) -join ' | '; ($t -match 'Received \| ([1-9]\d*)') -and (Healthy) }
Open-Route 'webadmin'; Ui-Tap -Tag 'web_tab_security'; Start-Sleep 1; Ui-Tap -Tag 'web_tool_tls'; Start-Sleep 2
Ui-Fill -Tag 'web_tool_input' -Value 'example.com'; Ui-HideKeyboard; Ui-Tap -Tag 'web_tool_run'; Start-Sleep 15
Check 'Release: TLS inspection of example.com returns a certificate' { ((Ui-Texts) -join ' ') -match 'Issued by' }
Open-Route 'ittools'
Check 'Release: IT Toolbox hub lists tools' { ((Ui-Texts) -join ' ') -match 'JSON' }

$p = App-Pid
Adb shell am start -n $A --es adone.fault main | Out-Null; Start-Sleep 3
Check 'Release ignores the fault injector' { ((App-Pid) -eq $p) -and -not (Ui-FindNode -Tag 'recovery_notice') }
Check 'Release: autofill service is registered' { ((Adb shell dumpsys package $script:Pkg) -join ' ') -match 'AdOneAutofillService' }
$j = (Adb shell "run-as $script:Pkg cat files/diagnostics/journal.json < /dev/null" 2>$null) -join ''
Check 'Release: no fatal exception logged' { @(App-Crashes | Select-String 'FATAL').Count -eq 0 }
Results-Save 'release-1.4.0-verification'
"size=" + (Get-Item $new).Length; "sha256=" + (Get-FileHash $new -Algorithm SHA256).Hash.ToLower()
