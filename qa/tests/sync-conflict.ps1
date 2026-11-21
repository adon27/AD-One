# Conflicting edits on two devices: the later edit must win on both.
# Precondition: both emulators are syncing with the test server and both show a habit named $Shared.
param([string]$A = 'emulator-5554', [string]$B = 'emulator-5556', [string]$Shared = 'ConflictB')
. "$PSScriptRoot\..\tools\ui.ps1"

function Use-Dev($s) { $script:Serial = $s }
function Scroll-To($tag) { for ($i = 0; $i -lt 7 -and -not (Ui-FindNode -Tag $tag); $i++) { Ui-Swipe 540 1600 540 900 } }
function Go-Home { App-Start; for ($i = 0; $i -lt 3 -and -not (Ui-Has -Tag 'tab_Settings' -TimeoutSec 2); $i++) { Ui-Back } }
function Sync-Now {
    Go-Home; Ui-Tap -Tag 'tab_Settings'; Scroll-To 'btn_sync_now'; Ui-Tap -Tag 'btn_sync_now'
    $ok = Ui-Has -Text 'Sync complete' -Contains -TimeoutSec 45
    Start-Sleep 4
    $ok
}
function Open-Habits { Go-Home; Ui-Tap -Tag 'tab_Modules'; Ui-Tap -Tag 'module_habits' }
function Rename-Habit($from, $to) {
    Ui-Tap -Desc "More options for $from"; Ui-Tap -Text 'Edit'
    Ui-Wait -Tag 'form_dialog' | Out-Null
    Ui-Tap -Tag 'field_habit_name'; Start-Sleep -Milliseconds 600
    Adb shell input keyevent 123 | Out-Null
    1..45 | ForEach-Object { Adb shell input keyevent 67 | Out-Null }
    Ui-Type $to; Ui-HideKeyboard; Ui-Tap -Tag 'form_save'
    Ui-Gone -Tag 'form_dialog' | Out-Null
}

# Both start from the same synced state.
Use-Dev $A; Check 'conflict: A in sync before the test' { Sync-Now }
Use-Dev $B; Check 'conflict: B in sync before the test' { Sync-Now }

Use-Dev $A; Open-Habits
Check 'conflict: A shows the shared habit' { Ui-Has -Text $Shared }
Rename-Habit $Shared 'EditOnAFirst'
Check 'conflict: A renamed it to EditOnAFirst (earlier edit, not synced)' { Ui-Has -Text 'EditOnAFirst' }

Start-Sleep 3
Use-Dev $B; Open-Habits
Rename-Habit $Shared 'EditOnBLater'
Check 'conflict: B renamed it to EditOnBLater (later edit)' { Ui-Has -Text 'EditOnBLater' }

Check 'conflict: B syncs first' { Sync-Now }
Use-Dev $A
Check 'conflict: A syncs second (must merge, not overwrite)' { Sync-Now }
Open-Habits
Check 'conflict: A converges on the later edit' { (Ui-Has -Text 'EditOnBLater') -and -not (Ui-Has -Text 'EditOnAFirst' -TimeoutSec 1) }
Ui-Shot 'sync-04-conflict-deviceA'
Use-Dev $B
Check 'conflict: B syncs again' { Sync-Now }
Open-Habits
Check 'conflict: B keeps the later edit (devices agree)' { (Ui-Has -Text 'EditOnBLater') -and -not (Ui-Has -Text 'EditOnAFirst' -TimeoutSec 1) }
Ui-Shot 'sync-04-conflict-deviceB'
Check 'conflict: no crash on B' { -not (App-Crashes) }
Use-Dev $A
Check 'conflict: no crash on A' { -not (App-Crashes) }
Results-Save 'sync-conflict'
