# QA2 journey: Assistant (quick add, reminders CRUD, inbox -> task). ASCII only on purpose (PS 5.1).
#   $env:ADONE_SERIAL='emulator-5556'; .\qa\tests\assistant.ps1
param([switch]$FromForm, [switch]$FromTail, [string[]]$PriorOutputs = @())
. "$PSScriptRoot\_qa2-common.ps1"
$script:Results.Clear(); Log-Clear
foreach ($po in $PriorOutputs) { Get-Content $po | ForEach-Object { if ($_ -match '^(PASS|FAIL)  (.+?)\s*$') { [void]$script:Results.Add([pscustomobject]@{ Check = $Matches[2]; Result = $Matches[1]; Detail = 'carried over from interrupted run' }) } } }
$inv = [cultureinfo]::InvariantCulture
$today = [datetime]::ParseExact(((Adb shell date +%Y-%m-%d) -join '').Trim(), 'yyyy-MM-dd', $null)
$tomorrow = $today.AddDays(1)
$log = New-Object System.Collections.ArrayList

function Quick([string]$phrase) {
    Ui-Fill field_quick_add $phrase
    Ui-HideKeyboard
    Start-Sleep -Milliseconds 500
    $x = Ui-Dump
    $t = (Ui-FindNode -Tag quick_title -Xml $x).text
    $p = (Ui-FindNode -Tag quick_preview -Xml $x).text
    [void]$log.Add("PHRASE: $phrase`n  title  : $t`n  preview: $p")
    return @{ Title = $t; Preview = $p }
}

Qa-OpenModule assistant
if (-not $FromForm -and -not $FromTail) {
Check 'assistant: opens from Modules' { Ui-Has -Text 'Assistant' }
$first = Qa-AllText
[void]$log.Add("FIRST SCREEN:`n$first")
Check 'assistant: no "Notifications are off" warning (permission state)' { $first -notmatch 'Notifications are off' }
Check 'assistant: no "Exact alarms are not allowed" warning' { $first -notmatch 'Exact alarms are not allowed' }

# ---- quick add phrases
$q = Quick 'in 3 min drink water'
Check 'quick add: "in 3 min drink water" parsed as today + title' { ($q.Title -match '(?i)drink water') -and ($q.Preview -match 'Today, \d+:\d\d.[AP]M . once') }
$expected = (Get-Date).AddMinutes(3)
Ui-Tap -Tag quick_save
Check 'quick add: snackbar confirms "Reminder set"' { Ui-Has -Text 'Reminder set' -Contains }
Start-Sleep 4

$q = Quick 'tomorrow 6pm call mom'
Check 'quick add: "tomorrow 6pm call mom" -> Tomorrow, 6:00 PM' { ($q.Title -match '(?i)call mom') -and ($q.Preview -match 'Tomorrow, 6:00.PM') }
Ui-Tap -Tag quick_save; Start-Sleep 4

$q = Quick 'every monday 9am standup'
Check 'quick add: "every monday 9am standup" -> weekly, 9:00 AM, Monday' { ($q.Title -match '(?i)standup') -and ($q.Preview -match '9:00.AM') -and ($q.Preview -match 'Every week') }
Ui-Tap -Tag quick_save; Start-Sleep 4

$q = Quick 'QA2 buy milk'
Check 'quick add: text without time offers Inbox, schedules nothing' { ($q.Preview -match 'could not find a time') -and (Ui-Has -Tag quick_inbox) -and -not (Ui-Has -Tag quick_save -TimeoutSec 1) }
Ui-Tap -Tag quick_inbox
Check 'quick add: "Saved to Inbox" + Inbox badge' { (Ui-Has -Text 'Saved to Inbox.') -or (Ui-Has -Text 'Inbox (1)') }
Start-Sleep 4

$q = Quick 'yesterday 5pm QA2 past thing'
[void]$log.Add("past phrase handled as: " + $q.Preview)
Check 'quick add: "yesterday 5pm ..." is not accepted as a reminder for today (QA2-03)' { ($q.Preview -notmatch '^Today') -or -not (Ui-Has -Tag quick_save -TimeoutSec 1) }
$q = Quick '31 feb 9am QA2 bad date'
Check 'quick add: impossible date (31 feb) rejected with a reason' { ($q.Preview -match 'not a real date') -and -not (Ui-Has -Tag quick_save -TimeoutSec 1) }
Ui-Fill field_quick_add ''
Ui-HideKeyboard

Ui-ScrollDown
$todayTab = Qa-AllText
Check 'today tab: "Reminders due today" lists the 3-minute reminder' { ($todayTab -match 'Reminders due today \(1\)') -and ($todayTab -match '(?i)drink water') }
} elseif (-not $FromTail) {
    # resumed run: the reminders already exist; re-check the parser previews without saving anything
    $q = Quick 'in 30 min drink water'
    Check 'quick add: "in 30 min drink water" parsed as today + title' { ($q.Title -match '(?i)drink water') -and ($q.Preview -match 'Today, \d+:\d\d.[AP]M . once') }
    $q = Quick 'yesterday 5pm QA2 past thing'
    [void]$log.Add("past phrase handled as: " + $q.Title + ' / ' + $q.Preview)
    Check 'quick add: "yesterday 5pm ..." is not accepted as a reminder for today (QA2-03)' { ($q.Preview -notmatch '^Today') -or -not (Ui-Has -Tag quick_save -TimeoutSec 1) }
    $q = Quick '31 feb 9am QA2 bad date'
    Check 'quick add: impossible date (31 feb) rejected with a reason' { ($q.Preview -match 'not a real date') -and -not (Ui-Has -Tag quick_save -TimeoutSec 1) }
    Ui-Fill field_quick_add ''
    Ui-HideKeyboard
}
if (-not $FromTail) {
Ui-ScrollUp
Ui-Shot 'qa2-assistant-01-today'

Ui-Tap -Tag tab_1
$rem = Qa-AllText
[void]$log.Add("REMINDERS TAB:`n$rem")
# the 3-minute reminder may already have fired (then it is listed under Completed as Done)
Check 'reminders: all quick-add reminders listed (3-min one upcoming or already fired+done)' { ($rem -match '(?i)drink water') -and ($rem -match '(?i)call mom') -and ($rem -match '(?i)standup') }
$up = [int][regex]::Match($rem, 'Upcoming \((\d+)\)').Groups[1].Value
Check 'reminders: tomorrow 6pm computed date correct' { $rem -match ([regex]::Escape($tomorrow.ToString('MMM d, yyyy', $inv)) + ', 6:00.PM') }
$nextMon = $today; do { $nextMon = $nextMon.AddDays(1) } while ($nextMon.DayOfWeek -ne 'Monday')
Check 'reminders: every monday 9am lands on next Monday' { $rem -match ([regex]::Escape($nextMon.ToString('MMM d, yyyy', $inv)) + ', 9:00.AM . Every week') }
if (-not $FromForm) { Check 'reminders: "in 3 min" time within 1 min of expectation' { ($rem -match [regex]::Escape($expected.ToString('h:mm', $inv))) -or ($rem -match [regex]::Escape($expected.AddMinutes(-1).ToString('h:mm', $inv))) -or ($rem -match [regex]::Escape($expected.AddMinutes(1).ToString('h:mm', $inv))) } }

# ---- reminder form: invalid input
Ui-Tap -Tag fab_add
Qa-Save
Check 'reminder: empty form rejected (title + time errors), stays open' { (Ui-Has -Text 'Title is required') -and (Ui-Has -Text 'Pick a time') -and (Qa-FormOpen) }
Ui-Fill field_title 'QA2 Vitamins'
Ui-HideKeyboard
Qa-SetTime field_time 12 5 'AM'
Qa-Save
Check 'reminder: time in the past rejected' { (Ui-Has -Text 'Pick a time in the future') -and (Qa-FormOpen) }
# ---- rotation with typed text
Qa-Rotate 1
$rot = Qa-AllText
Qa-Rotate 0
Check 'rotation: reminder form keeps typed title' { ($rot -match 'QA2 Vitamins') -and (Ui-Has -Text 'QA2 Vitamins') -and (Qa-FormOpen) }
# ---- valid create (title kept from the invalid attempt)
Ui-HideKeyboard
Ui-Fill field_note 'with food'
Ui-HideKeyboard
Qa-PickDate field_date ($tomorrow.ToString('MMMM d, yyyy', $inv)) (($tomorrow.Year - $today.Year) * 12 + $tomorrow.Month - $today.Month)
Qa-SetTime field_time 8 15 'AM'
Qa-Choose field_repeat 'Every day'
Qa-Save
$rem = Qa-AllText
Check 'reminder: created with date/time/repeat/note' { ($rem -match 'QA2 Vitamins') -and ($rem -match ([regex]::Escape($tomorrow.ToString('MMM d, yyyy', $inv)) + ', 8:15.AM . Every day . with food')) -and ($rem -match ('Upcoming \(' + ($up + 1) + '\)')) }
# ---- edit
Qa-Menu 'QA2 Vitamins' 'Edit'
Ui-Fill field_title 'QA2 Vitamins D'
Qa-Save
Check 'reminder: edit applied' { Ui-Has -Text 'QA2 Vitamins D' }
# ---- done / reopen
Ui-Tap -Desc 'Mark QA2 Vitamins D as done'
Check 'reminder: mark done moves to Completed' { $r2 = Qa-AllText; ($r2 -match ('Upcoming \(' + $up + '\)')) -and ($r2 -match 'QA2 Vitamins D\nDone') }
Ui-Tap -Desc 'Mark QA2 Vitamins D as not done'
Check 'reminder: reopen returns to Upcoming' { Ui-Has -Text ('Upcoming (' + ($up + 1) + ')') }
Ui-Shot 'qa2-assistant-02-reminders'

# ---- inbox
Ui-Tap -Tag tab_2
Check 'inbox: quick-add item present' { Ui-Has -Text 'QA2 buy milk' }
Ui-Tap -Tag fab_add
Qa-Save
Check 'inbox: empty capture rejected' { (Ui-Has -Text 'Text is required') -and (Qa-FormOpen) }
Ui-Fill field_text 'QA2 Renew passport'
Qa-Save
Check 'inbox: captured' { (Ui-Has -Text 'QA2 Renew passport') -and (Ui-Has -Text 'To process (2)') }
Qa-Menu 'QA2 Renew passport' 'Edit'
Ui-Fill field_text 'QA2 Renew passport soon'
Qa-Save
Check 'inbox: edit applied' { Ui-Has -Text 'QA2 Renew passport soon' }
Qa-Menu 'QA2 Renew passport soon' 'Convert to task'
Check 'inbox: convert to task confirms' { Ui-Has -Text 'Task created in Calendar & Tasks.' }
Start-Sleep 1
$inbox = Qa-AllText
[void]$log.Add("INBOX AFTER CONVERT:`n$inbox")
Check 'inbox: converted item marked processed' { $inbox -match 'Processed \(1\)' }
Ui-Shot 'qa2-assistant-03-inbox'

# ---- offline edit
Qa-Airplane $true
Ui-Tap -Tag fab_add
Ui-Fill field_text 'QA2 Offline thought'
Qa-Save
Check 'offline: inbox capture works in airplane mode' { Ui-Has -Text 'QA2 Offline thought' }
Qa-Airplane $false

# ---- persistence
App-ForceStop; Qa-OpenModule assistant
Ui-Tap -Tag tab_1
$rem = Qa-AllText
Check 'persistence: reminders survive force-stop' { ($rem -match 'QA2 Vitamins D') -and ($rem -match '(?i)call mom') -and ($rem -match '(?i)standup') }
Ui-Tap -Tag tab_2
Check 'persistence: inbox survives force-stop' { (Ui-Has -Text 'QA2 buy milk') -and (Ui-Has -Text 'QA2 Offline thought') }
}

# ---- converted task visible in Calendar -> Tasks
Qa-OpenModule calendar
Ui-Tap -Tag tab_Tasks
Check 'calendar: task converted from inbox is listed in Tasks' { Ui-Has -Text 'QA2 Renew passport soon' }
Ui-Shot 'qa2-assistant-04-converted-task'

# ---- dashboard / search
$dash = Qa-Dashboard; [void]$log.Add("DASHBOARD:`n$dash")
Check 'dashboard: mentions reminders' { $dash -match '(?i)reminder' }
$s = Qa-Search 'Vitamins'; [void]$log.Add("SEARCH Vitamins:`n$s")
Check 'search: finds the reminder' { $s -match 'QA2 Vitamins D' }

# ---- delete
Qa-OpenModule assistant
Ui-Tap -Tag tab_1
Qa-Menu 'QA2 Vitamins D' 'Delete'
Check 'delete reminder: confirm dialog' { (Ui-Has -Text 'Delete reminder?') -and (Ui-Has -Text 'will not notify you' -Contains) }
Ui-Tap -Tag dialog_confirm
Check 'delete reminder: gone' { Ui-Gone -Text 'QA2 Vitamins D' }
Ui-Tap -Tag tab_2
Qa-Menu 'QA2 Offline thought' 'Delete'
Check 'delete inbox item: confirm dialog' { Ui-Has -Text 'Delete item?' }
Ui-Tap -Tag dialog_confirm
Check 'delete inbox item: gone' { Ui-Gone -Text 'QA2 Offline thought' }

Check 'assistant: no crash recorded' { Qa-NoCrash }
Qa-SaveText 'qa2-assistant-observed.txt' $log
Results-Save 'journey-assistant'


