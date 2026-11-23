# Upgrade check for the signed 1.5.0 APK: a record made in signed 1.4.0 is still there after installing 1.5.0 over it.
#   powershell -File qa\tests\release-1.5.0-upgrade.ps1
. "$PSScriptRoot\..\tools\ui.ps1"
$script:Results = New-Object System.Collections.ArrayList
$root = Split-Path (Split-Path $PSScriptRoot -Parent) -Parent
$new = Join-Path $root 'app\build\outputs\apk\release\app-release.apk'
$old = Join-Path $root 'release\AD-ONE-1.4.0.apk'

Adb uninstall $script:Pkg | Out-Null
Check 'Signed 1.4.0 installs' { ((Adb install $old) -join '') -match 'Success' }
Adb shell pm grant $script:Pkg android.permission.POST_NOTIFICATIONS | Out-Null
App-Start; Start-Sleep 8
Ui-Tap -Tag 'tab_Modules'; Start-Sleep 2; Ui-Tap -Tag 'module_habits'; Start-Sleep 3
Ui-Tap -Tag 'fab_add'; Start-Sleep 2
"form: " + ((Ui-Texts) -join ' | ')
Ui-Fill -Tag 'field_habit_name' -Value 'Kept habit'; Ui-HideKeyboard; Start-Sleep 1
Ui-Tap -Tag 'form_save'; Start-Sleep 3
"after save: " + ((Ui-Texts) -join ' | ')
Check 'A record is created in 1.4.0' { Ui-Has -Text 'Kept habit' -TimeoutSec 8 }
Ui-Shot 'release-1.5.0-upgrade-before'
App-ForceStop; Log-Clear
Check 'Signed 1.5.0 installs over signed 1.4.0' { ((Adb install -r $new) -join '') -match 'Success' }
App-Start; Start-Sleep 8
Check '1.5.0 starts on the dashboard after the upgrade' { Ui-Has -Tag 'dash_clock' -TimeoutSec 20 }
Ui-Tap -Tag 'tab_Modules'; Start-Sleep 2; Ui-Tap -Tag 'module_habits'; Start-Sleep 3
Check 'The record from 1.4.0 is still there' { Ui-Has -Text 'Kept habit' -TimeoutSec 8 }
Ui-Shot 'release-1.5.0-upgrade-after'
Check 'No fatal exception logged' { @(App-Crashes | Select-String 'FATAL').Count -eq 0 }
Results-Save 'release-1.5.0-upgrade'
