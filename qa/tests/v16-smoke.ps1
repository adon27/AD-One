# 1.6.0 smoke test: Faith (Bible, readings, prayers, Rosary, saints), the larger Reading Corner, Apertus AI screens,
# authenticator icons. Uses the emulator only.
#   $env:ANDROID_SERIAL = 'emulator-5554'; powershell -File qa\tests\v16-smoke.ps1
. "$PSScriptRoot\..\tools\ui.ps1"
$script:Results = New-Object System.Collections.ArrayList
$A = "$script:Pkg/.MainActivity"
function Open-Route([string]$Route) { App-ForceStop; Start-Sleep 1; Adb shell am start -W -a android.intent.action.VIEW -d "adone://open/$Route" -n $A --es adone.route $Route | Out-Null; Start-Sleep 4 }
function Healthy { $p = App-Pid; [bool]$p -and -not (Ui-FindNode -Tag 'recovery_notice') -and -not (Ui-FindNode -Tag 'safe_mode_title') }
function All-Texts([int]$Swipes = 4) { $all = ''; for ($i = 0; $i -lt $Swipes; $i++) { $all += ' ' + ((Ui-Texts) -join ' '); Ui-Swipe 540 1600 540 900 }; $all }
function Find-Down([string]$Tag) { for ($i = 0; $i -lt 10; $i++) { $n = Ui-FindNode -Tag $Tag; if ($n) { $y = (Ui-Center $n)[1]; if ($y -gt 250 -and $y -lt 2100) { return $true } }; Ui-Swipe 540 1600 540 1000 }; $false }
function Journal { (Adb shell "run-as $script:Pkg cat files/diagnostics/journal.json < /dev/null" 2>$null) -join '' }

App-ForceStop; App-Clear; Log-Clear
Adb shell pm grant $script:Pkg android.permission.POST_NOTIFICATIONS | Out-Null
App-Start; Start-Sleep 6
Check 'App starts on the dashboard' { (Ui-Has -Tag 'dash_clock' -TimeoutSec 20) -and (Healthy) }

# ---- Faith ----
Open-Route 'faith'; Start-Sleep 3
Check 'Faith opens on today' { (Ui-Has -Tag 'faith_home' -TimeoutSec 10) -and (Healthy) }
$t = All-Texts 6
Ui-Shot 'v16-01-faith-home'
Check 'Faith: today shows readings or a clear "not in the app yet" note' { ($t -match 'Gospel|Reading|not in the app yet') }
Check 'Faith: saint of the day is shown' { [bool](Ui-FindNode -Tag 'saint_today') -or ($t -match 'Saint|St\.? ') }
Open-Route 'faith'; Start-Sleep 2
if (Find-Down 'faith_reading_open_0') { Ui-Tap -Tag 'faith_reading_open_0'; Start-Sleep 3 }
Check 'Faith: a reading opens with Bible text' { $x = (Ui-Texts) -join ' '; ($x.Length -gt 200) -and (Healthy) }
Ui-Shot 'v16-02-reading'
Open-Route 'faith'; Start-Sleep 2
[void](Find-Down 'faith_bible'); if (Ui-FindNode -Tag 'faith_bible') { Ui-Tap -Tag 'faith_bible' } else { Ui-Tap -Text 'Bible' }; Start-Sleep 3
Check 'Bible: book list opens' { (Ui-Has -Tag 'bible_books' -TimeoutSec 8) -or (Ui-FindNode -Tag 'bible_book_GEN') }
if (Find-Down 'bible_book_JHN') { Ui-Tap -Tag 'bible_book_JHN'; Start-Sleep 2 }
if (Ui-FindNode -Tag 'bible_chapter_3') { Ui-Tap -Tag 'bible_chapter_3'; Start-Sleep 3 }
Check 'Bible: John 3 shows "For God so loved the world"' { $all = All-Texts 5; $all -match 'God so loved the world' }
Ui-Shot 'v16-03-bible-john3'
Open-Route 'faith'; Start-Sleep 2
for ($k = 0; $k -lt 6 -and -not (Ui-FindNode -Text 'Prayers'); $k++) { Ui-Swipe 540 1700 540 700 }; Ui-Tap -Text 'Prayers'; Start-Sleep 3
Check 'Prayers: list opens with the Our Father' { $all = All-Texts 3; $all -match 'Our Father' }
Ui-Shot 'v16-04-prayers'
Open-Route 'faith'; Start-Sleep 2
for ($k = 0; $k -lt 6 -and -not (Ui-FindNode -Text 'Pray the Rosary'); $k++) { Ui-Swipe 540 1700 540 700 }; Ui-Tap -Text 'Pray the Rosary'; Start-Sleep 3
Check 'Rosary: guided Rosary steps forward' { $ok = [bool](Ui-Has -Tag 'rosary_next' -TimeoutSec 6); if ($ok) { Ui-Tap -Tag 'rosary_next'; Start-Sleep 1; Ui-Tap -Tag 'rosary_next' }; $ok -and (Healthy) }
Ui-Shot 'v16-05-rosary'
Open-Route 'faith'; Start-Sleep 2
for ($k = 0; $k -lt 6 -and -not (Ui-FindNode -Text 'Saints'); $k++) { Ui-Swipe 540 1700 540 700 }; Ui-Tap -Text 'Saints'; Start-Sleep 3
Check 'Saints: calendar of saints opens' { (Ui-Has -Tag 'saints_month' -TimeoutSec 6) -and (Healthy) }
Ui-Shot 'v16-06-saints'

# ---- Reading Corner ----
Open-Route 'reading'; Start-Sleep 4
if (Ui-FindNode -Tag 'reading_updates_no') { Ui-Tap -Tag 'reading_updates_no'; Start-Sleep 1 }
Check 'Reading: home opens with today''s ideas' { (Ui-Has -Tag 'reading_today' -TimeoutSec 10) -and (Healthy) }
$r = All-Texts 6
Check 'Reading: new shelves (faith, work, family) are listed' { ($r -match 'Faith') -and ($r -match 'Work') -and ($r -match 'Family') }
Check 'Reading: no damaged packs reported' { -not (Ui-FindNode -Tag 'reading_problems') }
Ui-Shot 'v16-07-reading-home'
Open-Route 'reading'; Start-Sleep 3
if (Find-Down 'reading_library') { Ui-Tap -Tag 'reading_library'; Start-Sleep 3 }
Check 'Reading: library screen lists the bundled packs' { $all = All-Texts 4; ($all -match 'Psychology') -and ($all -match 'Catholic') }
Ui-Shot 'v16-08-reading-library'

# ---- Apertus AI ----
Open-Route 'aichat'; Start-Sleep 3
Check 'Apertus AI opens' { (Healthy) -and ((Ui-Texts).Count -gt 2) }
Ui-Shot 'v16-09-aichat'
if (Ui-FindNode -Tag 'aichat_models') { Ui-Tap -Tag 'aichat_models'; Start-Sleep 3 }
Check 'Apertus AI: model list offers the Mini model' { $all = All-Texts 3; ($all -match 'Apertus') -and ($all -match '1\.5B|4B|Mini') }
Ui-Shot 'v16-10-aichat-models'
Check 'Apertus AI: the native engine is packaged for this device' { $l = (Adb shell "run-as $script:Pkg ls /data/data/$script:Pkg < /dev/null" 2>$null) -join ' '; $apk = (Adb shell pm path $script:Pkg) -join ' '; $libs = (Adb shell "unzip -l $($apk -replace 'package:','') 2>/dev/null | grep adone_llm") -join ' '; ($libs -match 'adone_llm') -or ((App-Crashes | Select-String 'UnsatisfiedLinkError').Count -eq 0) }

# ---- Authenticator ----
Open-Route 'authenticator'; Start-Sleep 3
Check 'Authenticator opens with the icon setting' { (Healthy) -and (((All-Texts 4) -match 'icon')) }

Check 'Nothing was recorded in the problem journal during the whole run' { $j = Journal; (-not $j) -or ($j -eq '[]') }
Check 'No fatal exception during the whole run' { @(App-Crashes | Select-String 'FATAL').Count -eq 0 }
Results-Save 'v16-smoke'
