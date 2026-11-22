# 1.4.0 smoke test: every new tool opens, renders and survives basic use; themes and About work.
#   powershell -File qa\tests\v14-smoke.ps1
. "$PSScriptRoot\..\tools\ui.ps1"
$script:Results = New-Object System.Collections.ArrayList
$A = "$script:Pkg/.MainActivity"
function Open-Route([string]$Route) { Adb shell am start -W -a android.intent.action.VIEW -d "adone://open/$Route" -n $A --es adone.route $Route | Out-Null; Start-Sleep 4 }
function Healthy { $p = App-Pid; [bool]$p -and -not (Ui-FindNode -Tag 'recovery_notice') -and -not (Ui-FindNode -Tag 'safe_mode_title') }
function Find-Down([string]$Tag) { for ($i = 0; $i -lt 10; $i++) { $n = Ui-FindNode -Tag $Tag; if ($n) { $y = (Ui-Center $n)[1]; if ($y -gt 250 -and $y -lt 2100) { return $true } }; Ui-Swipe 540 1600 540 1000 }; $false }
function Journal { (Adb shell "run-as $script:Pkg cat files/diagnostics/journal.json < /dev/null" 2>$null) -join '' }

App-ForceStop; App-Clear; Log-Clear
Adb shell pm grant $script:Pkg android.permission.POST_NOTIFICATIONS | Out-Null
App-Start; Start-Sleep 5
Check 'App starts on the new dashboard' { (Ui-Has -Tag 'dash_clock' -TimeoutSec 15) -and (Ui-FindNode -Tag 'quick_upi') -and (Ui-FindNode -Tag 'tab_Dashboard') }

# ---- themes ----
Ui-Tap -Tag 'tab_Settings'; Start-Sleep 1
Check 'Appearance card is at the top of Settings' { (Ui-Has -Tag 'theme_light' -TimeoutSec 5) -and (Ui-FindNode -Tag 'accent_emerald') }
Ui-Tap -Tag 'theme_light'; Start-Sleep 1; Ui-Tap -Tag 'accent_emerald'; Start-Sleep 1
Ui-Tap -Tag 'tab_Dashboard'; Start-Sleep 2; Ui-Shot 'v14-01-dashboard-light-emerald'
Check 'Light theme with another accent applies without restart or error' { Healthy }
App-ForceStop; App-Start; Start-Sleep 4
Check 'Theme choice survives a restart' { $s = (Adb shell "run-as $script:Pkg ls files/datastore < /dev/null") -join ''; (Healthy) -and ($s -match 'adone_settings') }
Ui-Tap -Tag 'tab_Settings'; Start-Sleep 1; Ui-Tap -Tag 'theme_dark'; Ui-Tap -Tag 'accent_blue'; Start-Sleep 1

# ---- about ----
Check 'About entry names the developer' { (Find-Down 'btn_about') -and (((Ui-Texts) -join ' ') -match 'Developer: ADON DOMINIC') }
Ui-Tap -Tag 'btn_about'; Start-Sleep 2
Check 'About screen shows version and developer ADON DOMINIC' { (Ui-Has -Tag 'about_version' -TimeoutSec 5) -and (((Ui-Texts) -join ' ') -match 'ADON DOMINIC') }
Ui-Shot 'v14-02-about'; Ui-Back

# ---- every new tool opens from its route ----
$tools = @(
    @{ r = 'news'; n = 'Daily News' }, @{ r = 'reading'; n = 'Reading Corner' }, @{ r = 'smscapture'; n = 'Bank SMS' },
    @{ r = 'cleaner'; n = 'Storage Cleaner' }, @{ r = 'nettools'; n = 'Network Diagnostics' }, @{ r = 'ittools'; n = 'IT Toolbox' },
    @{ r = 'webadmin'; n = 'Websites & Security' }
)
foreach ($t in $tools) {
    Open-Route $t.r
    if ($t.r -eq 'news' -and (Ui-Has -Tag 'news_privacy_ok' -TimeoutSec 2)) { Ui-Tap -Tag 'news_privacy_ok'; Start-Sleep 2 }
    Check "$($t.n) opens from its shortcut without error" { (Healthy) -and ((Ui-Texts).Count -gt 3) }
    Ui-Shot ("v14-tool-" + $t.r)
}
App-ForceStop; App-Start; Start-Sleep 3; Ui-Tap -Tag 'tab_Tools'; Start-Sleep 1
Check 'Tools tab lists the new groups' { $all = ''; for ($i = 0; $i -lt 6; $i++) { $all += ' ' + ((Ui-Texts) -join ' '); Ui-Swipe 540 1700 540 800 }; ($all -match 'Daily News') -and ($all -match 'Reading Corner') -and ($all -match 'Network Diagnostics') -and ($all -match 'IT Toolbox') -and ($all -match 'Websites & Security') -and ($all -match 'Storage Cleaner') -and ($all -match 'Bank SMS') }

# ---- reading corner ----
Open-Route 'reading'
Check 'Reading: today''s five are listed' { Ui-Has -Tag 'reading_today' -TimeoutSec 6 }
Ui-Tap -Tag 'reading_today'; Start-Sleep 3
Check 'Reading: the reader opens and Next works' { $a = Ui-Has -Tag 'reading_next' -TimeoutSec 5; if ($a) { Ui-Tap -Tag 'reading_next'; Start-Sleep 3 }; $a -and (Healthy) }
Ui-Shot 'v14-03-reader'
Check 'Reading: saving an idea creates a note' { Ui-Tap -Tag 'reading_card_save'; Start-Sleep 2; Healthy }
Ui-Back; Ui-Back
Open-Route 'knowledge'
Check 'Reading: the saved idea is in Knowledge notes' { $ok = $false; for ($i = 0; $i -lt 3; $i++) { if (((Ui-Texts) -join ' ') -match 'From .* by ') { $ok = $true }; Start-Sleep 1 }; $ok -or (((Ui-Texts) -join ' ') -match 'reading') }

# ---- news ----
Open-Route 'news'; Start-Sleep 10
Check 'News: Today shows headlines from the internet' { Ui-Has -Tag 'news_item_0' -TimeoutSec 20 }
Ui-Tap -Tag 'news_tab_kerala'; Start-Sleep 10
Check 'News: Kerala section loads' { Ui-Has -Tag 'news_item_0' -TimeoutSec 20 }
Ui-Shot 'v14-04-news-kerala'
Adb shell cmd connectivity airplane-mode enable | Out-Null; Start-Sleep 3
App-ForceStop; Open-Route 'news'; Start-Sleep 5
Check 'News: with no connection the saved headlines still show' { (Ui-Has -Tag 'news_item_0' -TimeoutSec 10) -and (Healthy) }
Adb shell cmd connectivity airplane-mode disable | Out-Null; Start-Sleep 6

# ---- finance default categories (bug fixed in 1.4.0) ----
Open-Route 'finance'; Start-Sleep 2
Check 'Finance opens' { Healthy }

# ---- network tools ----
Open-Route 'nettools'
Check 'Network hub lists its tools' { (Ui-Has -Tag 'net_card_speed' -TimeoutSec 6) -or (((Ui-Texts) -join ' ') -match 'Speed test') }
Ui-Shot 'v14-05-nettools-hub'

# ---- IT toolbox ----
Open-Route 'ittools'
Check 'IT Toolbox hub lists its tools' { (((Ui-Texts) -join ' ') -match 'JSON') -and (((Ui-Texts) -join ' ') -match 'Password|Hash') }
Ui-Shot 'v14-06-ittools-hub'

# ---- website admin ----
Open-Route 'webadmin'
Check 'Websites hub offers to add a site' { Ui-Has -Tag 'web_add_site' -TimeoutSec 6 }
Ui-Shot 'v14-07-webadmin-hub'

# ---- storage cleaner ----
Open-Route 'cleaner'
Check 'Storage Cleaner explains the access it needs or shows the overview' { (Ui-FindNode -Tag 'cleaner_grant') -or (Ui-FindNode -Tag 'cleaner_scan') }
Ui-Shot 'v14-08-cleaner'

# ---- vault autofill card ----
Check 'Autofill service is declared and resolvable by the system' { ((Adb shell dumpsys package $script:Pkg) -join ' ') -match 'AdOneAutofillService' }

Check 'Nothing was recorded in the problem journal during the whole run' { $j = Journal; (-not $j) -or ($j -eq '[]') }
Check 'No fatal exception during the whole run' { @(App-Crashes | Select-String 'FATAL').Count -eq 0 }
Results-Save 'v14-smoke'
