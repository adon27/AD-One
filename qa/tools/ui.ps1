# adb-based UI driver used for interaction testing. Dot-source it:  . .\qa\tools\ui.ps1
# Every action goes through the real UI on a device/emulator (uiautomator dump + input tap/text).
. "$PSScriptRoot\..\..\scripts\env.ps1"
$script:Serial = if ($env:ADONE_SERIAL) { $env:ADONE_SERIAL } else { 'emulator-5554' }
$script:Pkg = 'com.adone.app'
$script:EvidenceDir = Join-Path $PSScriptRoot '..\evidence'

function Adb { & adb.exe -s $script:Serial @args }

function Ui-Dump {
    # Returns the current window hierarchy as XML.
    for ($i = 0; $i -lt 4; $i++) {
        $raw = (Adb exec-out uiautomator dump /dev/tty 2>$null) -join ''
        $idx = $raw.IndexOf('<?xml')
        $end = $raw.LastIndexOf('</hierarchy>')
        if ($idx -ge 0 -and $end -gt $idx) { return [xml]$raw.Substring($idx, $end - $idx + 12) }
        Start-Sleep -Milliseconds 400
    }
    throw 'uiautomator dump failed'
}

function Ui-Nodes([xml]$x) { $x.SelectNodes('//node') }

function Ui-FindNode {
    param([string]$Text, [string]$Tag, [string]$Desc, [switch]$Contains, [xml]$Xml)
    if (-not $Xml) { $Xml = Ui-Dump }
    foreach ($n in (Ui-Nodes $Xml)) {
        if ($Tag -and $n.'resource-id' -eq $Tag) { return $n }
        if ($Text) {
            if ($Contains) { if ($n.text -like "*$Text*") { return $n } }
            elseif ($n.text -eq $Text) { return $n }
        }
        if ($Desc) {
            if ($Contains) { if ($n.'content-desc' -like "*$Desc*") { return $n } }
            elseif ($n.'content-desc' -eq $Desc) { return $n }
        }
    }
    return $null
}

function Ui-Center($node) {
    if ($node.bounds -match '\[(\d+),(\d+)\]\[(\d+),(\d+)\]') {
        return @([int](([int]$Matches[1] + [int]$Matches[3]) / 2), [int](([int]$Matches[2] + [int]$Matches[4]) / 2))
    }
    throw "no bounds on node"
}

function Ui-Wait {
    # Waits until a node appears; returns it or throws.
    param([string]$Text, [string]$Tag, [string]$Desc, [switch]$Contains, [int]$TimeoutSec = 8)
    $deadline = (Get-Date).AddSeconds($TimeoutSec)
    do {
        # A dump can fail while the screen is busy (app starting or restarting): keep trying until the deadline.
        $n = $null
        try { $n = Ui-FindNode -Text $Text -Tag $Tag -Desc $Desc -Contains:$Contains } catch { $n = $null }
        if ($n) { return $n }
        Start-Sleep -Milliseconds 300
    } while ((Get-Date) -lt $deadline)
    throw "UI element not found: text='$Text' tag='$Tag' desc='$Desc'"
}

function Ui-Tap {
    param([string]$Text, [string]$Tag, [string]$Desc, [switch]$Contains, [int]$TimeoutSec = 8)
    $n = Ui-Wait -Text $Text -Tag $Tag -Desc $Desc -Contains:$Contains -TimeoutSec $TimeoutSec
    $c = Ui-Center $n
    Adb shell input tap $c[0] $c[1] | Out-Null
    Start-Sleep -Milliseconds 350
}

function Ui-Has {
    param([string]$Text, [string]$Tag, [string]$Desc, [switch]$Contains, [int]$TimeoutSec = 3)
    try { Ui-Wait -Text $Text -Tag $Tag -Desc $Desc -Contains:$Contains -TimeoutSec $TimeoutSec | Out-Null; return $true } catch { return $false }
}

function Ui-Gone {
    param([string]$Text, [string]$Tag, [switch]$Contains, [int]$TimeoutSec = 5)
    $deadline = (Get-Date).AddSeconds($TimeoutSec)
    do {
        if (-not (Ui-FindNode -Text $Text -Tag $Tag -Contains:$Contains)) { return $true }
        Start-Sleep -Milliseconds 300
    } while ((Get-Date) -lt $deadline)
    return $false
}

function Ui-Type {
    # Types into the focused field. Spaces and shell metacharacters are escaped for `input text`.
    param([string]$Value)
    $escaped = $Value -replace '([\\"''`$&|;<>()*?#~!{}\[\] ])', '\$1'
    $escaped = $escaped -replace '\\ ', '%s'
    Adb shell input text "$escaped" | Out-Null
    Start-Sleep -Milliseconds 250
}

function Ui-Fill {
    # Taps a field by tag, clears it, and types a value.
    param([string]$Tag, [string]$Value)
    Ui-Tap -Tag $Tag
    Adb shell input keycombination 113 29 | Out-Null   # CTRL+A
    Adb shell input keyevent 67 | Out-Null             # DEL
    if ($Value -ne '') { Ui-Type $Value }
}

function Ui-Back { Adb shell input keyevent 4 | Out-Null; Start-Sleep -Milliseconds 350 }
function Ui-HideKeyboard {
    $shown = (Adb shell dumpsys input_method | Select-String 'mInputShown=true')
    if ($shown) { Ui-Back }
}
function Ui-Swipe([int]$x1, [int]$y1, [int]$x2, [int]$y2, [int]$ms = 300) { Adb shell input swipe $x1 $y1 $x2 $y2 $ms | Out-Null; Start-Sleep -Milliseconds 400 }
function Ui-ScrollDown { Ui-Swipe 540 1700 540 700 }
function Ui-ScrollUp { Ui-Swipe 540 700 540 1700 }

function Ui-Shot([string]$Name) {
    New-Item -ItemType Directory -Force $script:EvidenceDir | Out-Null
    $remote = "/sdcard/adone_shot.png"
    Adb shell screencap -p $remote | Out-Null
    Adb pull $remote (Join-Path $script:EvidenceDir "$Name.png") 2>$null | Out-Null
    Adb shell rm $remote | Out-Null
}

function Ui-Texts {
    # All visible texts on screen, for assertions and debugging.
    (Ui-Nodes (Ui-Dump)) | ForEach-Object { if ($_.text) { $_.text } elseif ($_.'content-desc') { "[" + $_.'content-desc' + "]" } } | Where-Object { $_ }
}

function App-Start {
    Adb shell am start -W -n "$script:Pkg/.MainActivity" | Out-Null
    Start-Sleep -Milliseconds 800
}
function App-ForceStop { Adb shell am force-stop $script:Pkg | Out-Null; Start-Sleep -Milliseconds 400 }
function App-Clear { Adb shell pm clear $script:Pkg | Out-Null }
function App-Pid { (Adb shell pidof $script:Pkg) -join '' }
function App-Crashes {
    # FATAL EXCEPTION lines for our process since the log buffer was last cleared.
    Adb logcat -d -b crash 2>$null | Select-String -Pattern 'com.adone.app|FATAL' | Select-Object -First 30
}
function Log-Clear { Adb logcat -c 2>$null | Out-Null; Adb logcat -b crash -c 2>$null | Out-Null }

$script:Results = New-Object System.Collections.ArrayList
function Check {
    # Records a named assertion. $Condition is a scriptblock returning truthy.
    param([string]$Name, [scriptblock]$Condition)
    $ok = $false; $detail = ''
    try { $ok = [bool](& $Condition) } catch { $detail = $_.Exception.Message }
    [void]$script:Results.Add([pscustomobject]@{ Check = $Name; Result = $(if ($ok) { 'PASS' } else { 'FAIL' }); Detail = $detail })
    "{0}  {1} {2}" -f $(if ($ok) { 'PASS' } else { 'FAIL' }), $Name, $detail
}
function Results-Save([string]$Name) {
    New-Item -ItemType Directory -Force $script:EvidenceDir | Out-Null
    $script:Results | Export-Csv -NoTypeInformation -Path (Join-Path $script:EvidenceDir "$Name.csv")
    $fail = @($script:Results | Where-Object Result -eq 'FAIL').Count
    "{0} checks, {1} failed -> qa/evidence/{2}.csv" -f $script:Results.Count, $fail, $Name
}
