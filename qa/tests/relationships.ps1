# QA2 journey: Relationships (people, birthdays, contact log, call/message). ASCII only.
#   $env:ADONE_SERIAL='emulator-5556'; .\qa\tests\relationships.ps1
. "$PSScriptRoot\_qa2-common.ps1"
$script:Results.Clear(); Log-Clear
$inv = [cultureinfo]::InvariantCulture
$today = [datetime]::ParseExact(((Adb shell date +%Y-%m-%d) -join '').Trim(), 'yyyy-MM-dd', $null)
$bday = $today.AddDays(10); $far = $today.AddDays(100)
$log = New-Object System.Collections.ArrayList
function Focus { ((Adb shell dumpsys window) | Select-String 'mCurrentFocus') -join ' ' }

Qa-OpenModule relationships
Check 'relationships: opens, empty state' { (Ui-Has -Text 'Relationships') -and (Ui-Has -Text 'No people yet') }

# ---- invalid input
Ui-Tap -Tag fab_add
Qa-Save
Check 'person: empty name rejected, form stays open' { (Ui-Has -Text 'Name is required') -and (Qa-FormOpen) }
Qa-FillF field_name 'QA2 Asha'
Qa-FillF field_phone 'abc'
Qa-FillF field_email 'bad@'
Qa-FillF field_birthday_day '31'
Qa-Choose field_birthday_month 'February'
Qa-Save
$t = (Qa-AllText); Ui-ScrollUp; $t += "`n" + (Qa-AllText); Ui-Swipe 540 1500 540 900; $t += "`n" + (Qa-AllText)
[void]$log.Add("INVALID FORM:`n$t")
Check 'person: bad phone rejected' { $t -match 'Enter a valid phone number' }
Check 'person: bad email rejected' { $t -match 'Enter a valid email address' }
Check 'person: 31 February rejected' { $t -match 'February has no day 31' }
Check 'person: form still open after invalid save' { Qa-FormOpen }
Ui-Shot 'qa2-relationships-01-invalid'

# ---- rotation inside the open form
Qa-Rotate 1; Start-Sleep 1
$rot = Qa-AllText
Qa-Rotate 0
Ui-ScrollUp; Ui-ScrollUp
Check 'rotation: person form keeps typed name' { ($rot -match 'QA2 Asha' -or (Ui-Has -Text 'QA2 Asha')) -and (Ui-Has -Text 'QA2 Asha') -and (Qa-FormOpen) }

# ---- valid person with a birthday in 10 days
Qa-FillF field_phone '+91 98765 43210'
Qa-FillF field_email 'asha@example.com'
Qa-FillF field_birthday_day ([string]$bday.Day)
Qa-Choose field_birthday_month ($bday.ToString('MMMM', $inv))
Qa-FillF field_birth_year_optional '1990'
Qa-FillF field_keep_in_touch_every_days '7'
Qa-FillF field_notes 'Likes tea'
Qa-Save
Check 'person: saved and listed' { (Ui-Has -Text 'QA2 Asha') -and -not (Qa-FormOpen) }
$people = Qa-AllText; [void]$log.Add("PEOPLE:`n$people")
Check 'person: row shows relation and no contact yet' { $people -match 'Friend . No contact logged yet' }

# second person, birthday far away
Ui-Tap -Tag fab_add
Qa-FillF field_name 'QA2 Bob'
Qa-Choose field_relation 'Colleague'
Qa-FillF field_birthday_day ([string]$far.Day)
Qa-Choose field_birthday_month ($far.ToString('MMMM', $inv))
Qa-Save
Check 'person: second person listed, header counts 2 people' { (Ui-Has -Text 'QA2 Bob') -and (Ui-Has -Text '2 people' -Contains) }

# ---- birthdays tab
Ui-Tap -Tag tab_Birthdays
$b = Qa-AllText; [void]$log.Add("BIRTHDAYS:`n$b")
$turns = $bday.Year - 1990
Check 'birthdays: person within 60 days listed with date, countdown and age' { ($b -match 'QA2 Asha') -and ($b -match ([regex]::Escape($bday.ToString('ddd, d MMM', $inv)) + ' . in 10 days . turns ' + $turns)) }
Check 'birthdays: person outside 60 days not listed' { $b -notmatch 'QA2 Bob' }
Ui-Shot 'qa2-relationships-02-birthdays'

# ---- people search filter
Ui-Tap -Tag tab_People
Ui-Fill field_search_people 'bob'; Ui-HideKeyboard
Check 'people: search filter narrows list' { (Ui-Has -Text 'QA2 Bob') -and -not (Ui-Has -Text 'QA2 Asha' -TimeoutSec 1) }
Ui-Fill field_search_people ''; Ui-HideKeyboard

# ---- person detail + contact log
Ui-Tap -Text 'QA2 Asha'
$d = Qa-AllText; [void]$log.Add("DETAIL:`n$d")
Check 'detail: shows phone, email, birthday, next birthday, notes' { ($d -match '\+91 98765 43210') -and ($d -match 'asha@example.com') -and ($d -match ("$($bday.Day) " + $bday.ToString('MMMM', $inv) + ' 1990')) -and ($d -match 'reminder at 9:00') -and ($d -match 'Likes tea') }
Check 'detail: never-contacted person with keep-in-touch shows state' { $d -match 'Nothing logged yet' }
Ui-Tap -Tag fab_add
Qa-PickDate field_date ($today.AddDays(1).ToString('MMMM d, yyyy', $inv)) $(if ($today.AddDays(1).Month -ne $today.Month) { 1 } else { 0 })
Qa-Save
Check 'interaction: future date rejected' { (Ui-Has -Text 'Date cannot be in the future') -and (Qa-FormOpen) }
Qa-PickDate field_date ($today.ToString('MMMM d, yyyy', $inv)) $(if ($today.AddDays(1).Month -ne $today.Month) { -1 } else { 0 })
Qa-Choose field_kind 'Meeting'
Qa-FillF field_note 'Coffee'
Qa-Save
$d = Qa-AllText; [void]$log.Add("DETAIL AFTER LOG:`n$d")
Check 'interaction: logged and listed' { ($d -match 'Contact log \(1\)') -and ($d -match ('Meeting . ' + [regex]::Escape($today.ToString('ddd, d MMM', $inv)))) -and ($d -match 'Today . Coffee') }
Check 'interaction: last contacted + next due computed (every 7 days -> in 7 days)' { ($d -match 'Today \(') -and ($d -match 'Every 7 days . next contact due in 7 days') }
Ui-Tap -Desc ('More options for Meeting ' + [char]0xB7 + ' ' + $today.ToString('ddd, d MMM', $inv)); Ui-Tap -Text 'Edit'
Qa-FillF field_note 'Coffee and cake'
Qa-Save
Check 'interaction: edit applied' { Ui-Has -Text 'Coffee and cake' -Contains }

# ---- call / message must not crash
Ui-Tap -Tag action_call; Start-Sleep 2
$f = Focus; [void]$log.Add("after Call: $f")
Check 'call: opens another app (dialer) without crashing' { ($f -notmatch 'com.adone.app') -and (Qa-NoCrash) }
$dial = Qa-AllText; [void]$log.Add("DIALER TEXTS:`n$dial")
Ui-Shot 'qa2-relationships-03-dialer'
for ($i = 0; $i -lt 4 -and ((Focus) -notmatch 'com.adone.app'); $i++) { Ui-Back }
App-Start
Ui-Tap -Tag action_message; Start-Sleep 3
$f = Focus; [void]$log.Add("after Message: $f")
Check 'message: opens another app or shows a message, no crash' { (($f -notmatch 'com.adone.app') -or (Ui-Has -Text 'No messaging app' -Contains)) -and (Qa-NoCrash) }
for ($i = 0; $i -lt 5 -and ((Focus) -notmatch 'com.adone.app'); $i++) { Ui-Back }
App-Start
Check 'call/message: app returns to the person screen' { Ui-Has -Tag person_edit }

# ---- edit person from detail
Ui-Tap -Tag person_edit
Qa-FillF field_name 'QA2 Asha Rao'
Qa-Save
Check 'person: edit applied on detail' { Ui-Has -Text 'QA2 Asha Rao' }

# ---- offline: log a contact
Qa-Airplane $true
Ui-Tap -Tag fab_add
Qa-Choose field_kind 'Call'
Qa-FillF field_note 'Offline call'
Qa-Save
Check 'offline: contact logged in airplane mode' { (Ui-Has -Text 'Contact log (2)') -and (Ui-Has -Text 'Offline call' -Contains) }
Qa-Airplane $false
Ui-Shot 'qa2-relationships-04-detail'

# ---- persistence
App-ForceStop; Qa-OpenModule relationships
$people = Qa-AllText; [void]$log.Add("PEOPLE AFTER RESTART:`n$people")
Check 'persistence: people survive force-stop, last contact shown' { ($people -match 'QA2 Asha Rao') -and ($people -match 'QA2 Bob') -and ($people -match 'Last contact today') }
Ui-Tap -Text 'QA2 Asha Rao'
Check 'persistence: contact log survives' { (Ui-Has -Text 'Contact log (2)') -and (Ui-Has -Text 'Coffee and cake' -Contains) }

# ---- delete interaction
Ui-Tap -Desc 'More options for Call' -Contains; Ui-Tap -Text 'Delete'
Check 'delete interaction: confirm dialog' { Ui-Has -Text 'Delete entry?' }
Ui-Tap -Tag dialog_confirm
Check 'delete interaction: removed' { Ui-Has -Text 'Contact log (1)' }

# ---- dashboard / search
$dash = Qa-Dashboard; [void]$log.Add("DASHBOARD:`n$dash")
Check 'dashboard: mentions the upcoming birthday or people' { $dash -match '(?i)birthday|Asha' }
$s = Qa-Search 'Asha'; [void]$log.Add("SEARCH:`n$s")
Check 'search: finds the person' { $s -match 'QA2 Asha Rao' }

# ---- delete person (cascade)
Qa-OpenModule relationships
Ui-Tap -Text 'QA2 Asha Rao'
Ui-Tap -Tag person_delete
Check 'delete person: confirm dialog mentions log and birthday reminder' { (Ui-Has -Text 'Delete person?') -and (Ui-Has -Text 'contact log and birthday reminder' -Contains) }
Ui-Tap -Tag dialog_confirm; Start-Sleep 1
Check 'delete person: returns to list, person gone' { (Ui-Has -Text 'QA2 Bob') -and -not (Ui-Has -Text 'QA2 Asha Rao' -TimeoutSec 1) }
Ui-Tap -Tag tab_Birthdays
Check 'delete person: gone from Birthdays (cascade)' { -not (Ui-Has -Text 'QA2 Asha Rao' -TimeoutSec 1) }
$s = Qa-Search 'Coffee'; [void]$log.Add("SEARCH Coffee after delete:`n$s")
Check 'delete person: contact log no longer searchable (cascade)' { $s -notmatch 'Coffee and cake' }

Check 'relationships: no crash recorded' { Qa-NoCrash }
Qa-SaveText 'qa2-relationships-observed.txt' $log
Results-Save 'journey-relationships'
