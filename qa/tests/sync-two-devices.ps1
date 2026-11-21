# Two-device sync test (edit propagation, delete propagation, conflicting edits).
# Preconditions: debug build installed on both emulators, both already configured to sync with
# qa/tools/sync_test_server.py using the same passphrase, and both showing a habit named $Shared.
param([string]$A = 'emulator-5554', [string]$B = 'emulator-5556', [string]$Shared = 'SyncFromSyncEditedOnA', [string]$OnlyOnA = 'SyncFromA')
. "$PSScriptRoot\..\tools\ui.ps1"

function Use-Dev($s) { $script:Serial = $s }
function Scroll-To($tag) { for ($i = 0; $i -lt 7 -and -not (Ui-FindNode -Tag $tag); $i++) { Ui-Swipe 540 1600 540 900 } }
function Go-Home { App-Start; for ($i = 0; $i -lt 3 -and -not (Ui-Has -Tag 'tab_Settings' -TimeoutSec 2); $i++) { Ui-Back } }
function Sync-Now {
    Go-Home; Ui-Tap -Tag 'tab_Settings'; Scroll-To 'btn_sync_now'; Ui-Tap -Tag 'btn_sync_now'
    $ok = Ui-Has -Text 'Sync complete' -Contains -TimeoutSec 45
    Start-Sleep 4   # let the snackbar clear before the next assertion
    $ok
}
function Open-Habits { Go-Home; Ui-Tap -Tag 'tab_Modules'; Ui-Tap -Tag 'module_habits' }
function Rename-Habit($from, $to) {
    Ui-Tap -Desc "More options for $from"; Ui-Tap -Text 'Edit'
    Ui-Tap -Tag 'field_habit_name'
    # Clear with explicit deletes (Ctrl+A is occasionally ignored by the emulator keyboard).
    Adb shell input keyevent 123 | Out-Null
    1..45 | ForEach-Object { Adb shell input keyevent 67 | Out-Null }
    Ui-Type $to; Ui-HideKeyboard; Ui-Tap -Tag 'form_save'
}

# ---- B pulls A's earlier edit ----
Use-Dev $B
Check 'sync B: pull completes' { Sync-Now }
Open-Habits
Check 'sync B: sees the rename made on A' { Ui-Has -Text $Shared }
Check 'sync B: sees the habit created on A' { Ui-Has -Text $OnlyOnA }
Check 'sync B: old name is gone' { -not (Ui-Has -Text 'SyncFromB' -TimeoutSec 1) }

# ---- B deletes A's habit and pushes ----
Ui-Tap -Desc "More options for $OnlyOnA"; Ui-Tap -Text 'Delete'; Ui-Tap -Tag 'dialog_confirm'
Check 'sync B: push of the delete completes' { Sync-Now }

# ---- A pulls the delete ----
Use-Dev $A
Check 'sync A: pull completes' { Sync-Now }
Open-Habits
Check 'sync A: habit deleted on B is gone on A (tombstone propagated)' { -not (Ui-Has -Text $OnlyOnA -TimeoutSec 2) }
Check 'sync A: the shared habit is still there' { Ui-Has -Text $Shared }

# ---- conflict: both edit the same habit without syncing in between; B edits LAST ----
Rename-Habit $Shared 'ConflictA'
Check 'conflict: A renamed to ConflictA (earlier edit)' { Ui-Has -Text 'ConflictA' }
Use-Dev $B
Open-Habits
Rename-Habit $Shared 'ConflictB'
Check 'conflict: B renamed to ConflictB (later edit)' { Ui-Has -Text 'ConflictB' }
Check 'conflict: B syncs first' { Sync-Now }
Use-Dev $A
Check 'conflict: A syncs second' { Sync-Now }
Open-Habits
Check 'conflict: A converges on the later edit (ConflictB)' { (Ui-Has -Text 'ConflictB') -and -not (Ui-Has -Text 'ConflictA' -TimeoutSec 1) }
Ui-Shot 'sync-03-conflict-deviceA'
Check 'sync: no crash on A' { -not (App-Crashes) }
Use-Dev $B
Check 'conflict: B syncs again' { Sync-Now }
Open-Habits
Check 'conflict: B still shows ConflictB (both devices agree)' { (Ui-Has -Text 'ConflictB') -and -not (Ui-Has -Text 'ConflictA' -TimeoutSec 1) }
Ui-Shot 'sync-03-conflict-deviceB'
Check 'sync: no crash on B' { -not (App-Crashes) }

# ---- offline: a sync attempt without network fails cleanly, local work continues, next sync succeeds ----
Adb shell cmd connectivity airplane-mode enable | Out-Null; Start-Sleep 3
Go-Home; Ui-Tap -Tag 'tab_Settings'; Scroll-To 'btn_sync_now'; Ui-Tap -Tag 'btn_sync_now'
Check 'offline: sync reports it could not reach the location (no crash)' { Ui-Has -Text 'Could not reach' -Contains -TimeoutSec 45 }
Open-Habits
Ui-Tap -Tag 'fab_add'; Ui-Fill -Tag 'field_habit_name' -Value 'MadeOffline'; Ui-HideKeyboard; Ui-Tap -Tag 'form_save'
Check 'offline: creating data still works' { Ui-Has -Text 'MadeOffline' }
Adb shell cmd connectivity airplane-mode disable | Out-Null; Start-Sleep 12
Check 'offline: sync succeeds once back online' { Sync-Now }
Use-Dev $A
Check 'offline: A pulls' { Sync-Now }
Open-Habits
Check 'offline: record made offline on B arrives on A' { Ui-Has -Text 'MadeOffline' }

Results-Save 'sync-two-devices'
