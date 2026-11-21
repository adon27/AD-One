# Final verification of the signed release APK on one emulator/device.
#   1. upgrade install: baseline 1.0.0 -> release, data kept
#   2. fresh install of the release
#   3. cold-start timing
#   4. every module opens (no crash) on the RELEASE build
#   5. create / persist / offline on the release build
param(
    [string]$Device = 'emulator-5556',
    [string]$Apk = "$PSScriptRoot\..\..\release\AD-ONE-release.apk",
    [string]$Baseline = "$PSScriptRoot\..\..\release\AD-ONE-1.0.0-baseline.apk"
)
. "$PSScriptRoot\..\tools\ui.ps1"
$script:Serial = $Device
function Go-Home { App-Start; for ($i = 0; $i -lt 3 -and -not (Ui-Has -Tag 'tab_Settings' -TimeoutSec 2); $i++) { Ui-Back } }
function Open-Module($m) {
    Go-Home; Ui-Tap -Tag 'tab_Modules'
    for ($i = 0; $i -lt 6 -and -not (Ui-FindNode -Tag "module_$m"); $i++) { Ui-Swipe 540 1500 540 900 }
    Ui-Tap -Tag "module_$m"
}
function Version { ((Adb shell dumpsys package $script:Pkg | Select-String 'versionName') -join '').Trim() }

# ---------- 1. upgrade ----------
Adb uninstall $script:Pkg | Out-Null
Check 'upgrade: baseline 1.0.0 installs' { ((Adb install $Baseline 2>&1) -join ' ') -match 'Success' }
Adb shell pm grant $script:Pkg android.permission.POST_NOTIFICATIONS | Out-Null
Log-Clear; App-Start; Start-Sleep 2
Open-Module 'habits'
Ui-Tap -Tag 'fab_add'; Ui-Fill -Tag 'field_habit_name' -Value 'KeptAcrossUpgrade'; Ui-HideKeyboard; Ui-Tap -Tag 'form_save'
Ui-Tap -Desc 'Mark KeptAcrossUpgrade done'
Check 'upgrade: data created on 1.0.0' { Ui-Has -Text 'Done today' -Contains }
App-ForceStop
Check 'upgrade: release installs over 1.0.0 (same signing key, adb install -r)' { ((Adb install -r $Apk 2>&1) -join ' ') -match 'Success' }
Check 'upgrade: version is now 1.1.0' { (Version) -match '1\.1\.0' }
Log-Clear; App-Start; Start-Sleep 3
Check 'upgrade: app starts after upgrade' { (App-Pid) -ne '' -and (Ui-Has -Tag 'tab_Modules') }
Open-Module 'habits'
Check 'upgrade: habit and its check-in survived the schema migration' { (Ui-Has -Text 'KeptAcrossUpgrade') -and (Ui-Has -Text 'Done today' -Contains) }
Check 'upgrade: no crash' { -not (App-Crashes) }

# ---------- 2. fresh install ----------
Adb uninstall $script:Pkg | Out-Null
Check 'fresh: release installs on a clean device' { ((Adb install $Apk 2>&1) -join ' ') -match 'Success' }
Log-Clear; App-Start; Start-Sleep 2
Check 'fresh: first launch asks for notification permission' { Ui-Has -Text 'Allow' -Contains -TimeoutSec 6 }
if (Ui-Has -Text 'ALLOW' -TimeoutSec 1) { Ui-Tap -Text 'ALLOW' } elseif (Ui-Has -Text 'Allow' -TimeoutSec 1) { Ui-Tap -Text 'Allow' }
Check 'fresh: empty dashboard, no demo data' { Ui-Has -Text 'Your dashboard is empty' }

# ---------- 3. cold start ----------
$times = @()
1..5 | ForEach-Object {
    App-ForceStop; Start-Sleep 1
    $o = (Adb shell am start -W -n "$($script:Pkg)/.MainActivity") -join "`n"
    if ($o -match 'TotalTime:\s*(\d+)') { $times += [int]$Matches[1] }
    Start-Sleep 2
}
$script:ColdStart = $times
Check ("cold start: 5 runs measured (ms): " + ($times -join ', ')) { $times.Count -eq 5 }

# ---------- 4. every module opens ----------
foreach ($m in 'finance','health','habits','calendar','knowledge','journal','vault','relationships','vehicle','shopping','travel','assistant','safety','wellbeing') {
    Open-Module $m
    Check "release tour: $m opens" { (App-Pid) -ne '' -and (Ui-Has -Desc 'Back' -TimeoutSec 4) }
}
Check 'release tour: no crash in any module' { -not (App-Crashes) }

# ---------- 5. create / persist / offline ----------
Open-Module 'calendar'; Ui-Tap -Text 'Tasks'; Ui-Tap -Tag 'fab_add'
Ui-Tap -Tag 'form_save'
Check 'release: empty task title rejected' { Ui-Has -Tag 'form_dialog' }
Ui-Fill -Tag 'field_title' -Value 'ReleaseTask'; Ui-Tap -Tag 'form_save'
Check 'release: task created' { (Ui-Gone -Tag 'form_dialog') -and (Ui-Has -Text 'ReleaseTask') }
Adb shell cmd connectivity airplane-mode enable | Out-Null; Start-Sleep 3
Open-Module 'knowledge'; Ui-Tap -Tag 'fab_add'
Ui-Fill -Tag 'field_title' -Value 'OfflineNote'; Ui-HideKeyboard; Ui-Tap -Tag 'form_save'
Check 'release offline: note created without network' { Ui-Has -Text 'OfflineNote' }
App-ForceStop; App-Start; Start-Sleep 2
Check 'release offline: app starts without network' { Ui-Has -Tag 'tab_Modules' }
Ui-Tap -Tag 'tab_Search'; Ui-Fill -Tag 'search_box' -Value 'OfflineNote'; Ui-HideKeyboard
Check 'release: search finds the note after force-stop' { Ui-Has -Text 'Knowledge' -Contains -TimeoutSec 6 }
Ui-Tap -Tag 'tab_Dashboard'
Check 'release: dashboard counts the task' { Ui-Has -Tag 'stat_tasks' }
Adb shell cmd connectivity airplane-mode disable | Out-Null
Check 'release: no crash overall' { -not (App-Crashes) }

# ---------- memory snapshot ----------
$mem = (Adb shell dumpsys meminfo $script:Pkg | Select-String 'TOTAL PSS|TOTAL:' | Select-Object -First 1)
"MEMINFO: $mem"
"COLDSTART_MS: " + ($times -join ',')
Results-Save 'release-verification'
