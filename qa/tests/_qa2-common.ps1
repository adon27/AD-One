# Shared helpers for the QA2 journeys. Dot-source AFTER setting $env:ADONE_SERIAL.
#   $env:ADONE_SERIAL='emulator-5556'; . .\qa\tests\_qa2-common.ps1
. "$PSScriptRoot\..\tools\ui.ps1"

function Qa-OpenModule([string]$Route) {
    # Cold path to a module: restart the activity stack at the Modules tab.
    App-Start
    for ($i = 0; $i -lt 4 -and -not (Ui-Has -Tag tab_Modules -TimeoutSec 1); $i++) { Ui-Back }
    Ui-Tap -Tag tab_Modules
    Start-Sleep -Milliseconds 600
    # The Modules grid keeps its scroll position: bring the tile fully between the top bar and the bottom bar.
    for ($i = 0; $i -lt 6; $i++) {
        $n = Ui-FindNode -Tag "module_$Route"
        if (-not $n) { Ui-ScrollDown; continue }
        if ($n.bounds -match '\[(\d+),(\d+)\]\[(\d+),(\d+)\]') {
            if ([int]$Matches[2] -lt 260) { Ui-Swipe 540 900 540 1500; continue }
            if ([int]$Matches[4] -gt 2050) { Ui-Swipe 540 1500 540 900; continue }
        }
        break
    }
    Ui-Tap -Tag "module_$Route"
    Start-Sleep -Milliseconds 700
    # A tap that lands during the back-navigation animation is swallowed: retry once if still on Modules.
    if (Ui-FindNode -Tag "module_$Route") { Ui-Tap -Tag "module_$Route"; Start-Sleep -Milliseconds 700 }
}

function Qa-PickDate {
    # Opens the date field and picks a day. $Day like 'November 21, 2026'. $Months: +n = next, -n = previous.
    param([string]$Tag, [string]$Day, [int]$Months = 0)
    Ui-Tap -Tag $Tag
    Start-Sleep -Milliseconds 700
    for ($i = 0; $i -lt [math]::Abs($Months); $i++) {
        if ($Months -gt 0) { Ui-Tap -Desc 'Change to next month' } else { Ui-Tap -Desc 'Change to previous month' }
        Start-Sleep -Milliseconds 500
    }
    Ui-Tap -Text $Day -Contains
    Ui-Tap -Tag picker_ok
    Start-Sleep -Milliseconds 300
}

function Qa-SetTime {
    # Opens a time field and sets hour (1-12), minute (0-59), AM/PM on the Material3 clock dial.
    param([string]$Tag, [int]$Hour, [int]$Minute, [string]$AmPm)
    Ui-Tap -Tag $Tag
    Start-Sleep -Milliseconds 700
    Ui-Tap -Text $AmPm
    # The header digit carries the same content-desc as the dial number; tap the dial one (no text).
    $h = (Ui-Nodes (Ui-Dump)) | Where-Object { $_.'content-desc' -eq "$Hour o'clock" -and -not $_.text } | Select-Object -First 1
    $hc = Ui-Center $h
    Adb shell input tap $hc[0] $hc[1] | Out-Null
    Start-Sleep -Milliseconds 900
    $x = Ui-Dump
    $a = Ui-Center (Ui-FindNode -Desc '15 minutes' -Xml $x)
    $b = Ui-Center (Ui-FindNode -Desc '45 minutes' -Xml $x)
    $cx = ($a[0] + $b[0]) / 2; $cy = ($a[1] + $b[1]) / 2; $r = ($a[0] - $b[0]) / 2
    $ang = 2 * [math]::PI * $Minute / 60
    $tx = [int]($cx + $r * [math]::Sin($ang)); $ty = [int]($cy - $r * [math]::Cos($ang))
    Adb shell input tap $tx $ty | Out-Null
    Start-Sleep -Milliseconds 400
    Ui-Tap -Tag picker_ok
    Start-Sleep -Milliseconds 300
}

function Qa-Reveal([string]$Tag) {
    # Scrolls the open form until the tagged field is comfortably on screen (keyboard hidden first).
    Ui-HideKeyboard
    for ($i = 0; $i -lt 8; $i++) {
        $n = Ui-FindNode -Tag $Tag
        if ($n -and $n.bounds -match '\[(\d+),(\d+)\]\[(\d+),(\d+)\]') {
            $top = [int]$Matches[2]; $bot = [int]$Matches[4]
            if (($bot - $top) -ge 110 -and $bot -le 2030 -and $top -ge 300) { return }
            if ($top -lt 300 -and ($bot - $top) -lt 110) { Ui-Swipe 540 900 540 1400; continue }
        }
        Ui-Swipe 540 1500 540 1000
    }
}
function Qa-FillF([string]$Tag, [string]$Value) {
    # Reveal + fill + verify. Ui-Fill's Ctrl+A is occasionally ignored (seen right after a rotation), which
    # leaves old text in the field; when the field does not hold the value, clear it with END + n x DEL and retype.
    Qa-Reveal $Tag; Ui-Fill $Tag $Value
    $n = Ui-FindNode -Tag $Tag
    $have = if ($n) { [string]$n.text } else { '' }
    if ($have -ne $Value -and $have -notmatch [string][char]0x2022) {
        $dels = (@('67') * ($have.Length + 3)) -join ' '
        Adb shell "input keyevent 123; input keyevent $dels" | Out-Null
        if ($Value -ne '') { Ui-Type $Value }
    }
}

function Qa-Choose([string]$Tag, [string]$Option) {
    # Dropdown: open the field and pick option_<label> (scrolling the menu if needed).
    Qa-Reveal $Tag
    Ui-Tap -Tag $Tag
    for ($i = 0; $i -lt 5 -and -not (Ui-Has -Tag "option_$Option" -TimeoutSec 1); $i++) {
        $any = (Ui-Nodes (Ui-Dump)) | Where-Object { $_.'resource-id' -like 'option_*' } | Select-Object -Last 1
        if ($any) { $c = Ui-Center $any; Ui-Swipe $c[0] $c[1] $c[0] ($c[1] - 500) } else { break }
    }
    Ui-Tap -Tag "option_$Option"
}

function Qa-Menu([string]$Title, [string]$Action) {
    # Row overflow menu -> Edit / Delete / ...
    Ui-Tap -Desc "More options for $Title"
    Ui-Tap -Text $Action
}

function Qa-Search([string]$Query) {
    # Global Search tab: type a query, return all texts on screen.
    App-Start
    for ($i = 0; $i -lt 4 -and -not (Ui-Has -Tag tab_Search -TimeoutSec 1); $i++) { Ui-Back }
    Ui-Tap -Tag tab_Search
    $tag = if (Ui-Has -Tag search_box -TimeoutSec 1) { 'search_box' } else { 'field_search_everything' }
    Ui-Fill $tag $Query
    Ui-HideKeyboard; Start-Sleep -Milliseconds 1200
    return ((Ui-Texts) -join "`n")
}
function Qa-Dashboard {
    App-Start
    for ($i = 0; $i -lt 4 -and -not (Ui-Has -Tag tab_Dashboard -TimeoutSec 1); $i++) { Ui-Back }
    Ui-Tap -Tag tab_Dashboard; Start-Sleep -Milliseconds 1200
    $a = (Ui-Texts) -join "`n"; Ui-ScrollDown; $b = (Ui-Texts) -join "`n"; Ui-ScrollUp
    return "$a`n$b"
}
function Qa-Save { Ui-HideKeyboard; Ui-Tap -Tag form_save; Start-Sleep -Milliseconds 500 }
function Qa-FormOpen { Ui-Has -Tag form_dialog -TimeoutSec 1 }
function Qa-AllText { (Ui-Texts) -join "`n" }
function Qa-Rotate([int]$r) {
    Adb shell settings put system accelerometer_rotation 0 | Out-Null
    Adb shell settings put system user_rotation $r | Out-Null
    Start-Sleep -Milliseconds 1500
}
function Qa-Airplane([bool]$on) {
    Adb shell cmd connectivity airplane-mode $(if ($on) { 'enable' } else { 'disable' }) | Out-Null
    Start-Sleep -Milliseconds 800
}
function Qa-NoCrash { -not (App-Crashes) }
function Qa-SaveText([string]$Name, $Lines) {
    $Lines | Out-File -Encoding utf8 (Join-Path $script:EvidenceDir $Name)
}
