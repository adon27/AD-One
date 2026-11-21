# QA2 journey: Digital Wellbeing (usage access, screen time, focus session, limits). ASCII only.
#   $env:ADONE_SERIAL='emulator-5556'; .\qa\tests\wellbeing.ps1
# Precondition for the first two checks: usage access NOT yet granted (the script revokes it first).
. "$PSScriptRoot\_qa2-common.ps1"
$script:Results.Clear(); Log-Clear
$log = New-Object System.Collections.ArrayList
function CdSeconds([string]$t) { if ($t -match '^(?:(\d+):)?(\d\d):(\d\d)$') { [int]$Matches[1] * 3600 + [int]$Matches[2] * 60 + [int]$Matches[3] } else { -1 } }

Adb shell appops set com.adone.app GET_USAGE_STATS default | Out-Null
App-ForceStop
Qa-OpenModule wellbeing
$t = Qa-AllText; [void]$log.Add("NO ACCESS:`n$t")
Check 'wellbeing: opens; without usage access the explanation is shown' { ($t -match 'Digital Wellbeing') -and ($t -match 'Usage access is off') -and ($t -match 'never stored or sent anywhere') -and (Ui-Has -Tag open_usage_access) }
Ui-Shot 'qa2-wellbeing-01-no-access'
Ui-Tap -Tag open_usage_access; Start-Sleep 2
$f = ((Adb shell dumpsys window) | Select-String 'mCurrentFocus') -join ' '
Check 'wellbeing: button opens Android usage-access settings' { $f -match 'settings' }
Adb shell appops set com.adone.app GET_USAGE_STATS allow | Out-Null
Ui-Back; Start-Sleep 1
if (-not (Ui-Has -Text 'Digital Wellbeing' -TimeoutSec 2)) { Ui-Back; App-Start }
Start-Sleep 2
$t = Qa-AllText; [void]$log.Add("AFTER GRANT (returned to screen):`n$t")
Check 'wellbeing: after granting and returning, screen-time numbers appear without restart' { ($t -notmatch 'Usage access is off') -and ($t -match 'Screen time') -and ($t -match 'Last 7 days') }
Ui-Shot 'qa2-wellbeing-02-screen-time'

# ---- goal
Ui-Tap -Text 'Edit goal'
Ui-Fill field_daily_goal_minutes '0'
Qa-Save
$g = Qa-AllText; [void]$log.Add("GOAL 0:`n$g")
Check 'goal: zero rejected, form stays open' { (Qa-FormOpen) -and ($g -match 'must be|greater|between') }
Ui-Fill field_daily_goal_minutes '15'
Qa-Save
Start-Sleep 1
$t = Qa-AllText; [void]$log.Add("GOAL 1 MIN:`n$t")
Check 'goal: saved and reflected (15 minute goal)' { -not (Qa-FormOpen) -and ($t -match '(?i)goal') }

# ---- focus
Ui-Tap -Tag tab_Focus
Ui-Fill field_minutes '0'
Ui-HideKeyboard; Ui-Tap -Tag focus_start
$t = Qa-AllText; [void]$log.Add("FOCUS 0 MIN:`n$t")
Check 'focus: zero minutes rejected' { ($t -match 'must be|greater|between') -and -not (Ui-Has -Tag focus_countdown -TimeoutSec 1) }
Ui-Fill field_label_optional 'QA2 Deep work'
Ui-Fill field_minutes '25'
Ui-HideKeyboard; Ui-Tap -Tag focus_start
$t0 = Get-Date
$c1 = (Ui-Wait -Tag focus_countdown).text
Check 'focus: session starts with ~25:00 countdown' { $s = CdSeconds $c1; $s -le 1500 -and $s -ge 1470 }
$al = (Adb shell dumpsys alarm) | Select-String 'com.adone.app' | Select-Object -First 10
Check 'focus: end-of-session alarm registered' { [bool]$al }
Ui-Shot 'qa2-wellbeing-03-focus'
Ui-Back; App-ForceStop; Start-Sleep 20
Qa-OpenModule wellbeing
Ui-Tap -Tag tab_Focus
$c2 = (Ui-Wait -Tag focus_countdown).text
$el = [int]((Get-Date) - $t0).TotalSeconds
[void]$log.Add("focus countdown start=$c1 after force-stop=$c2 elapsed=${el}s")
Check 'focus: countdown continues from stored start after leaving + force-stop' { [math]::Abs((1500 - $el) - (CdSeconds $c2)) -le 8 }
$wait = 70 - [int]((Get-Date) - $t0).TotalSeconds; if ($wait -gt 0) { Start-Sleep $wait }
Ui-Tap -Tag focus_stop
Check 'focus: stop asks for confirmation' { Ui-Has -Text 'Stop session?' }
Ui-Tap -Tag dialog_confirm; Start-Sleep 1
$t = Qa-AllText; [void]$log.Add("FOCUS AFTER STOP:`n$t")
Check 'focus: stopped session recorded in history as "Stopped early"' { ($t -match 'QA2 Deep work') -and ($t -match 'of 25m . Stopped early') -and ($t -match 'Start a focus session') }
Qa-Menu 'QA2 Deep work' 'Edit'
Ui-Fill field_label_optional 'QA2 Deep work v2'
Qa-Save
Check 'focus: session label edit applied' { Ui-Has -Text 'QA2 Deep work v2' }

# ---- limits
Ui-Tap -Tag tab_Limits
Check 'limits: honest "reports, not locks" notice shown' { Ui-Has -Text 'Limits are reports, not locks' }
Ui-Tap -Tag fab_add
Ui-Fill field_daily_limit_minutes '0'
Qa-Save
$t = Qa-AllText; [void]$log.Add("LIMIT INVALID:`n$t")
Check 'limit: no app + zero minutes rejected' { (Qa-FormOpen) -and ($t -match '(?i)pick|choose|select|required') -and ($t -match 'must be|greater|between') }
Ui-Tap -Tag field_app; Start-Sleep 1
$opt = (Ui-Nodes (Ui-Dump)) | Where-Object { $_.'resource-id' -like 'option_*' } | Select-Object -First 1
$app = $opt.'resource-id'.Substring(7)
[void]$log.Add("limit app chosen: $app")
Ui-Tap -Tag $opt.'resource-id'
Ui-Fill field_daily_limit_minutes '30'
Ui-HideKeyboard
Qa-Rotate 1; $rot = Qa-AllText; Qa-Rotate 0
Check 'rotation: limit form keeps app and minutes' { ($rot -match [regex]::Escape($app)) -and ($rot -match '30') -and (Qa-FormOpen) }
Qa-Save
$t = Qa-AllText; [void]$log.Add("LIMITS:`n$t")
Check 'limit: created and shows usage vs 30m limit' { ($t -match [regex]::Escape($app)) -and ($t -match '30m') }
Qa-Airplane $true
Qa-Menu $app 'Edit'
Ui-Fill field_daily_limit_minutes '45'
Qa-Save
Check 'limit: edit applied (also offline)' { Ui-Has -Text '45m' -Contains }
Qa-Airplane $false
Ui-Shot 'qa2-wellbeing-04-limits'

# ---- persistence
App-ForceStop; Qa-OpenModule wellbeing
Ui-Tap -Tag tab_Limits
Check 'persistence: limit survives force-stop' { (Ui-Has -Text $app) -and (Ui-Has -Text '45m' -Contains) }
Ui-Tap -Tag tab_Focus
Check 'persistence: focus history survives' { Ui-Has -Text 'QA2 Deep work v2' }

# ---- dashboard / search
$dash = Qa-Dashboard; [void]$log.Add("DASHBOARD:`n$dash")
Check 'dashboard: mentions focus / screen time' { $dash -match '(?i)focus|screen time|wellbeing' }

# ---- delete
Qa-OpenModule wellbeing
Ui-Tap -Tag tab_Limits
Qa-Menu $app 'Delete'
Check 'delete limit: confirm dialog' { Ui-Has -Text 'Delete limit?' }
Ui-Tap -Tag dialog_confirm
Check 'delete limit: gone' { Ui-Has -Text 'No limits yet' }
Ui-Tap -Tag tab_Focus
Qa-Menu 'QA2 Deep work v2' 'Delete'
Check 'delete session: confirm dialog' { Ui-Has -Text 'Delete session?' }
Ui-Tap -Tag dialog_confirm
Check 'delete session: gone' { Ui-Gone -Text 'QA2 Deep work v2' }

Check 'wellbeing: no crash recorded' { Qa-NoCrash }
Qa-SaveText 'qa2-wellbeing-observed.txt' $log
Results-Save 'journey-wellbeing'
