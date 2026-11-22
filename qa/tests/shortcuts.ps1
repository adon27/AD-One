# Home-screen shortcuts and widget, through the real launcher on the emulator.
#   powershell -File qa\tests\shortcuts.ps1
. "$PSScriptRoot\..\tools\ui.ps1"
$script:Results = New-Object System.Collections.ArrayList
$A = "$script:Pkg/.MainActivity"
function Confirm-Pin {
    # The launcher's own confirmation sheet.
    foreach ($t in 'Add to home screen', 'Add automatically', 'Add to Home screen', 'ADD AUTOMATICALLY', 'Add') {
        if (Ui-Has -Text $t -TimeoutSec 2) { Ui-Tap -Text $t; Start-Sleep 2; return $true }
    }
    return $false
}
function Open-Shortcuts {
    App-ForceStop; App-Start; Start-Sleep 2; Ui-Tap -Tag 'tab_Settings'; Start-Sleep -Milliseconds 500
    for ($i = 0; $i -lt 12; $i++) { if (Ui-FindNode -Tag 'btn_shortcuts') { break }; Ui-Swipe 540 1700 540 700 }
    Ui-Tap -Tag 'btn_shortcuts'; Start-Sleep -Milliseconds 800
}

App-ForceStop; Log-Clear
App-Start; Start-Sleep 4
$dump = (Adb shell dumpsys shortcut) -join "`n"
foreach ($r in 'upi', 'calendar', 'knowledge', 'authenticator') {
    Check "App-icon shortcut published: $r" { $dump -match "open_$r" }
}

# A shortcut intent opens its screen directly, from a cold start and while the app is already open.
App-ForceStop
Adb shell am start -W -a android.intent.action.VIEW -d 'adone://open/upi' -n $A --es adone.route upi | Out-Null; Start-Sleep 3
Check 'Cold start through a shortcut opens Scan & Pay directly' { (Ui-Has -Tag 'nav_back' -TimeoutSec 8) -and (((Ui-Texts) -join ' ') -match 'Scan|Pay|UPI') }
Ui-Shot 'shortcuts-01-opened-upi'
Adb shell am start -W -a android.intent.action.VIEW -d 'adone://open/recorder' -n $A --es adone.route recorder | Out-Null; Start-Sleep 2
Check 'With the app open, another shortcut switches to Voice Recorder' { ((Ui-Texts) -join ' ') -match 'Recorder|Record' }
Adb shell am start -W -a android.intent.action.VIEW -d 'adone://open/nonsense' -n $A --es adone.route 'nonsense/../x' | Out-Null; Start-Sleep 2
Check 'An unknown route in a shortcut is ignored (app stays up)' { (App-Pid) -and -not (Ui-FindNode -Tag 'safe_mode_title') }
App-ForceStop

# Pin a single module and a single tool from Settings.
Open-Shortcuts
Check 'Shortcuts screen lists tools and modules with Add buttons' { (Ui-FindNode -Tag 'pin_widget') -and (Ui-FindNode -Tag 'pin_upi') }
Ui-Shot 'shortcuts-02-screen'
Ui-Tap -Tag 'pin_upi'; Start-Sleep 2
Check 'Launcher asks to add the Scan & Pay shortcut and accepts it' { Confirm-Pin }
Open-Shortcuts
for ($i = 0; $i -lt 8; $i++) { if (Ui-FindNode -Tag 'pin_finance') { break }; Ui-Swipe 540 1700 540 900 }
Ui-Tap -Tag 'pin_finance'; Start-Sleep 2
Check 'Launcher asks to add the Finance shortcut and accepts it' { Confirm-Pin }
$dump = (Adb shell dumpsys shortcut) -join "`n"
Check 'Both shortcuts are pinned according to the system' { ($dump -match 'open_upi') -and ($dump -match 'open_finance') -and ($dump -match 'Pin') }

# Long-press a tile.
App-ForceStop; App-Start; Start-Sleep 2; Ui-Tap -Tag 'tab_Tools'; Start-Sleep 1
$n = Ui-Wait -Tag 'tool_authenticator'; $c = Ui-Center $n
Adb shell input swipe $c[0] $c[1] $c[0] $c[1] 900 | Out-Null; Start-Sleep 2
Check 'Long-pressing a tool tile offers to add it to the home screen' { Confirm-Pin }

# Widget.
Open-Shortcuts
Ui-Tap -Tag 'pin_widget'; Start-Sleep 2
Check 'Launcher asks to add the widget and accepts it' { Confirm-Pin }
$w = (Adb shell dumpsys appwidget) -join "`n"
Check 'The shortcuts widget is bound on the home screen' { $w -match 'ShortcutsWidget' -and $w -match 'Widgets:' }
Adb shell input keyevent 3 | Out-Null; Start-Sleep 2
Ui-Shot 'shortcuts-03-home-screen'
Check 'Widget shows its buttons on the home screen' { (Ui-Has -Text 'Recorder' -TimeoutSec 4) -and (Ui-FindNode -Text 'Vault') }
if (Ui-FindNode -Text 'Vault') { Ui-Tap -Text 'Vault'; Start-Sleep 3 }
Check 'Tapping a widget button opens that screen in AD ONE' { ((Adb shell dumpsys activity activities) -join ' ') -match 'com\.adone\.app/\.MainActivity' -and (((Ui-Texts) -join ' ') -match 'Vault') }
Ui-Shot 'shortcuts-04-opened-from-widget'
Check 'No crash during the shortcut tests' { @(App-Crashes | Select-String 'FATAL').Count -eq 0 }
Results-Save 'shortcuts'
