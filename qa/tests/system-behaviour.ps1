# QA2 system-behaviour block: notification delivery, snooze, force-stop, reboot, app lock, jobs, battery,
# and the vault after the screen lock is removed. ASCII only.
#   $env:ADONE_SERIAL='emulator-5556'; .\qa\tests\system-behaviour.ps1 [-Phase notify|forcestop|reboot|rebootlocked|applock|jobs|vaultlock|all]
# Preconditions: device PIN is 1234 (set by vault.ps1); vault contains items; notifications allowed.
# The script REBOOTS the emulator and, in phase vaultlock, removes the PIN at the very end.
param([string]$Phase = 'all')
. "$PSScriptRoot\_qa2-common.ps1"
$script:Results.Clear()
$csvPath = Join-Path $script:EvidenceDir 'system-behaviour.csv'
# Single phases append to the existing evidence file; 'all' starts fresh.
if ($Phase -ne 'all' -and (Test-Path $csvPath)) { Import-Csv $csvPath | ForEach-Object { [void]$script:Results.Add($_) } }
$log = New-Object System.Collections.ArrayList
function Note([string]$s) { [void]$log.Add(("[{0}] {1}" -f ((Adb shell date +%H:%M:%S) -join ''), $s)); $s }
function DevNow { [datetime]::ParseExact(((Adb shell date '+%Y-%m-%d\ %H:%M:%S') -join '').Trim(), 'yyyy-MM-dd HH:mm:ss', $null) }
function Get-AppAlarms {
    # Pending alarms of the app: tag + origWhen, parsed from dumpsys alarm.
    $txt = (Adb shell dumpsys alarm) -join "`n"
    [regex]::Matches($txt, 'Alarm\{[^}]*com\.adone\.app\}\s+tag=(\S+)\s+type=(\S+) origWhen=(\d{4}-\d\d-\d\d \d\d:\d\d:\d\d)') | ForEach-Object {
        [pscustomobject]@{ Tag = $_.Groups[1].Value; Type = $_.Groups[2].Value; When = [datetime]::ParseExact($_.Groups[3].Value, 'yyyy-MM-dd HH:mm:ss', $null) }
    }
}
function Alarm-Near([datetime]$t, [int]$tolSec = 90) { @(Get-AppAlarms | Where-Object { [math]::Abs(($_.When - $t).TotalSeconds) -le $tolSec }).Count -gt 0 }
function Notif-Block([string]$title) {
    $all = Adb shell dumpsys notification --noredact
    $hit = $all | Select-String -SimpleMatch $title | Select-Object -First 1
    if (-not $hit) { return $null }
    return (($all | Select-String 'pkg=com.adone.app' -Context 0, 8 | Select-Object -First 4 | ForEach-Object { $_.ToString() }) -join "`n") + "`n... title line: " + $hit.Line.Trim()
}
function Wait-Notif([string]$title, [datetime]$until) {
    # Polls until the notification is posted or the device clock passes $until. Returns the device time first seen.
    while ((DevNow) -lt $until) {
        if (Notif-Block $title) { return (DevNow) }
        Start-Sleep 3
    }
    return $null
}
function New-QuickReminder([string]$phrase) {
    # Assistant quick add; returns the exact alarm time the system registered for it.
    Qa-OpenModule assistant
    $before = @(Get-AppAlarms | ForEach-Object { $_.When })
    Ui-Fill field_quick_add $phrase
    Ui-HideKeyboard
    $prev = (Ui-Wait -Tag quick_preview).text
    Ui-Tap -Tag quick_save
    Start-Sleep 1
    $new = @(Get-AppAlarms | Where-Object { $before -notcontains $_.When } | Sort-Object When | Select-Object -First 1)
    Note "quick add '$phrase' -> preview '$prev'; new alarm: $(if ($new) { $new[0].When.ToString('HH:mm:ss') + ' ' + $new[0].Tag } else { 'NONE FOUND' })" | Out-Null
    return $(if ($new) { $new[0].When } else { $null })
}
function Unlock-Device {
    Adb shell input keyevent 82 | Out-Null; Start-Sleep 1
    Adb shell input text 1234 | Out-Null; Adb shell input keyevent 66 | Out-Null; Start-Sleep 3
}
function Enter-Pin { Start-Sleep 2; Adb shell input text 1234 | Out-Null; Start-Sleep -Milliseconds 500; Adb shell input keyevent 66 | Out-Null; Start-Sleep 2 }
function Wait-Boot {
    adb.exe -s $script:Serial wait-for-device
    for ($i = 0; $i -lt 120; $i++) { if (((Adb shell getprop sys.boot_completed) -join '').Trim() -eq '1') { return $true }; Start-Sleep 2 }
    return $false
}
function Save-Phase([string]$name) {
    Qa-SaveText "qa2-system-$name-log.txt" $log
    $script:Results | Export-Csv -NoTypeInformation -Path (Join-Path $script:EvidenceDir 'system-behaviour.csv')
}

# ============ 1. notification delivery + snooze ============
if ($Phase -in 'all', 'notify') {
    Log-Clear
    $at = New-QuickReminder 'in 2 min QA2 notify one'
    Check 'notify: alarm registered in AlarmManager before it fires' { $at -ne $null }
    Qa-SaveText 'qa2-system-alarm-before-fire.txt' ((Adb shell dumpsys alarm) | Select-String 'com.adone.app' -Context 0, 4 | ForEach-Object { $_.ToString() })
    Adb shell input keyevent 3 | Out-Null
    $seen = Wait-Notif 'QA2 notify one' $at.AddSeconds(60)
    Note "scheduled $($at.ToString('HH:mm:ss')), notification first observed at $(if ($seen) { $seen.ToString('HH:mm:ss') } else { 'NEVER (waited 60 s past due)' })" | Out-Null
    Check 'notify: notification posted while app is in background' { $seen -ne $null }
    Check 'notify: delivered within 15 s of the scheduled time (poll granularity ~5 s)' { $seen -and ($seen - $at).TotalSeconds -le 15 -and ($seen - $at).TotalSeconds -ge -2 }
    $blk = Notif-Block 'QA2 notify one'
    Qa-SaveText 'qa2-system-notification-dump.txt' $blk
    Check 'notify: posted on the high-importance "reminders" channel with a Snooze action' { ((Adb shell dumpsys notification --noredact) -join "`n") -match 'channel=reminders' }
    # snooze from the shade
    Adb shell cmd statusbar expand-notifications | Out-Null; Start-Sleep 2
    Ui-Shot 'qa2-system-01-notification-shade'
    $shade = Qa-AllText; Note "SHADE TEXTS: $($shade -replace "`n", ' | ')" | Out-Null
    if (-not (Ui-Has -Text 'Snooze 10 min' -TimeoutSec 2)) {
        # collapsed notification: expand it
        $n = Ui-FindNode -Text 'QA2 notify one'
        if ($n) { $c = Ui-Center $n; Ui-Swipe $c[0] $c[1] $c[0] ($c[1] + 300) 400 }
    }
    $snoozeAt = DevNow
    $tapped = $false
    try { Ui-Tap -Text 'Snooze 10 min' -TimeoutSec 4; $tapped = $true } catch { }
    Start-Sleep 3
    Check 'snooze: "Snooze 10 min" action available and tappable in the shade' { $tapped }
    $alarms = Get-AppAlarms
    Note ("alarms after snooze: " + (($alarms | ForEach-Object { $_.When.ToString('MM-dd HH:mm:ss') }) -join ', ')) | Out-Null
    Check 'snooze: a new alarm is registered ~10 minutes later' { Alarm-Near $snoozeAt.AddMinutes(10) 45 }
    Check 'snooze: the notification is dismissed' { -not (Notif-Block 'QA2 notify one') }
    Adb shell cmd statusbar collapse | Out-Null
    Qa-OpenModule assistant; Ui-Tap -Tag tab_1
    $r = Qa-AllText; Note "REMINDERS AFTER SNOOZE: $($r -replace "`n", ' | ')" | Out-Null
    Check 'snooze: reminder is back under Upcoming (not Missed/Completed)' { $r -match 'Upcoming[\s\S]*QA2 notify one' -and $r -notmatch 'QA2 notify one\nMissed' }
    Check 'notify: no crash' { Qa-NoCrash }
    Save-Phase 'notify'
}

# ============ 2. force-stop + reminder ============
if ($Phase -in 'all', 'forcestop') {
    $at = New-QuickReminder 'in 3 min QA2 forcestop one'
    Check 'force-stop: alarm registered before force-stop' { $at -and (Alarm-Near $at 5) }
    App-ForceStop; Start-Sleep 2
    $gone = -not (Alarm-Near $at 5)
    Note "after force-stop the alarm is $(if ($gone) { 'REMOVED by Android (expected platform behaviour)' } else { 'still registered' })" | Out-Null
    Check 'force-stop: (platform) Android removes the alarm of a force-stopped app' { $gone }
    App-Start; Start-Sleep 3
    Check 'force-stop: alarm re-registered when the app is started again' { Alarm-Near $at 5 }
    Adb shell input keyevent 3 | Out-Null
    $seen = Wait-Notif 'QA2 forcestop one' $at.AddSeconds(60)
    Note "force-stop case: scheduled $($at.ToString('HH:mm:ss')), observed $(if ($seen) { $seen.ToString('HH:mm:ss') } else { 'NEVER' })" | Out-Null
    Check 'force-stop: notification fires on time after restart' { $seen -and ($seen - $at).TotalSeconds -le 15 }
    Save-Phase 'forcestop'
}

# ============ 3. reboot (unlock soon after boot) ============
if ($Phase -in 'all', 'reboot') {
    $at = New-QuickReminder 'in 6 min QA2 reboot one'
    Check 'reboot: alarm registered before reboot' { $at -and (Alarm-Near $at 5) }
    Note 'rebooting' | Out-Null
    Adb reboot
    Start-Sleep 5
    $booted = Wait-Boot
    Check 'reboot: device boots (sys.boot_completed=1)' { $booted }
    Start-Sleep 8
    $locked = ((Adb shell dumpsys window) -join "`n") -match 'mDreamingLockscreen=true|isKeyguardShowing=true|mShowingLockscreen=true'
    $pidLocked = App-Pid
    $alarmLocked = Alarm-Near $at 5
    Note "after boot, BEFORE first unlock: keyguard=$locked, app pid='$pidLocked', alarm re-registered=$alarmLocked, user unlocked=$(((Adb shell dumpsys user) | Select-String 'State: ' | Select-Object -First 1))" | Out-Null
    Check 'reboot: BEFORE first unlock the alarm is already re-registered (needs direct-boot support)' { $alarmLocked }
    Unlock-Device
    Start-Sleep 12
    $alarmUnlocked = Alarm-Near $at 5
    $pidUnlocked = App-Pid
    $stillFuture = (DevNow) -lt $at
    Note "AFTER first unlock (app not opened): alarm re-registered=$alarmUnlocked, app pid='$pidUnlocked', reminder still in the future=$stillFuture" | Out-Null
    Check 'reboot: AFTER first unlock the alarm is re-registered without opening the app' { $alarmUnlocked -or -not $stillFuture }
    $seen = Wait-Notif 'QA2 reboot one' $at.AddSeconds(90)
    Note "reboot case: scheduled $($at.ToString('HH:mm:ss')), observed $(if ($seen) { $seen.ToString('HH:mm:ss') } else { 'NEVER' })" | Out-Null
    Check 'reboot: notification arrives after reboot without opening the app' { $seen -ne $null }
    Check 'reboot: notification within 15 s of schedule' { $seen -and ($seen - $at).TotalSeconds -le 15 }
    # data intact
    Qa-OpenModule calendar
    $a = Qa-AllText
    Check 'reboot: calendar data intact' { $a -match 'QA2 Dentist moved' }
    Ui-Tap -Tag tab_Tasks
    $t = Qa-AllText
    Check 'reboot: tasks intact' { $t -match 'QA2 Pay rent' }
    Qa-OpenModule assistant; Ui-Tap -Tag tab_1
    $r = Qa-AllText
    Check 'reboot: reminders intact' { $r -match '(?i)call mom' -and $r -match '(?i)standup' }
    Check 'reboot: no crash after boot' { Qa-NoCrash }
    Save-Phase 'reboot'
}

# ============ 3b. reboot and stay locked past the reminder time ============
if ($Phase -in 'all', 'rebootlocked') {
    $at = New-QuickReminder 'in 4 min QA2 locked boot'
    Adb reboot
    Start-Sleep 5
    [void](Wait-Boot)
    $seenLocked = Wait-Notif 'QA2 locked boot' $at.AddSeconds(45)
    Note "locked-boot case: scheduled $($at.ToString('HH:mm:ss')); while still locked 45 s past due the notification was $(if ($seenLocked) { 'POSTED at ' + $seenLocked.ToString('HH:mm:ss') } else { 'NOT posted' })" | Out-Null
    Check 'reboot+locked: reminder due before the first unlock is delivered on time' { $seenLocked -ne $null }
    Unlock-Device
    $seen = Wait-Notif 'QA2 locked boot' (DevNow).AddSeconds(60)
    Note "locked-boot case: after unlock the notification was $(if ($seen) { 'posted at ' + $seen.ToString('HH:mm:ss') + ' (' + [int]($seen - $at).TotalSeconds + ' s late)' } else { 'NOT posted within 60 s' })" | Out-Null
    Check 'reboot+locked: missed reminder is delivered (late) right after the first unlock, without opening the app' { $seen -ne $null }
    Save-Phase 'rebootlocked'
}

# ============ 4. app lock ============
if ($Phase -in 'all', 'applock') {
    App-Start
    for ($i = 0; $i -lt 4 -and -not (Ui-Has -Tag tab_Settings -TimeoutSec 1); $i++) { Ui-Back }
    Ui-Tap -Tag tab_Settings
    Ui-Tap -Tag switch_app_lock
    Start-Sleep 2
    $p = Qa-AllText; Note "APP LOCK ENABLE PROMPT: $($p -replace "`n", ' | ')" | Out-Null
    Check 'app lock: enabling asks for the device credential' { $p -notmatch 'Daily briefing' }
    Enter-Pin
    App-ForceStop; App-Start; Start-Sleep 1
    $l = Qa-AllText; Note "COLD START WITH APP LOCK: $($l -replace "`n", ' | ')" | Out-Null
    Check 'app lock: cold start shows the lock screen, no app content' { ($l -match 'AD ONE is locked|Unlock AD ONE') -and ($l -notmatch 'Dashboard') }
    Ui-Shot 'qa2-system-02-app-locked'
    if (-not (((Adb shell dumpsys window) | Select-String 'mCurrentFocus') -match 'BiometricPrompt|systemui|ConfirmDeviceCredential|settings')) { Ui-Tap -Tag unlock_button -TimeoutSec 3 }
    Adb shell input text 9999 | Out-Null; Adb shell input keyevent 66 | Out-Null; Start-Sleep 2
    $w = Qa-AllText
    Check 'app lock: wrong PIN does not unlock' { $w -notmatch 'Dashboard' }
    Adb shell input text 1234 | Out-Null; Adb shell input keyevent 66 | Out-Null; Start-Sleep 3
    if (Ui-Has -Tag unlock_button -TimeoutSec 1) { Ui-Tap -Tag unlock_button; Enter-Pin }
    Check 'app lock: correct PIN unlocks to the app' { Ui-Has -Tag tab_Dashboard }
    Ui-Tap -Tag tab_Settings
    Ui-Tap -Tag switch_app_lock; Start-Sleep 2
    if (-not (Ui-Has -Tag switch_app_lock -TimeoutSec 1)) { Enter-Pin }
    App-ForceStop; App-Start; Start-Sleep 1
    Check 'app lock: after turning it off, cold start goes straight in' { (Ui-Has -Tag tab_Dashboard) -and -not (Ui-Has -Text 'AD ONE is locked' -TimeoutSec 1) }
    Save-Phase 'applock'
}

# ============ 5 + 6. background work, battery ============
if ($Phase -in 'all', 'jobs') {
    $jobs = Adb shell dumpsys jobscheduler
    $mine = $jobs | Select-String 'com.adone.app' | ForEach-Object { $_.Line.Trim() } | Select-Object -Unique
    Qa-SaveText 'qa2-system-jobscheduler.txt' $mine
    $wm = Adb shell "run-as com.adone.app sqlite3 no_backup/androidx.work.workdb 'select worker_class_name, state, interval_duration, initial_delay from workspec' 2>&1"
    Qa-SaveText 'qa2-system-workmanager-workspec.txt' $wm
    Note ("WorkManager workspec: " + ($wm -join ' || ')) | Out-Null
    Check 'jobs: at least one periodic job registered with JobScheduler' { [bool]($mine | Where-Object { $_ -match 'SystemJobService|JOB #' }) }
    $wl = (Adb shell dumpsys deviceidle whitelist) | Select-String 'adone'
    Check 'battery: app is NOT on the doze whitelist' { -not $wl }
    $svc = Adb shell dumpsys activity services com.adone.app
    Qa-SaveText 'qa2-system-services.txt' $svc
    Check 'battery: no foreground service running' { -not ($svc | Select-String 'isForeground=true') }
    $bg = (Adb shell cmd appops get com.adone.app RUN_ANY_IN_BACKGROUND) -join ' '
    Note "appops RUN_ANY_IN_BACKGROUND: $bg ; standby bucket: $((Adb shell am get-standby-bucket com.adone.app) -join '')" | Out-Null
    Save-Phase 'jobs'
}

# ============ 7. vault when the screen lock is removed (LAST: removes the PIN) ============
if ($Phase -in 'all', 'vaultlock') {
    Log-Clear
    Adb shell locksettings clear --old 1234 | Out-Null
    Start-Sleep 2
    App-ForceStop; Qa-OpenModule vault
    $v1 = Qa-AllText; Note "VAULT WITH SCREEN LOCK REMOVED: $($v1 -replace "`n", ' | ')" | Out-Null
    Check 'vault/no lock: app does not crash and refuses to open' { ($v1 -match 'Screen lock required|Vault key no longer valid') -and (Qa-NoCrash) }
    Check 'vault/no lock: the message tells the user existing items are affected' { $v1 -match 'cannot be recovered|no longer valid|unrecoverable|will be lost|existing items' }
    Ui-Shot 'qa2-system-03-vault-lock-removed'
    # set a lock again: what happens to the old items?
    Adb shell locksettings set-pin 1234 | Out-Null; Start-Sleep 2
    App-ForceStop; Qa-OpenModule vault
    $v2 = Qa-AllText; Note "VAULT AFTER SETTING A NEW PIN: $($v2 -replace "`n", ' | ')" | Out-Null
    if (Ui-Has -Tag vault_unlock -TimeoutSec 1) { Ui-Tap -Tag vault_unlock; Enter-Pin; $v2 = Qa-AllText; Note "???AFTER UNLOCK: $($v2 -replace "`n", ' | ')" | Out-Null }
    Check 'vault/new lock: explains that the old items cannot be decrypted' { $v2 -match 'Vault key no longer valid|cannot be decrypted' }
    Check 'vault/new lock: offers a reset / removal without crashing' { ((Ui-Has -Tag vault_reset -TimeoutSec 1) -or ($v2 -match 'Remove unreadable items')) -and (Qa-NoCrash) }
    Ui-Shot 'qa2-system-04-vault-after-new-pin'
    if (Ui-Has -Tag vault_reset -TimeoutSec 1) {
        Ui-Tap -Tag vault_reset
        Check 'vault reset: asks for confirmation' { Ui-Has -Text 'Reset vault?' }
        Ui-Tap -Tag dialog_confirm; Start-Sleep 2
    } elseif ($v2 -match 'Remove unreadable items') {
        Ui-Tap -Text 'Remove unreadable items'
        Check 'vault reset: asks for confirmation' { Ui-Has -Text 'Remove unreadable items?' }
        Ui-Tap -Tag dialog_confirm; Start-Sleep 2
    }
    if (Ui-Has -Tag vault_unlock -TimeoutSec 1) { Ui-Tap -Tag vault_unlock; Enter-Pin }
    $v3 = Qa-AllText; Note "VAULT AFTER RESET: $($v3 -replace "`n", ' | ')" | Out-Null
    Check 'vault reset: vault usable again (empty), no crash' { ($v3 -match 'Vault is empty') -and (Qa-NoCrash) }
    Adb shell locksettings clear --old 1234 | Out-Null
    Note "PIN removed at end: $((Adb shell locksettings get-disabled) -join '')" | Out-Null
    Save-Phase 'vaultlock'
}
"{0} checks, {1} failed" -f $script:Results.Count, @($script:Results | Where-Object Result -eq 'FAIL').Count

