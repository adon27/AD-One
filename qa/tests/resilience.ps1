# Resilience: deliberate faults, damaged files and abrupt stops against the DEBUG build on an emulator.
# The debug build accepts  am start ... --es adone.fault <kind>  (ignored by release builds).
#   powershell -File qa\tests\resilience.ps1
. "$PSScriptRoot\..\tools\ui.ps1"
$script:Results = New-Object System.Collections.ArrayList
$A = "$script:Pkg/.MainActivity"

function Fault([string]$Kind) { Adb shell am start -n $A --es adone.fault $Kind | Out-Null; Start-Sleep -Milliseconds 1500 }
function RunAs { Adb shell run-as $script:Pkg @args }
function Device-Script([string]$Name) {
    # Runs a small script from qa/tools/device inside the app's data directory (debug builds only).
    $local = Join-Path (Join-Path (Split-Path $PSScriptRoot -Parent) 'tools\device') $Name
    if (-not (Test-Path $local)) { throw "missing device script $local" }
    Adb push $local "/data/local/tmp/$Name" | Out-Null
    $out = (Adb shell "run-as $script:Pkg sh /data/local/tmp/$Name < /dev/null") -join ''
    if ($out -notmatch 'done') { throw "device script $Name did not finish: $out" }
}
function Find-Down([string]$Tag) { for ($i = 0; $i -lt 8; $i++) { $n = Ui-FindNode -Tag $Tag; if ($n) { $y = (Ui-Center $n)[1]; if ($y -gt 250 -and $y -lt 2100) { return $true } }; Ui-Swipe 540 1600 540 1000 }; $false }
function Dismiss-Notice { if (Ui-Has -Tag 'recovery_dismiss' -TimeoutSec 2) { Ui-Tap -Tag 'recovery_dismiss' } }
function Journal { (RunAs cat files/diagnostics/journal.json 2>$null) -join '' }
function Fatal { @(Adb logcat -d -b crash 2>$null | Select-String -Pattern 'FATAL EXCEPTION').Count }
function Open-Diagnostics {
    Ui-Tap -Tag 'tab_Settings'; Start-Sleep -Milliseconds 500
    for ($i = 0; $i -lt 12; $i++) { if (Ui-FindNode -Tag 'btn_diagnostics') { break }; Ui-Swipe 540 1700 540 700 }
    Ui-Tap -Tag 'btn_diagnostics'; Start-Sleep -Milliseconds 800
}

if (-not $env:ADONE_SKIP_FAULTS) {

# ---------- 0. clean start ----------
App-ForceStop; App-Clear; Log-Clear
Adb shell pm grant $script:Pkg android.permission.POST_NOTIFICATIONS | Out-Null   # otherwise the first-run prompt covers the app
App-Start; Start-Sleep 3
Check 'Fresh install starts on the dashboard, not in safe mode' { (Ui-Has -Tag 'tab_Dashboard' -TimeoutSec 10) -and -not (Ui-FindNode -Tag 'safe_mode_title') }
Start-Sleep 3
Open-Diagnostics
Check 'Self-check ran at start and reports everything in order' { (Ui-Wait -Tag 'diag_status' -TimeoutSec 8).text -eq 'Everything is in order' }
Check 'A safety copy of the records was made at first start' { Ui-Has -Tag 'diag_copy_0' -TimeoutSec 5 }
Check 'No problems are recorded on a clean install' { for ($i = 0; $i -lt 5; $i++) { if (Ui-FindNode -Tag 'diag_no_problems') { return $true }; Ui-Swipe 540 1700 540 900 }; $false }
Ui-Shot 'resilience-01-diagnostics-clean'
Ui-Back

# ---------- 1. background failures are contained ----------
foreach ($kind in 'thread', 'coroutine', 'oom') {
    $pidBefore = App-Pid
    Fault $kind
    Check "Fault '$kind': same process keeps running" { $p = App-Pid; $p -and $p -eq $pidBefore }
    Check "Fault '$kind': the user is told, in plain words" { Ui-Has -Tag 'recovery_notice' -TimeoutSec 5 }
    Check "Fault '$kind': the app is still usable (tabs respond)" { Dismiss-Notice; Ui-Tap -Tag 'tab_Modules'; (Ui-Has -Tag 'module_finance' -TimeoutSec 5) }
    Ui-Tap -Tag 'tab_Dashboard'
}
Check 'The journal on the phone recorded the out-of-memory fault' { (Journal) -match 'OutOfMemoryError' }

# ---------- 2. main-thread failures: graded response ----------
# The three failures must fall inside one minute, so only quick process checks sit between them.
function Wait-NewPid([string]$Old) { for ($i = 0; $i -lt 40; $i++) { $p = App-Pid; if ($p -and $p -ne $Old) { return $p }; Start-Sleep -Milliseconds 500 }; return $null }
Start-Sleep 1
$p0 = App-Pid
Fault 'main'
Check 'Main-thread exception #1: recovered in the same process' { $p = App-Pid; $p -and $p -eq $p0 }
Check 'Main-thread exception #1: back on the home screen with a notice' { (Ui-Has -Tag 'recovery_notice' -TimeoutSec 6) -and (Ui-FindNode -Tag 'tab_Dashboard') }
Fault 'stack'
$p1 = Wait-NewPid $p0
Check 'Main-thread failure #2 within a minute (stack overflow): clean restart in a NEW process' { [bool]$p1 }
Start-Sleep 4
Fault 'main'
Check 'Failure #3 within a minute: AD ONE opens in safe mode' { Ui-Has -Tag 'safe_mode_title' -TimeoutSec 40 }
Ui-Shot 'resilience-03-safe-mode'
Check 'Safe mode offers retry, safety copies, diagnostics and start-empty' { (Ui-FindNode -Tag 'safe_retry') -and (Ui-FindNode -Tag 'safe_restore_0') -and (Ui-FindNode -Tag 'safe_share') }
Check 'Safe mode survives being closed and reopened' { App-ForceStop; App-Start; Ui-Has -Tag 'safe_mode_title' -TimeoutSec 15 }
Ui-Tap -Tag 'safe_retry'; Start-Sleep 4
Check 'Try again leaves safe mode and the app works' { (Ui-Has -Tag 'tab_Dashboard' -TimeoutSec 20) -and -not (Ui-FindNode -Tag 'safe_mode_title') }
Dismiss-Notice
Check 'After the recoveries a module opens and works' { Ui-Tap -Tag 'tab_Modules'; Ui-Tap -Tag 'module_habits'; $ok = Ui-Has -Tag 'fab_add' -TimeoutSec 6; Ui-Back; Ui-Tap -Tag 'tab_Dashboard'; $ok }

# ---------- 2b. what the user sees after the clean restart ----------
Start-Sleep 62
$q0 = App-Pid
Fault 'main'; Start-Sleep 2; Fault 'main'
$q1 = Wait-NewPid $q0
Check 'Two failures in a minute: restarted in a new process' { [bool]$q1 }
Check 'After the clean restart the home screen is shown with a notice' { (Ui-Has -Tag 'tab_Dashboard' -TimeoutSec 40) -and (Ui-Has -Tag 'recovery_notice' -TimeoutSec 8) }
Ui-Shot 'resilience-02-recovered-notice'
Dismiss-Notice

# ---------- 3. a failure while a screen is being drawn ----------
Start-Sleep 62   # let the one-minute window pass so this counts as a first failure
$p2 = App-Pid
Fault 'compose'
Start-Sleep 2
Check 'Exception while drawing the screen: recovered, same process, home screen' { $p = App-Pid; ($p -eq $p2) -and (Ui-Has -Tag 'tab_Dashboard' -TimeoutSec 8) }
Check 'Exception while drawing the screen: the user is told' { Ui-Has -Tag 'recovery_notice' -TimeoutSec 4 }
Dismiss-Notice
Check 'After a drawing failure the screen is live again (not frozen): tabs and a module respond' { Ui-Tap -Tag 'tab_Modules'; $a = Ui-Has -Tag 'module_finance' -TimeoutSec 5; Ui-Tap -Tag 'module_finance'; $b = Ui-Has -Tag 'nav_back' -TimeoutSec 6; Ui-Back; Ui-Tap -Tag 'tab_Dashboard'; $a -and $b }

# ---------- 4. a failure that repeats on every start reaches safe mode by itself ----------
Start-Sleep 62
Fault 'loop'
Check 'A fault that repeats at every start ends in safe mode without user action' { Ui-Has -Tag 'safe_mode_title' -TimeoutSec 60 }
Check 'No crash dialog was shown at any point' { -not (Ui-FindNode -Text 'AD ONE keeps stopping') -and -not (Ui-FindNode -Text "AD ONE isn't responding") }
Ui-Tap -Tag 'safe_retry'; Start-Sleep 4
Check 'After the cause is gone, Try again starts normally' { Ui-Has -Tag 'tab_Dashboard' -TimeoutSec 12 }
Dismiss-Notice

}

# ---------- 5. records survive all of the above ----------
if (-not $env:ADONE_SKIP_FAULTS) {
Ui-Tap -Tag 'tab_Modules'; Ui-Tap -Tag 'module_habits'; Ui-Tap -Tag 'fab_add'
Ui-Fill -Tag 'field_habit_name' -Value 'Guard habit'; Ui-HideKeyboard; Ui-Tap -Tag 'form_save'; Start-Sleep 1
Check 'A record can be created after the recoveries' { Ui-Has -Text 'Guard habit' -TimeoutSec 5 }
Ui-Back; Ui-Tap -Tag 'tab_Dashboard'
} else { App-ForceStop; App-Start; Start-Sleep 3; Dismiss-Notice }
Open-Diagnostics
Check 'A safety copy can be made on demand' { (Find-Down 'diag_snapshot') -and $(Ui-Tap -Tag 'diag_snapshot'; Start-Sleep 3; $true) }
Check 'Diagnostics lists the handled problems' { Find-Down 'diag_entry' }
Ui-Shot 'resilience-04-diagnostics-after-faults'
Ui-Back

# ---------- 6. damaged records file ----------
App-ForceStop
Device-Script 'damage_db.sh'
Log-Clear
App-Start; Start-Sleep 3
Check 'Damaged database: app starts on the dashboard' { Ui-Has -Tag 'tab_Dashboard' -TimeoutSec 12 }
Check 'Damaged database: notice says the safety copy was put back' { $n = Ui-FindNode -Tag 'recovery_notice'; $n -and ((Ui-Texts) -join ' ') -match 'safety copy' }
Ui-Shot 'resilience-05-database-restored'
Dismiss-Notice
Check 'Damaged database: the damaged file was kept aside, not deleted' { ((RunAs ls files/safety) -join ' ') -match 'damaged-\d+\.db' }
Ui-Tap -Tag 'tab_Modules'; Ui-Tap -Tag 'module_habits'
Check 'Damaged database: the record made before the copy is back' { Ui-Has -Text 'Guard habit' -TimeoutSec 6 }
Ui-Back; Ui-Tap -Tag 'tab_Dashboard'
Check 'Damaged database: no fatal exception in the crash log' { (Fatal) -eq 0 }

# ---------- 7. damaged settings file, damaged journal, damaged guard preferences ----------
App-ForceStop
Device-Script 'damage_settings.sh'
Log-Clear
App-Start; Start-Sleep 3
Check 'Damaged settings, journal and guard preferences: app still starts' { Ui-Has -Tag 'tab_Dashboard' -TimeoutSec 12 }
Check 'Damaged settings: the user is told settings were reset' { ((Ui-Texts) -join ' ') -match 'settings file was unreadable' }
Dismiss-Notice
Check 'Damaged settings: records are untouched' { Ui-Tap -Tag 'tab_Modules'; Ui-Tap -Tag 'module_habits'; $ok = Ui-Has -Text 'Guard habit' -TimeoutSec 6; Ui-Back; $ok }
Check 'Damaged files: no fatal exception in the crash log' { (Fatal) -eq 0 }
Ui-Tap -Tag 'tab_Dashboard'

# ---------- 8. abrupt kill while in use ----------
$pk = App-Pid
Adb shell am kill $script:Pkg | Out-Null; RunAs kill -9 $pk 2>$null | Out-Null; Start-Sleep 1
App-Start; Start-Sleep 3
Check 'After the process is killed outright, the app starts normally with its records' { (Ui-Has -Tag 'tab_Dashboard' -TimeoutSec 12) -and -not (Ui-FindNode -Tag 'safe_mode_title') }

# ---------- 9. missing records file (copies exist) ----------
App-ForceStop
Device-Script 'remove_db.sh'
App-Start; Start-Sleep 3
Dismiss-Notice
Check 'Missing database file: put back from the safety copy' { Ui-Tap -Tag 'tab_Modules'; Ui-Tap -Tag 'module_habits'; $ok = Ui-Has -Text 'Guard habit' -TimeoutSec 6; Ui-Back; $ok }
Ui-Tap -Tag 'tab_Dashboard'

Results-Save 'resilience'
