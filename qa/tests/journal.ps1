# QA1 journey: Journal (entries with moods, stats, mood filter, search).
# Exact streak / average expectations are only asserted when the journal was empty at the start.
. "$PSScriptRoot\_common.ps1"
$script:Results.Clear(); Log-Clear
$e1 = "QA1Great$R"; $e2 = "QA1Bad$R"; $e3 = "QA1untitled$R gym day"; $today = Get-Date
function New-Entry([datetime]$day, [string]$title, [string]$moodChip, [string]$content, [string]$tags) {
    Ui-Tap -Tag 'fab_add'
    if ($day.Date -ne $today.Date) { Pick-Day 'field_date' $day }
    if ($title) { Ui-Fill 'field_title_optional' $title }
    Ui-HideKeyboard; Ui-Tap -Tag "chip_$moodChip"
    Ui-Fill 'field_what_happened_today' $content
    if ($tags) { Ui-HideKeyboard; Ui-ScrollDown; Ui-Fill 'field_tags_comma_separated' $tags }
    Save-Form
}
function Stats { @{ Month = [int](After 'This month'); Mood = (After 'Mood (30 days)'); Streak = [int](After 'Streak') } }

Step 'open + validation' {
    Open-Module journal
    Check 'journal: module opens' { Ui-Has -Text 'Journal' }
    $script:empty = Ui-Has -Text 'No journal entries yet' -TimeoutSec 2
    $script:m0 = if ($empty) { 0 } else { (Stats).Month }
    "   journal empty at start: $empty (entries this month before: $m0)"
    Ui-Tap -Tag 'fab_add'; Save-Form
    Check 'entry: empty content rejected' { (Form-Open) -and (Ui-Has -Text 'Write something first') }
    Ui-Fill 'field_what_happened_today' '   '; Save-Form
    Check 'entry: blank (spaces) content rejected' { (Form-Open) -and (Ui-Has -Text 'Write something first') }
    Ui-Fill 'field_what_happened_today' 'QA1future'; Pick-Day 'field_date' $today.AddDays(1); Save-Form
    Check 'entry: future date rejected' { (Form-Open) -and (Ui-Has -Text 'Date cannot be in the future') }
    Cancel-Form
    Check 'entry: nothing saved after invalid attempts' { -not (Ui-Has -Text 'QA1future' -Contains -TimeoutSec 1) }
}

Step 'create' {
    New-Entry $today $e1 '5 Great' 'sunny walk' "QA1Tag$R, outdoor"
    Check 'entry: today / Great created with tags' { (Form-Closed) -and (((Row-Texts $e1) -join ' ') -like "*Mood: Great*#qa1tag$R #outdoor*") }
    New-Entry $today.AddDays(-1) $e2 '2 Bad' 'rainy commute' $null
    Check 'entry: yesterday / Bad created' { (Form-Closed) -and (((Row-Texts $e2) -join ' ') -like '*Mood: Bad*') }
    New-Entry $today.AddDays(-2) $null '4 Good' $e3 $null
    Check 'entry: untitled entry uses first line as title' { (Form-Closed) -and (((Row-Texts $e3) -join ' ') -like '*Mood: Good*') }
    $s = Stats
    Check 'calc: entries this month +3' { $s.Month -eq ($m0 + 3) }
    if ($empty) {
        Check 'calc: streak = 3 consecutive days' { $s.Streak -eq 3 }
        Check 'calc: average mood (5+2+4)/3 = 3.7, Good' { $s.Mood -like '3.7*Good' }
    }
    "   stats: month=$($s.Month) mood=$($s.Mood) streak=$($s.Streak)"
    Ui-Shot 'journal-list'
}

Step 'filter + search + view' {
    Ui-Tap -Tag 'chip_Bad'
    Check 'mood filter: Bad shows only the bad day' { (Ui-Has -Text $e2) -and -not (Ui-Has -Text $e1 -TimeoutSec 1) }
    Ui-Tap -Tag 'chip_Awful'
    Check 'mood filter: no entries message for unused mood' { $empty -eq $false -or (Ui-Has -Text 'No entries match your search or mood filter.') }
    Ui-Tap -Tag 'chip_All moods'
    Ui-Fill 'field_search_entries' 'SUNNY'; Ui-HideKeyboard
    Check 'search: content match (case-insensitive) shows only that entry' { (Ui-Has -Text $e1) -and -not (Ui-Has -Text $e2 -TimeoutSec 1) }
    Ui-Fill 'field_search_entries' "#qa1tag$R"; Ui-HideKeyboard
    Check 'search: tag with # matches' { Ui-Has -Text $e1 }
    Ui-Shot 'journal-search'
    Ui-Fill 'field_search_entries' ''; Ui-HideKeyboard
    Ui-Tap -Text $e1; Start-Sleep -Milliseconds 500
    Check 'view: read-only dialog shows mood 5/5 and content' { (Ui-Has -Text 'Mood: Great (5/5)') -and (Ui-Has -Text 'sunny walk') }
    Ui-Tap -Tag 'form_cancel'
}

Step 'edit' {
    Ui-Tap -Text $e2; Start-Sleep -Milliseconds 500; Ui-Tap -Tag 'form_save'; Start-Sleep -Milliseconds 500
    Check 'edit: Edit button of the viewer opens the prefilled form' { (Ui-Has -Text 'Edit entry') -and ((Field-Text 'field_what_happened_today') -like 'rainy commute*') }
    Ui-Tap -Tag 'chip_4 Good'; Ui-Fill 'field_what_happened_today' 'rain stopped'; Save-Form
    Check 'edit: mood now Good' { ((Row-Texts $e2) -join ' ') -like '*Mood: Good*' }
    if ($empty) { Check 'calc: average mood (5+4+4)/3 = 4.3, Good' { (Stats).Mood -like '4.3*Good' } }
}

Step 'rotation' {
    Ui-Tap -Tag 'fab_add'; Ui-Fill 'field_title_optional' 'QA1rotate'; Ui-HideKeyboard
    Check 'rotate: typed title survives rotation' { Rotate-InForm 'field_title_optional' 'QA1rotate' }
    Cancel-Form
}

Step 'persistence + cross-module' {
    Open-Module journal
    Check 'persist: three entries with edited mood' { (Ui-Has -Text $e1) -and (((Row-Texts $e2) -join ' ') -like '*Mood: Good*') -and (Ui-Has -Text $e3) }
    Check 'persist: entries this month' { (Stats).Month -eq ($m0 + 3) }
    Open-Tab 'Search'
        Check 'global search: finds the journal entry' { Search-Hit $e1 'Journal' }
}

Step 'offline' {
    Airplane $true
    Open-Module journal
    Row-Menu $e1 'Edit'; Ui-Fill 'field_title_optional' "${e1}x"; Save-Form
    Check 'offline: entry edited in airplane mode' { (Form-Closed) -and (Ui-Has -Text "${e1}x") }
    Airplane $false
}
Airplane $false

Step 'delete' {
    Open-Module journal
    Row-Menu $e3 'Delete'
    Check 'delete: confirm dialog' { Ui-Has -Text 'Delete entry?' }
    Ui-Tap -Tag 'dialog_cancel'
    Check 'delete: cancel keeps the entry' { Ui-Has -Text $e3 }
    Row-Menu $e3 'Delete'
    Check 'delete: confirmed and gone' { (Confirm-Delete) -and (Ui-Gone -Text $e3) }
    $s = Stats
    Check 'delete: entries this month +2' { $s.Month -eq ($m0 + 2) }
    if ($empty) {
        Check 'calc: streak drops to 2' { $s.Streak -eq 2 }
        Check 'calc: average (5+4)/2 = 4.5, Great' { $s.Mood -like '4.5*Great' }
    }
    Row-Menu $e2 'Delete'; [void](Confirm-Delete)
    if ($empty) { Check 'calc: streak 1 with only today left' { (Stats).Streak -eq 1 } }
    Row-Menu "${e1}x" 'Delete'; [void](Confirm-Delete)
    Check 'cleanup: all QA1 entries gone' { -not (Ui-Has -Text "${e1}x" -TimeoutSec 1) -and -not (Ui-Has -Text $e2 -TimeoutSec 1) }
    Open-Tab 'Search'
        Check 'global search: deleted entry no longer found' { -not (Search-Hit $e1 $e1) }
}

Check 'journal: no crash recorded' { No-Crash }
Results-Save 'journey-journal'

