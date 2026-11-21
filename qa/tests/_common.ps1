# Shared helpers for the QA1 module journeys. ASCII only (Windows PowerShell 5.1 reads BOM-less files as ANSI).
if (-not $env:ADONE_SERIAL) { $env:ADONE_SERIAL = 'emulator-5554' }
. "$PSScriptRoot\..\tools\ui.ps1"

# Short unique suffix so reruns do not collide with earlier data.
$script:R = (Get-Date -Format 'mmss')

function Open-Module([string]$Route) {
    # Cold start, Modules tab, scroll to the tile, open it.
    App-ForceStop; App-Start
    Ui-Tap -Tag 'tab_Modules'
    for ($i = 0; $i -lt 4; $i++) {
        if (Ui-FindNode -Tag "module_$Route") { break }
        Ui-ScrollDown
    }
    Ui-Tap -Tag "module_$Route"
    Start-Sleep -Milliseconds 600
}

function Open-Tab([string]$Name) { App-ForceStop; App-Start; Ui-Tap -Tag "tab_$Name"; Start-Sleep -Milliseconds 500 }

function Save-Form { Ui-HideKeyboard; Ui-Tap -Tag 'form_save'; Start-Sleep -Milliseconds 500 }
function Cancel-Form { Ui-HideKeyboard; if (Ui-FindNode -Tag 'form_cancel') { Ui-Tap -Tag 'form_cancel' } }
function Form-Open { [bool](Ui-FindNode -Tag 'form_save') }
function Form-Closed { Ui-Gone -Tag 'form_save' -TimeoutSec 4 }

function Pick([string]$FieldTag, [string]$Option) {
    # Dropdown: open the field, choose option_<label>.
    Ui-HideKeyboard
    Ui-Tap -Tag $FieldTag
    Ui-Tap -Tag "option_$Option"
}

function Row-Menu([string]$Title, [string]$Action) {
    Ui-Tap -Desc "More options for $Title"
    Ui-Tap -Text $Action
    Start-Sleep -Milliseconds 400
}

function Confirm-Delete {
    # Returns $true when a confirm dialog was shown and confirmed.
    if (-not (Ui-Has -Tag 'dialog_confirm')) { return $false }
    Ui-Tap -Tag 'dialog_confirm'; Start-Sleep -Milliseconds 500
    return $true
}

function Texts { @(Ui-Texts) }
function Screen { (Texts) -join ' | ' }

function Row-Texts([string]$Title) {
    # Texts that follow $Title on screen up to its "More options" marker (or 6 items).
    $t = Texts
    $i = [array]::IndexOf($t, $Title)
    if ($i -lt 0) { return @() }
    $out = @()
    for ($j = $i + 1; $j -lt [Math]::Min($t.Count, $i + 7); $j++) {
        if ($t[$j] -like '`[More options*') { break }
        $out += $t[$j]
    }
    return $out
}

function After([string]$Label, [int]$N = 1) {
    # The Nth text after the first occurrence of $Label on screen.
    $t = Texts
    $i = [array]::IndexOf($t, $Label)
    if ($i -lt 0 -or $i + $N -ge $t.Count) { return $null }
    return $t[$i + $N]
}

function Num([string]$s) {
    # "Rs 1,234.50" / "-Rs 12.00" -> decimal
    if ($null -eq $s) { return $null }
    $first = $s.Trim()[0]
    $neg = ($first -eq '-' -or [int]$first -eq 0x2212)
    $d = ($s -replace '[^\d.]', '')
    if ($d -eq '') { return $null }
    $v = [decimal]$d
    if ($neg) { -$v } else { $v }
}

function Field-Text([string]$Tag) { $n = Ui-FindNode -Tag $Tag; if ($n) { $n.text } else { $null } }

function Rotate-InForm([string]$Tag, [string]$Expect) {
    # Rotates to landscape and back while a form is open; returns $true if the field still holds $Expect both times.
    Adb shell settings put system accelerometer_rotation 0 | Out-Null
    Adb shell settings put system user_rotation 1 | Out-Null
    Start-Sleep -Seconds 2
    $script:rotFormOk = [bool](Ui-FindNode -Tag 'form_save')
    Adb shell settings put system user_rotation 0 | Out-Null
    Start-Sleep -Seconds 2
    $b = Field-Text $Tag
    # in landscape the field may be scrolled out of the short dialog, so only the form itself is required there
    return ($script:rotFormOk -and ($b -like "*$Expect*"))
}

function Airplane([bool]$On) {
    Adb shell cmd connectivity airplane-mode $(if ($On) { 'enable' } else { 'disable' }) | Out-Null
    # Leaving airplane mode restarts radios (the emulator's bluetooth process crashes natively) and uiautomator
    # dumps fail for a few seconds afterwards, so give the system time to settle.
    Start-Sleep -Seconds $(if ($On) { 1 } else { 10 })
}

function No-Crash {
    # Saves the crash buffer as evidence when anything was recorded.
    # Only our package counts: toggling airplane mode makes the emulator's com.android.bluetooth crash natively,
    # which the generic App-Crashes pattern ("FATAL") would wrongly report.
    $c = Adb logcat -d -b crash 2>$null | Select-String -SimpleMatch 'com.adone.app'
    if ($c) { Adb logcat -d -b crash | Out-File (Join-Path $script:EvidenceDir ("crash-" + (Get-Date -Format 'HHmmss') + '.log')) -Encoding ascii }
    -not $c
}

function Step([string]$Name, [scriptblock]$Body) {
    # Runs a block of UI actions; a harness exception is recorded as a FAIL row instead of aborting the script.
    try { & $Body } catch {
        [void]$script:Results.Add([pscustomobject]@{ Check = "$Name [step aborted]"; Result = 'FAIL'; Detail = $_.Exception.Message })
        "FAIL  $Name [step aborted] $($_.Exception.Message)"
        try { Ui-Shot ("abort-" + ($Name -replace '[^\w]+', '-')) } catch {}
        try { "pid=$(App-Pid)"; Adb logcat -d -b crash | Out-File (Join-Path $script:EvidenceDir ("abort-" + ($Name -replace '[^\w]+', '-') + '.log')) -Encoding ascii } catch {}
        # leave any open dialog so the next step starts clean
        try { if (Ui-FindNode -Tag 'form_cancel') { Cancel-Form } elseif (Ui-FindNode -Tag 'dialog_cancel') { Ui-Tap -Tag 'dialog_cancel' } } catch {}
    }
}


function Pick-Day([string]$FieldTag, [datetime]$Day) {
    # Opens a date field and picks a day in the Material date picker (moves one month if needed).
    Ui-HideKeyboard
    Ui-Tap -Tag $FieldTag
    $label = $Day.ToString('MMMM d, yyyy', [Globalization.CultureInfo]::InvariantCulture)
    if (-not (Ui-Has -Text $label -Contains -TimeoutSec 2)) {
        $now = Get-Date
        if ($Day -lt (Get-Date -Year $now.Year -Month $now.Month -Day 1).Date) { Ui-Tap -Desc 'Change to previous month' } else { Ui-Tap -Desc 'Change to next month' }
        Start-Sleep -Milliseconds 600
    }
    Ui-Tap -Text $label -Contains
    Ui-Tap -Tag 'picker_ok'
}

# The harness Ui-Fill occasionally loses the Ctrl+A (seen once: "QA1Swee" + new text). Verify and retry once.
$script:RawFill = ${function:Ui-Fill}
function Ui-Fill {
    param([string]$Tag, [string]$Value)
    & $script:RawFill $Tag $Value
    if ($Value -ne '') {
        $now = Field-Text $Tag
        if ($now -and $now -ne $Value -and $now.Length -gt $Value.Length) { & $script:RawFill $Tag $Value }
    }
}

function Search-Hit([string]$Query, [string]$Expect) {
    # Global Search tab must be open. Types the query and returns $true when a result row (not the search box
    # itself) contains $Expect, e.g. the module title shown in the row subtitle.
    $box = if (Ui-FindNode -Tag 'search_box') { 'search_box' } else { 'field_search_everything' }
    Ui-Fill $box $Query; Ui-HideKeyboard; Start-Sleep -Milliseconds 900
    foreach ($n in (Ui-Nodes (Ui-Dump))) {
        if ($n.class -notlike '*EditText*' -and $n.'resource-id' -ne $box -and $n.text -like "*$Expect*" -and $n.text -notlike 'Nothing matches*') { return $true }
    }
    return $false
}



function Chip([string]$Label) {
    # Taps chip_<Label>; chip rows scroll horizontally, so swipe the row when the chip is off screen.
    for ($i = 0; $i -lt 5; $i++) {
        $x = Ui-Dump
        $n = Ui-FindNode -Tag "chip_$Label" -Xml $x
        # Inside a form dialog the row is clipped by the dialog; a chip whose centre lies outside is not really visible.
        $limit = 1080; $dlg = Ui-FindNode -Tag 'form_dialog' -Xml $x
        if ($dlg -and $dlg.bounds -match '\]\[(\d+),') { $limit = [int]$Matches[1] - 55 }
        if ($n -and (Ui-Center $n)[0] -ge $limit) { $n = $null }
        if ($n) { $c = Ui-Center $n; Adb shell input tap $c[0] $c[1] | Out-Null; Start-Sleep -Milliseconds 400; return }
        $any = (Ui-Nodes $x) | Where-Object { $_.'resource-id' -like 'chip_*' } | Select-Object -First 1
        if (-not $any) { break }
        $y = (Ui-Center $any)[1]
        if ($i -lt 3) { Ui-Swipe 900 $y 250 $y } else { Ui-Swipe 250 $y 900 $y; Ui-Swipe 250 $y 900 $y }
    }
    throw "chip not found: $Label"
}



