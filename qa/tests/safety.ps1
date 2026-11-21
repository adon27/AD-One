# QA2 journey: Safety (contacts, medical profile, check-in, SOS). ASCII only.
#   $env:ADONE_SERIAL='emulator-5556'; .\qa\tests\safety.ps1
. "$PSScriptRoot\_qa2-common.ps1"
$script:Results.Clear(); Log-Clear
$log = New-Object System.Collections.ArrayList
function Focus { ((Adb shell dumpsys window) | Select-String 'mCurrentFocus') -join ' ' }
function SmsCount { ((Adb shell content query --uri content://sms --projection _id) | Select-String 'Row:').Count }
function BackToApp { for ($i = 0; $i -lt 5 -and ((Focus) -notmatch 'com.adone.app'); $i++) { Ui-Back }; App-Start }

Qa-OpenModule safety
Check 'safety: opens from Modules' { Ui-Has -Text 'Safety' }

# ---- SOS with no contacts
Ui-Tap -Tag sos_button
Check 'sos: with no contacts explains and offers to add one' { Ui-Has -Text 'No emergency contacts' }
Ui-Tap -Tag dialog_cancel

# ---- contacts: invalid input
Ui-Tap -Tag tab_Contacts
Ui-Tap -Tag fab_add
Qa-Save
Check 'contact: empty form rejected (name + phone)' { (Ui-Has -Text 'Name is required') -and (Ui-Has -Text 'Phone number is required') -and (Qa-FormOpen) }
Ui-Fill field_name 'QA2 Sister'
Ui-Fill field_phone_number '12'
Qa-Save
Check 'contact: bad phone (too short) rejected' { (Ui-Has -Text 'Enter a valid phone number') -and (Qa-FormOpen) }
Ui-Fill field_phone_number 'abc'
Ui-HideKeyboard
$ph = (Ui-FindNode -Tag field_phone_number).text
[void]$log.Add("phone field after typing letters: '$ph'")
Check 'contact: letters cannot be entered into the phone field' { $ph -notmatch 'abc' }
# rotation
Qa-Rotate 1; $rot = Qa-AllText; Qa-Rotate 0
Check 'rotation: contact form keeps typed name' { ($rot -match 'QA2 Sister') -and (Ui-Has -Text 'QA2 Sister') -and (Qa-FormOpen) }
Qa-FillF field_phone_number '+15550100123'
Qa-FillF field_relation 'Sister'
Qa-Save
$c = Qa-AllText; [void]$log.Add("CONTACTS:`n$c")
Check 'contact: created with priority, relation, phone' { ($c -match 'QA2 Sister') -and ($c -match 'Priority 1 . Sister . \+15550100123') }
Ui-Tap -Tag fab_add
Ui-Fill field_name 'QA2 Dad'
Ui-Fill field_phone_number '5550100456'
Qa-Save
Check 'contact: second contact gets priority 2' { Ui-Has -Text 'Priority 2' -Contains }
Qa-Menu 'QA2 Dad' 'Edit'
Ui-Fill field_name 'QA2 Father'
Qa-Save
Check 'contact: edit applied' { Ui-Has -Text 'QA2 Father' }
Ui-Tap -Desc 'Call QA2 Father'; Start-Sleep 2
$f = Focus; [void]$log.Add("after contact Call: $f")
Check 'contact: call opens dialer, no crash' { ($f -notmatch 'com.adone.app') -and (Qa-NoCrash) }
BackToApp
Ui-Shot 'qa2-safety-01-contacts'

# ---- medical profile
Ui-Tap -Tag tab_Medical
Qa-Choose field_blood_group 'O+'
Ui-Fill field_allergies 'QA2 Peanuts'
Ui-HideKeyboard
Qa-Reveal field_sos_message_text
Ui-Fill field_sos_message_text ''
Ui-HideKeyboard
Qa-Reveal medical_save
Ui-Tap -Tag medical_save
Ui-Swipe 540 1000 540 1500
$m = Qa-AllText
Check 'medical: empty SOS message rejected' { $m -match 'SOS message is required' }
Qa-Reveal field_sos_message_text
Ui-Fill field_sos_message_text 'QA2 please help me'
Ui-HideKeyboard
Qa-Reveal medical_save
Ui-Tap -Tag medical_save
Check 'medical: saved confirmation' { Ui-Has -Text 'Medical profile saved' }
Ui-Shot 'qa2-safety-02-medical'

# ---- persistence
App-ForceStop; Qa-OpenModule safety
$s = Qa-AllText; [void]$log.Add("SOS TAB AFTER RESTART:`n$s")
Check 'persistence: SOS preview uses saved message and lists both contacts' { ($s -match 'QA2 please help me') -and ($s -match 'QA2 Sister, QA2 Father') }
Ui-Tap -Tag tab_Medical
$m = Qa-AllText; [void]$log.Add("MEDICAL AFTER RESTART:`n$m")
Check 'persistence: medical profile survives force-stop' { ($m -match 'O\+') -and ($m -match 'QA2 Peanuts') }

# ---- check-in
Ui-Tap -Tag 'tab_Check-in'
Ui-Tap -Tag checkin_start
Ui-Fill field_duration_minutes '2'
Qa-Save
Check 'check-in: empty label + too-short duration rejected' { (Ui-Has -Text 'Label is required') -and (Ui-Has -Text 'Duration must be between 5 and 1440 minutes') -and (Qa-FormOpen) }
Ui-Fill field_label 'QA2 Walk home'
Ui-Fill field_duration_minutes '5'
Qa-Save
$startAt = Get-Date
$cd1 = (Ui-FindNode -Tag checkin_countdown).text
Check 'check-in: 5-minute countdown running' { (Ui-Has -Text 'CHECK-IN RUNNING') -and ($cd1 -match '^04:[45]\d$') }
$al = (Adb shell dumpsys alarm) | Select-String 'com.adone.app' | Select-Object -First 12
Qa-SaveText 'qa2-safety-checkin-alarm.txt' $al
Check 'check-in: an alarm is registered for the deadline' { [bool]$al }
Ui-Shot 'qa2-safety-03-checkin'
App-ForceStop; Qa-OpenModule safety
Ui-Tap -Tag 'tab_Check-in'
$cd2 = (Ui-FindNode -Tag checkin_countdown).text
$elapsed = [int]((Get-Date) - $startAt).TotalSeconds
[void]$log.Add("countdown before=$cd1 after restart=$cd2 elapsed=${elapsed}s")
Check 'check-in: countdown continues from stored deadline after force-stop' { if ($cd2 -match '^(\d\d):(\d\d)$') { $left = [int]$Matches[1] * 60 + [int]$Matches[2]; [math]::Abs((300 - $elapsed) - $left) -le 6 } else { $false } }
Ui-Tap -Tag checkin_safe
Check 'check-in: "I''m safe" confirms and moves to history' { (Ui-Has -Text 'Marked as safe') -or (Ui-Has -Text 'Confirmed safe' -Contains) }
$h = Qa-AllText; [void]$log.Add("CHECKIN HISTORY:`n$h")
Check 'check-in: history shows SAFE and start button returns' { ($h -match 'Confirmed safe') -and ($h -match 'SAFE') -and (Ui-Has -Tag checkin_start) }
Ui-Tap -Desc 'More options for QA2 Walk home'; Ui-Tap -Text 'Delete'
Check 'check-in: delete history asks for confirmation' { Ui-Has -Text 'Delete check-in?' }
Ui-Tap -Tag dialog_confirm
Check 'check-in: history entry deleted' { Ui-Gone -Text 'QA2 Walk home' }

# ---- SOS: deny location, composer must open prefilled and NOT send
$before = SmsCount
Ui-Tap -Tag tab_SOS
Ui-Tap -Tag sos_button
Check 'sos: confirm dialog says nothing is sent automatically' { (Ui-Has -Text 'Prepare SOS message?') -and (Ui-Has -Text 'Nothing is sent until you press send' -Contains) }
Ui-Tap -Tag dialog_confirm; Start-Sleep 2
$perm = Qa-AllText; [void]$log.Add("AFTER PREPARE SOS (permission prompt expected):`n$perm")
$asked = $perm -match '(?i)location'
Check 'sos: location permission requested' { $asked }
Ui-Shot 'qa2-safety-04-permission'
if ($asked) { if (Ui-Has -Text "Don" -Contains -TimeoutSec 2) { Ui-Tap -Text "Don" -Contains } else { Ui-Tap -Text 'Deny' -Contains } }
Start-Sleep 5
# The emulator's AOSP Messaging app first shows a system 'built for an older version of Android' dialog.
if ((Focus) -match 'DeprecatedTargetSdkVersionDialog') { Ui-Tap -Text 'OK'; Start-Sleep 2 }
$f = Focus; [void]$log.Add("after denying location: $f")
$sms = Qa-AllText; [void]$log.Add("SMS COMPOSER TEXTS:`n$sms")
Ui-Shot 'qa2-safety-05-sms-composer'
Check 'sos: proceeds to SMS app after location denied' { $f -notmatch 'com.adone.app' }
Check 'sos: composer has the message pre-filled' { $sms -match 'QA2 please help me' }
Check 'sos: composer has the contact numbers' { ($sms -match '555.?010.?0123') -or ($sms -match '555.?010.?0456') }
Start-Sleep 3
Check 'sos: nothing was sent automatically (SMS provider row count unchanged)' { (SmsCount) -eq $before }
BackToApp; Start-Sleep 1
$back = Qa-AllText; [void]$log.Add("BACK IN APP AFTER SOS:`n$back")
Check 'sos: app tells user the message has no location' { $back -match 'Location unavailable' }
Check 'sos: app alive after returning' { (Ui-Has -Tag sos_button) -and (Qa-NoCrash) }

# ---- offline: edit a contact
Qa-Airplane $true
Ui-Tap -Tag tab_Contacts
Qa-Menu 'QA2 Father' 'Edit'
Ui-Fill field_relation 'Dad'
Qa-Save
Check 'offline: contact edit works in airplane mode' { Ui-Has -Text 'Dad' -Contains }
Qa-Airplane $false

# ---- dashboard / search
$dash = Qa-Dashboard; [void]$log.Add("DASHBOARD:`n$dash")
$s = Qa-Search 'QA2 Sister'; [void]$log.Add("SEARCH:`n$s")
Check 'search: finds emergency contact' { $s -match 'QA2 Sister' }

# ---- delete contact
Qa-OpenModule safety
Ui-Tap -Tag tab_Contacts
Qa-Menu 'QA2 Father' 'Delete'
Check 'delete contact: confirm dialog' { (Ui-Has -Text 'Delete contact?') -and (Ui-Has -Text 'will no longer receive your SOS message' -Contains) }
Ui-Tap -Tag dialog_confirm
Check 'delete contact: gone' { Ui-Gone -Text 'QA2 Father' }
Ui-Tap -Tag tab_SOS
$s = Qa-AllText
Check 'delete contact: SOS recipients updated' { ($s -match 'QA2 Sister') -and ($s -notmatch 'QA2 Father') }

Check 'safety: no crash recorded' { Qa-NoCrash }
Qa-SaveText 'qa2-safety-observed.txt' $log
Results-Save 'journey-safety'

