# QA2 journey: Calendar & Tasks. ASCII only (PS 5.1); '.' in regexes stands for the middle dot / dash / narrow space.
#   $env:ADONE_SERIAL='emulator-5556'; .\qa\tests\calendar.ps1            # full journey on a clean calendar
#   $env:ADONE_SERIAL='emulator-5556'; .\qa\tests\calendar.ps1 -SkipCreate # events already created by a previous run
param([switch]$SkipCreate, [switch]$FromOffline, [string[]]$PriorOutputs = @())
. "$PSScriptRoot\_qa2-common.ps1"
$script:Results.Clear(); Log-Clear
$log = New-Object System.Collections.ArrayList
$today = [datetime]::ParseExact(((Adb shell date +%Y-%m-%d) -join '').Trim(), 'yyyy-MM-dd', $null)
$inv = [cultureinfo]::InvariantCulture
function PickerDay([datetime]$d) { $d.ToString('MMMM d, yyyy', $inv) }
function DayLbl([datetime]$d) { $d.ToString('ddd, d MMM', $inv) }
function EpochDay([datetime]$d) { [int]($d - [datetime]'1970-01-01').TotalDays }
function MDelta([datetime]$d) { ($d.Year - $today.Year) * 12 + $d.Month - $today.Month }
$tomorrow = $today.AddDays(1); $plus3 = $today.AddDays(3); $yesterday = $today.AddDays(-1)

# Results of an interrupted earlier run (console lines 'PASS  name') can be carried over with -PriorOutputs.
foreach ($po in $PriorOutputs) { Get-Content $po | ForEach-Object { if ($_ -match '^(PASS|FAIL)  (.+?)\s*$') { [void]$script:Results.Add([pscustomobject]@{ Check = $Matches[2]; Result = $Matches[1]; Detail = 'carried over from interrupted run' }) } } }
Qa-OpenModule calendar
if (-not $FromOffline) { Check 'calendar: opens from Modules' { Ui-Has -Text 'Calendar & Tasks' } }

if (-not $SkipCreate -and -not $FromOffline) {
    # ---- invalid input
    Ui-Tap -Tag fab_add
    Qa-Save
    Check 'event: empty title shows error, form stays open' { (Ui-Has -Text 'Title is required') -and (Qa-FormOpen) }
    Ui-Fill field_title 'QA2 Bad event'
    Ui-HideKeyboard
    Qa-SetTime field_start_time 10 0 'PM'
    Qa-SetTime field_end_time 9 0 'PM'
    Qa-Save
    Check 'event: end before start rejected' { (Ui-Has -Text 'End must not be before the start') -and (Qa-FormOpen) }
    Ui-Tap -Tag form_cancel
    Check 'event: nothing saved after invalid attempts' { (Ui-Has -Text 'Nothing in the next 14 days') -and -not (Ui-Has -Text 'QA2 Bad event' -TimeoutSec 1) }

    # ---- timed event tomorrow 10:00-11:30 AM with reminder
    Ui-Tap -Tag fab_add
    Ui-Fill field_title 'QA2 Dentist'
    Ui-HideKeyboard
    Qa-PickDate field_start_date (PickerDay $tomorrow) (MDelta $tomorrow)
    Qa-SetTime field_start_time 10 0 'AM'
    Qa-SetTime field_end_time 11 30 'AM'
    Ui-Fill field_location 'Clinic'
    Qa-Choose field_reminder '10 minutes before'
    Qa-Save
    # ---- all-day event in 3 days
    Ui-Tap -Tag fab_add
    Ui-Fill field_title 'QA2 Holiday'
    Ui-HideKeyboard
    Ui-Tap -Tag switch_all_day
    Check 'event: all-day hides time fields' { -not (Ui-Has -Tag field_start_time -TimeoutSec 1) }
    Qa-PickDate field_start_date (PickerDay $plus3) (MDelta $plus3)
    Qa-Save
    # ---- weekly recurring event starting today 11:00-11:30 PM
    Ui-Tap -Tag fab_add
    Ui-Fill field_title 'QA2 Standup'
    Ui-HideKeyboard
    Qa-SetTime field_start_time 11 0 'PM'
    Qa-SetTime field_end_time 11 30 'PM'
    Qa-Choose field_repeat 'Every week'
    Qa-Save
}

if (-not $FromOffline) {
Ui-Tap -Tag tab_Agenda
$a = Qa-AllText; Ui-ScrollDown; $a += "`n" + (Qa-AllText); Ui-ScrollUp
[void]$log.Add("AGENDA:`n$a")
Check 'event: timed event under "Tomorrow" header' { $a -match ('Tomorrow . ' + [regex]::Escape((DayLbl $tomorrow)) + '[\s\S]*QA2 Dentist') }
Check 'event: timed subtitle shows time range, location, reminder' { $a -match '10:00.AM . 11:30.AM . Clinic . Reminder on' }
Check 'event: all-day event listed "All day" under "in 3 days"' { $a -match ('in 3 days . ' + [regex]::Escape((DayLbl $plus3)) + '[\s\S]*QA2 Holiday\nAll day') }
Check 'event: weekly event listed today with repeat label' { $a -match 'QA2 Standup\n11:00.PM . 11:30.PM . Every week' }
Check 'event: weekly occurrence appears in Agenda 7 days later' { $a -match ('in 7 days . ' + [regex]::Escape((DayLbl $today.AddDays(7))) + '[\s\S]*QA2 Standup') }
Ui-Shot 'qa2-calendar-01-agenda'

# ---- Month tab: occurrences on later weeks
Ui-Tap -Tag tab_Month
foreach ($off in 7, 14, 28) {
    $d = $today.AddDays($off)
    Ui-Tap -Tag month_today
    for ($i = 0; $i -lt (MDelta $d); $i++) { Ui-Tap -Tag month_next }
    Check "month: weekly occurrence marked on +$off days ($(DayLbl $d))" { Ui-Has -Desc ((DayLbl $d) + ', 1 event') -Contains }
}
$d = $today.AddDays(28)
Ui-Tap -Tag ("day_" + (EpochDay $d))
Ui-ScrollDown
$m = Qa-AllText; [void]$log.Add("MONTH +28 selected:`n$m")
Check 'month: selecting the +28 day lists the occurrence with its time' { $m -match 'QA2 Standup\n11:00.PM . 11:30.PM . Every week' }
Ui-ScrollUp
Check 'month: no occurrence on a non-matching weekday (+29 days)' { Ui-Has -Desc ((DayLbl $today.AddDays(29)) + ', nothing scheduled') -Contains }
Ui-Shot 'qa2-calendar-02-month'

# ---- edit event
Ui-Tap -Tag tab_Agenda
Qa-Menu 'QA2 Dentist' 'Edit'
$f = Qa-AllText
Check 'event: edit form prefilled' { ($f -match 'Edit event') -and ($f -match 'QA2 Dentist') -and ($f -match '10:00.AM') -and ($f -match '11:30.AM') }
Ui-Fill field_title 'QA2 Dentist moved'
Ui-HideKeyboard
Qa-SetTime field_end_time 12 0 'PM'
Qa-Save
$a = Qa-AllText
Check 'event: edit applied (title + end time)' { $a -match 'QA2 Dentist moved\n10:00.AM . 12:00.PM . Clinic . Reminder on' }

# ---- tasks
Ui-Tap -Tag tab_Tasks
Ui-Tap -Tag fab_add
Qa-Save
Check 'task: empty title rejected' { (Ui-Has -Text 'Title is required') -and (Qa-FormOpen) }
Ui-Fill field_title 'QA2 Pay rent'
Ui-HideKeyboard
Qa-SetTime field_due_time_sets_a_reminder 9 0 'AM'
Qa-Save
Check 'task: due time without date rejected' { (Ui-Has -Text 'Pick a due date first, or clear the time') -and (Qa-FormOpen) }
Qa-PickDate field_due_date (PickerDay $tomorrow) (MDelta $tomorrow)
Qa-Choose field_priority 'High'
Qa-FillF field_project 'Home'
Qa-Save
$t = Qa-AllText
Check 'task: created with due date/time, priority, project' { $t -match 'QA2 Pay rent\nDue tomorrow, 9:00.AM . High priority . Home' }

Ui-Tap -Tag fab_add
Ui-Fill field_title 'QA2 Old task'
Ui-HideKeyboard
Qa-PickDate field_due_date (PickerDay $yesterday) (MDelta $yesterday)
Qa-Save
Ui-Tap -Tag fab_add
Ui-Fill field_title 'QA2 Today task'
Ui-HideKeyboard
Qa-PickDate field_due_date (PickerDay $today) 0
Qa-Save
$t = Qa-AllText; [void]$log.Add("TASKS:`n$t")
Check 'task: overdue task labelled' { $t -match 'QA2 Old task\nOverdue . was due yesterday' }
$n = [regex]::Match($t, 'Open \((\d+)\)').Groups[1].Value
Check 'tasks: filter chips count Today(1) Overdue(1) Done(0)' { ($t -match 'Today \(1\)') -and ($t -match 'Overdue \(1\)') -and ($t -match 'Done \(0\)') }
Ui-Tap -Text 'Overdue (1)'
$t = Qa-AllText
Check 'tasks: Overdue filter shows only the overdue task' { ($t -match 'QA2 Old task') -and ($t -notmatch 'QA2 Pay rent') }
Ui-Tap -Text 'Today (1)'
$t = Qa-AllText
Check 'tasks: Today filter shows only today task' { ($t -match 'QA2 Today task') -and ($t -notmatch 'QA2 Old task') }
Ui-Tap -Text "Open ($n)"
Ui-Tap -Desc 'Mark QA2 Old task as done'
Start-Sleep 1
$t = Qa-AllText
Check 'task: done toggle moves task out of Open into Done' { ($t -match 'Done \(1\)') -and ($t -match 'Overdue \(0\)') -and ($t -notmatch 'QA2 Old task') }
Ui-Tap -Text 'Done (1)'
$t = Qa-AllText
Check 'task: done task shows "Done today"' { $t -match 'QA2 Old task\nDone today' }
Ui-Tap -Desc 'Mark QA2 Old task as not done'
Check 'task: un-done returns to Overdue' { Ui-Has -Text 'Overdue (1)' }
Ui-Tap -Text "Open ($n)"
Qa-Menu 'QA2 Today task' 'Edit'
Ui-Fill field_title 'QA2 Today task v2'
Qa-Save
Check 'task: edit applied' { Ui-Has -Text 'QA2 Today task v2' }
Ui-Shot 'qa2-calendar-03-tasks'

# ---- rotation inside an open form
Ui-Tap -Tag fab_add
Ui-Fill field_title 'QA2 Rotate me'
Ui-HideKeyboard
Qa-Rotate 1
$rot = Qa-AllText
Qa-Rotate 0
Check 'rotation: typed title survives rotation (landscape and back)' { ($rot -match 'QA2 Rotate me') -and (Ui-Has -Text 'QA2 Rotate me') -and (Qa-FormOpen) }
Ui-HideKeyboard   # the keyboard re-opens after rotation and covers Save/Cancel (see QA2-02)
Ui-Tap -Tag form_cancel
}
Ui-Tap -Tag tab_Tasks

# ---- offline create
Qa-Airplane $true
Ui-Tap -Tag fab_add
Ui-Fill field_title 'QA2 Offline task'
Qa-Save
Check 'offline: task created in airplane mode' { Ui-Has -Text 'QA2 Offline task' }
Qa-Airplane $false

# ---- persistence
App-ForceStop; Qa-OpenModule calendar
$a = Qa-AllText; Ui-ScrollDown; $a += "`n" + (Qa-AllText); Ui-ScrollUp
[void]$log.Add("AGENDA AFTER RESTART:`n$a")
Check 'persistence: events and tasks survive force-stop' { ($a -match 'QA2 Dentist moved') -and ($a -match 'QA2 Standup') -and ($a -match 'QA2 Today task v2') -and ($a -match 'Overdue tasks \(1\)') }

# ---- dashboard + search
$dash = Qa-Dashboard; [void]$log.Add("DASHBOARD:`n$dash")
Check 'dashboard: reflects calendar data' { $dash -match 'QA2|(?i)task|event' }
Ui-Shot 'qa2-calendar-04-dashboard'
$s = Qa-Search 'QA2 Dentist'; [void]$log.Add("SEARCH:`n$s")
Check 'search: finds the event' { $s -match 'QA2 Dentist moved' }

# ---- delete (confirm dialog + series cascade)
Qa-OpenModule calendar
Qa-Menu 'QA2 Standup' 'Delete'
Check 'delete event: confirm dialog explains the whole series is removed' { (Ui-Has -Text 'Delete event?') -and (Ui-Has -Text 'The whole series' -Contains) }
Ui-Tap -Tag dialog_cancel
Check 'delete event: cancel keeps it' { Ui-Has -Text 'QA2 Standup' }
Qa-Menu 'QA2 Standup' 'Delete'; Ui-Tap -Tag dialog_confirm
Check 'delete event: gone from Agenda' { Ui-Gone -Text 'QA2 Standup' }
Ui-Tap -Tag tab_Month
$d = $today.AddDays(14)
for ($i = 0; $i -lt (MDelta $d); $i++) { Ui-Tap -Tag month_next }
Check 'delete event: later occurrences gone too (+14 days)' { Ui-Has -Desc ((DayLbl $d) + ', nothing scheduled') -Contains }
Ui-Tap -Tag tab_Tasks
Qa-Menu 'QA2 Offline task' 'Delete'
Check 'delete task: confirm dialog' { Ui-Has -Text 'Delete task?' }
Ui-Tap -Tag dialog_confirm
Check 'delete task: gone' { Ui-Gone -Text 'QA2 Offline task' }

Check 'calendar: no crash recorded' { Qa-NoCrash }
Qa-SaveText 'qa2-calendar-observed.txt' $log
Results-Save 'journey-calendar'

