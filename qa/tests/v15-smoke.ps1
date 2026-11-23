# 1.5.0 smoke test: the new everyday, money, capture and work tools open and survive basic use.
#   powershell -File qa\tests\v15-smoke.ps1
. "$PSScriptRoot\..\tools\ui.ps1"
$script:Results = New-Object System.Collections.ArrayList
$A = "$script:Pkg/.MainActivity"
function Open-Route([string]$Route) { Adb shell am start -W -a android.intent.action.VIEW -d "adone://open/$Route" -n $A --es adone.route $Route | Out-Null; Start-Sleep 4 }
function Healthy { $p = App-Pid; [bool]$p -and -not (Ui-FindNode -Tag 'recovery_notice') -and -not (Ui-FindNode -Tag 'safe_mode_title') }
function Journal { (Adb shell "run-as $script:Pkg cat files/diagnostics/journal.json < /dev/null" 2>$null) -join '' }
function Dumpsys([string]$What) { (Adb shell dumpsys $What) -join "`n" }

App-ForceStop; App-Clear; Log-Clear
Adb shell pm grant $script:Pkg android.permission.POST_NOTIFICATIONS | Out-Null
App-Start; Start-Sleep 6
Check 'App starts on the dashboard' { (Ui-Has -Tag 'dash_clock' -TimeoutSec 20) -and (Healthy) }
Check 'Dashboard offers Today as a quick action' { [bool](Ui-FindNode -Tag 'quick_briefing') }

# ---- every new tool opens from its route ----
$tools = 'briefing', 'bills', 'lend', 'expiry', 'snippets', 'worklog', 'clients', 'runbooks'
foreach ($r in $tools) {
    Open-Route $r
    Check "$r opens without error" { (Healthy) -and ((Ui-Texts).Count -gt 2) }
    Ui-Shot ("v15-tool-" + $r)
}

# ---- bills: add one, it shows in the list, the briefing and the totals ----
Open-Route 'bills'
Ui-Tap -Tag 'fab_add'; Start-Sleep 1
Ui-Fill -Tag 'field_name' -Value 'Internet'; Ui-HideKeyboard
Ui-Fill -Tag 'field_amount' -Value '999'; Ui-HideKeyboard
Ui-Tap -Tag 'form_save'; Start-Sleep 2
Check 'Bills: a new bill is listed' { Ui-Has -Text 'Internet' -TimeoutSec 6 }
Check 'Bills: monthly total reflects it' { ((Ui-Texts) -join ' ') -match '999' }
Ui-Shot 'v15-01-bills'
Check 'Bills: the file is written to the app''s own storage' { ((Adb shell "run-as $script:Pkg ls files/bills < /dev/null") -join ' ') -match 'bills.json' }
Open-Route 'briefing'; Start-Sleep 2
Check 'Today: the bill appears in the briefing' { $all = ''; for ($i = 0; $i -lt 3; $i++) { $all += ' ' + ((Ui-Texts) -join ' '); Ui-Swipe 540 1600 540 900 }; $all -match 'Internet' }
Ui-Shot 'v15-02-briefing'

# ---- search: finds a tool by name and the bill through the hub ----
App-ForceStop; App-Start; Start-Sleep 5; Ui-Tap -Tag 'tab_Search'; Start-Sleep 1
Ui-Fill -Tag 'search_box' -Value 'Internet'; Ui-HideKeyboard; Start-Sleep 3
Check 'Search: finds the bill kept outside the database' { ((Ui-Texts) -join ' ') -match 'Bill' }
Ui-Fill -Tag 'search_box' -Value 'runbook'; Ui-HideKeyboard; Start-Sleep 3
Check 'Search: offers a tool by name' { ((Ui-Texts) -join ' ') -match 'Runbooks' }
Ui-Shot 'v15-03-search'

# ---- runbooks: add a template ----
Open-Route 'runbooks'
Check 'Runbooks: templates are offered' { (Ui-FindNode -Tag 'runbooks_templates') -or (((Ui-Texts) -join ' ') -match 'Template') }

# ---- work log: timer starts and survives a restart ----
Open-Route 'worklog'
Check 'Work log: the timer can be started' { if (Ui-FindNode -Tag 'worklog_timer_start') { Ui-Tap -Tag 'worklog_timer_start'; Start-Sleep 2; Ui-Fill -Tag 'field_client_or_project' -Value 'Acme'; Ui-HideKeyboard; Ui-Tap -Tag 'form_save'; Start-Sleep 2 }; [bool](Ui-Has -Tag 'worklog_timer_stop' -TimeoutSec 6) }
App-ForceStop; Open-Route 'worklog'; Start-Sleep 2
Check 'Work log: a running timer survives the app being closed' { [bool](Ui-Has -Tag 'worklog_timer_stop' -TimeoutSec 8) }
if (Ui-FindNode -Tag 'worklog_timer_discard') { Ui-Tap -Tag 'worklog_timer_discard'; Start-Sleep 1; if (Ui-FindNode -Tag 'dialog_confirm') { Ui-Tap -Tag 'dialog_confirm' } }

# ---- quick capture sheet (what the tiles and the widget open) ----
Adb shell am start -W -n "$script:Pkg/.feature.capture.QuickCaptureActivity" -a com.adone.app.action.QUICK_CAPTURE --es kind task | Out-Null; Start-Sleep 3
Check 'Quick capture is not reachable from outside the app' { -not (Ui-FindNode -Tag 'capture_sheet') }

# ---- share target ----
Adb shell am start -W -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT "'Buy milk tomorrow'" -n "$script:Pkg/.feature.capture.ShareReceiverActivity" | Out-Null; Start-Sleep 4
Check 'Share: text shared from another app opens the save sheet' { [bool](Ui-Has -Tag 'capture_sheet' -TimeoutSec 8) }
Ui-Shot 'v15-04-share'
Check 'Share: destinations for text are offered' { $t = (Ui-Texts) -join ' '; ($t -match 'Note') -and ($t -match 'Task') }
Ui-Back; Start-Sleep 1

# ---- system registrations ----
$pkgDump = Dumpsys "package $script:Pkg"
Check 'Three Quick Settings tiles are declared' { ($pkgDump -match 'TaskTileService') -and ($pkgDump -match 'ExpenseTileService') -and ($pkgDump -match 'NoteTileService') }
$widgets = Dumpsys 'appwidget'
Check 'Four data widgets are offered to the launcher' { ($widgets -match 'AgendaWidget') -and ($widgets -match 'MoneyWidget') -and ($widgets -match 'HabitsWidget') -and ($widgets -match 'QuickAddWidget') }
Check 'Passkey provider service is declared' { $pkgDump -match 'CredentialProviderService|Passkey' }

# ---- settings: backup card shows the new options ----
App-ForceStop; App-Start; Start-Sleep 4; Ui-Tap -Tag 'tab_Settings'; Start-Sleep 1
Check 'Settings: backup card mentions tool data' { $all = ''; for ($i = 0; $i -lt 8; $i++) { $all += ' ' + ((Ui-Texts) -join ' '); Ui-Swipe 540 1700 540 800 }; $all -match 'tool data|Tool data' }

Check 'Nothing was recorded in the problem journal during the whole run' { $j = Journal; (-not $j) -or ($j -eq '[]') }
Check 'No fatal exception during the whole run' { @(App-Crashes | Select-String 'FATAL').Count -eq 0 }
Results-Save 'v15-smoke'
