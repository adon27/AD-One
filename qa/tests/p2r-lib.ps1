# Helpers for the phase-2 release exercise (independent QA). Dot-source after setting $env:ADONE_SERIAL.
. "$PSScriptRoot\..\tools\ui.ps1"
function Go-Home { App-Start; for ($i = 0; $i -lt 5 -and -not (Ui-Has -Tag 'tab_Settings' -TimeoutSec 2); $i++) { Ui-Back } }
function Open-Tool($route) {
    Go-Home; Ui-Tap -Tag 'tab_Tools'; Ui-Swipe 540 700 540 1900
    for ($i = 0; $i -lt 6; $i++) { $n = Ui-FindNode -Tag "tool_$route"; if ($n -and ((Ui-Center $n)[1] -gt 380) -and ((Ui-Center $n)[1] -lt 2050)) { break }; Ui-Swipe 540 1500 540 1000 }
    Ui-Tap -Tag "tool_$route"; Start-Sleep -Milliseconds 900
}
function T { (Ui-Texts) -join ' | ' }
function Tags { $x = Ui-Dump; (Ui-Nodes $x | Where-Object { $_.'resource-id' -and $_.'resource-id' -notmatch '^android:|^com\.(google|android)' } | ForEach-Object { $_.'resource-id' }) -join ',' }
function Scroll-To([string]$Tag, [string]$Text) {
    for ($i = 0; $i -lt 7; $i++) {
        $n = if ($Tag) { Ui-FindNode -Tag $Tag } else { Ui-FindNode -Text $Text }
        if ($n) { $y = (Ui-Center $n)[1]; if ($y -gt 300 -and $y -lt 2150) { return $true } }
        Ui-Swipe 540 1600 540 1000
    }
    return $false
}
function Tap-Scrolled([string]$Tag, [string]$Text) { [void](Scroll-To -Tag $Tag -Text $Text); if ($Tag) { Ui-Tap -Tag $Tag } else { Ui-Tap -Text $Text } }
function Pick-Doc([string[]]$Names) {
    # In the system file picker (DocumentsUI): pick one file by tap, or several by long-press + taps + SELECT/OPEN.
    Start-Sleep 2
    if ($Names.Count -eq 1) { Ui-Tap -Text $Names[0] -TimeoutSec 10; Start-Sleep 2; return }
    $n = Ui-Wait -Text $Names[0] -TimeoutSec 10; $c = Ui-Center $n
    Adb shell input swipe $c[0] $c[1] $c[0] $c[1] 900 | Out-Null; Start-Sleep 1
    foreach ($nm in $Names[1..($Names.Count - 1)]) { Ui-Tap -Text $nm }
    foreach ($b in 'SELECT', 'Select', 'OPEN', 'Open') { if (Ui-Has -Text $b -TimeoutSec 1) { Ui-Tap -Text $b; break } }
    Start-Sleep 2
}
function Crash-Trace { (Adb logcat -d -s AndroidRuntime:E | Select-Object -Last 40) -join "`n" }
function Pdf-Pages([string]$Remote) {
    $loc = Join-Path $env:TEMP ([IO.Path]::GetFileName($Remote)); Adb pull $Remote $loc 2>$null | Out-Null
    $t = [Text.Encoding]::ASCII.GetString([IO.File]::ReadAllBytes($loc)); ([regex]::Matches($t, '/Type\s*/Page[^s]')).Count
}
