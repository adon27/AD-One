# Phase 2 smoke tour: Tools tab, every tool opens without crashing, live dashboard, running-now strip.
# The emulator has no real camera scene, microphone input of interest, UPI app or maps app, so this checks
# that screens open, permission prompts and "nothing can handle this" paths do not crash - not that
# scanning / recording / paying actually work. Those need a physical phone.
param([string]$Device = 'emulator-5556', [string]$Apk = "$PSScriptRoot\..\..\app\build\outputs\apk\debug\app-debug.apk", [switch]$NoInstall, [string]$Name = 'phase2-tour-part1')
. "$PSScriptRoot\..\tools\ui.ps1"
$script:Serial = $Device
function Go-Home { App-Start; for ($i = 0; $i -lt 4 -and -not (Ui-Has -Tag 'tab_Settings' -TimeoutSec 2); $i++) { Ui-Back } }
function Open-Tool($route) {
    Go-Home; Ui-Tap -Tag 'tab_Tools'; Ui-Swipe 540 700 540 1900; Ui-Swipe 540 700 540 1900
    for ($i = 0; $i -lt 6; $i++) { $n = Ui-FindNode -Tag "tool_$route"; if ($n -and ((Ui-Center $n)[1] -gt 380) -and ((Ui-Center $n)[1] -lt 2050)) { break }; Ui-Swipe 540 1500 540 1000 }
    Ui-Tap -Tag "tool_$route"; Start-Sleep -Milliseconds 900
}
function Dismiss-Permission { foreach ($t in "Don’t allow", "Don't allow", 'DON’T ALLOW', 'Deny') { if (Ui-Has -Text $t -TimeoutSec 1) { Ui-Tap -Text $t; Start-Sleep -Milliseconds 500; break } } }

if (-not $NoInstall) {
    Adb uninstall $script:Pkg | Out-Null
    Check 'install: build installs' { ((Adb install $Apk 2>&1) -join ' ') -match 'Success' }
}
Adb shell pm grant $script:Pkg android.permission.POST_NOTIFICATIONS | Out-Null
Log-Clear; App-ForceStop; App-Start; Start-Sleep 3

# ---- dashboard ----
Check 'dashboard: live clock is shown' { Ui-Has -Tag 'dash_clock' }
Check 'dashboard: greeting is shown' { (Ui-Texts) -match '^Good (morning|afternoon|evening|night)$' }
Check 'dashboard: quick tool shortcuts are shown' { (Ui-Has -Tag 'quick_upi') -and (Ui-Has -Tag 'quick_receipts') }
Ui-Shot 'p2-dashboard'
Ui-Tap -Tag 'quick_upi'; Start-Sleep 1
Check 'dashboard: quick shortcut opens Scan & Pay' { Ui-Has -Text 'AD ONE opens your UPI app' -Contains -TimeoutSec 5 }
Ui-Shot 'p2-upi-home'

# ---- every tool opens ----
$tools = 'upi', 'receipts', 'authenticator', 'wallet', 'scanner', 'pdftools', 'imagetools', 'recorder', 'weather', 'places'
foreach ($t in $tools) {
    Open-Tool $t
    $texts = (Ui-Texts | Select-Object -First 30) -join ' | '
    Check "tool: $t opens (no crash, real screen)" { (App-Pid) -ne '' -and -not ($texts -match 'STUB') -and (Ui-Has -Desc 'Back' -TimeoutSec 4) }
    "   $texts"
    Ui-Shot "p2-tool-$t"
}
Check 'tools: no crash while opening all ten' { -not (App-Crashes) }

# ---- running-now strip: start a focus session, then look at the dashboard ----
Go-Home; Ui-Tap -Tag 'tab_Modules'; Ui-Swipe 540 1500 540 600; Ui-Swipe 540 1500 540 600
for ($i = 0; $i -lt 4 -and -not (Ui-FindNode -Tag 'module_wellbeing'); $i++) { Ui-Swipe 540 1500 540 900 }
Ui-Tap -Tag 'module_wellbeing'; Ui-Tap -Text 'Focus'
"focus tab: " + ((Ui-Texts | Select-Object -First 25) -join ' | ')
Results-Save $Name
