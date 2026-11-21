# QA1 journey: Knowledge (notes, learning items, flashcards + review session).
. "$PSScriptRoot\_common.ps1"
$script:Results.Clear(); Log-Clear
$n1 = "QA1Note$R"; $n2 = "QA1Other$R"; $book = "QA1Book$R"; $deck = "QA1Deck$R"; $tag = "qa1t$R"
function K-Tab([string]$t) { Ui-Tap -Tag "tab_$t"; Start-Sleep -Milliseconds 400 }
function New-Card([string]$front, [string]$back) {
    Ui-Tap -Tag 'fab_add'
    Ui-Fill 'field_deck_name' $deck; Ui-Fill 'field_front_question' $front; Ui-Fill 'field_back_answer' $back
    Save-Form
}

Step 'notes' {
    Open-Module knowledge
    Check 'knowledge: module opens' { (Ui-Has -Text 'Knowledge') -and (Ui-Has -Tag 'tab_Notes') }
    Ui-Tap -Tag 'fab_add'; Save-Form
    Check 'note: empty title rejected' { (Form-Open) -and (Ui-Has -Text 'Title is required') }
    Ui-Fill 'field_title' '  '; Ui-Fill 'field_content' 'body only'; Save-Form
    Check 'note: blank title with content still rejected' { (Form-Open) -and (Ui-Has -Text 'Title is required') }
    Cancel-Form
    Check 'note: nothing saved after invalid attempts' { -not (Ui-Has -Text 'body only' -Contains -TimeoutSec 1) }
    Ui-Tap -Tag 'fab_add'
    Ui-Fill 'field_title' $n1; Ui-Fill 'field_content' 'alpha body text'; Ui-Fill 'field_tags_comma_separated' "#$($tag.ToUpper()), work, work"; Save-Form
    Check 'note: created; tags normalised (lower case, de-duplicated) with preview' { (Form-Closed) -and (((Row-Texts $n1) -join ' ') -like "#$tag #work*alpha body text*") }
    "   row: $((Row-Texts $n1) -join ' | ')"
    Ui-Tap -Tag 'fab_add'
    Ui-Fill 'field_title' $n2; Ui-Fill 'field_content' 'beta words'; Ui-Fill 'field_tags_comma_separated' "home$R"; Save-Form
    Check 'note: second note created' { (Form-Closed) -and (Ui-Has -Text $n2) }
    Ui-Fill 'field_search_notes' 'ALPHA'; Ui-HideKeyboard
    Check 'note search: case-insensitive content match filters the list' { (Ui-Has -Text $n1) -and -not (Ui-Has -Text $n2 -TimeoutSec 1) }
    Ui-Fill 'field_search_notes' 'zzzqq'; Ui-HideKeyboard
    Check 'note search: no match message' { Ui-Has -Text 'No notes match your search or tag.' }
    Ui-Fill 'field_search_notes' ''; Ui-HideKeyboard
    Ui-Tap -Tag "chip_#home$R"
    Check 'note tag filter: only the tagged note' { (Ui-Has -Text $n2) -and -not (Ui-Has -Text $n1 -TimeoutSec 1) }
    Ui-Tap -Tag 'chip_All'
    Row-Menu $n2 'Pin'
    Check 'note pin: shows Pinned' { ((Row-Texts $n2) -join ' ') -like 'Pinned*' }
    Check 'note pin: pinned note listed before the unpinned one' { $t = Texts; [array]::IndexOf($t, $n2) -lt [array]::IndexOf($t, $n1) }
    Ui-Shot 'knowledge-notes'
    Row-Menu $n1 'Edit'
    Check 'edit note: form prefilled' { (Field-Text 'field_title') -eq $n1 -and (Field-Text 'field_content') -like 'alpha body text*' }
    Ui-Fill 'field_content' 'gamma rewritten'; Save-Form
    Check 'edit note: preview updated' { ((Row-Texts $n1) -join ' ') -like '*gamma rewritten*' }
}

Step 'learning' {
    K-Tab 'Learning'; Ui-Tap -Tag 'fab_add'; Save-Form
    Check 'learning: empty title rejected' { (Form-Open) -and (Ui-Has -Text 'Title is required') }
    Ui-Fill 'field_title' $book; Ui-Fill 'field_total_units_pages_lessons' '10'; Ui-Fill 'field_units_done' '20'; Ui-HideKeyboard; Ui-ScrollDown
    Ui-Fill 'field_link_optional' 'notaurl'; Save-Form
    Check 'learning: bad link rejected' { (Form-Open) -and (Ui-Has -Text 'Enter a valid URL') }
    Ui-ScrollUp
    Check 'learning: done > total rejected' { Ui-Has -Text 'Done units cannot be more than total units' }
    Ui-Fill 'field_total_units_pages_lessons' '3'; Ui-Fill 'field_units_done' '1'; Ui-HideKeyboard; Ui-ScrollDown
    Ui-Fill 'field_link_optional' ''; Save-Form
    Check 'learning: created; status auto In progress; 1 / 3 = 33%' { (Form-Closed) -and (((Row-Texts $book) -join ' ') -like 'Book*In progress*') -and (Ui-Has -Text '1 / 3*33%' -Contains) }
    Ui-Tap -Tag "learning_plus_$book"
    Check 'learning: +1 -> 2 / 3 = 66%' { Ui-Has -Text '2 / 3*66%' -Contains }
    Ui-Tap -Tag "learning_plus_$book"
    Check 'learning: +1 -> 3 / 3 = 100%, status Done, +1 removed' { (Ui-Has -Text '3 / 3*100%' -Contains) -and (((Row-Texts $book) -join ' ') -like '*Done*') -and -not (Ui-FindNode -Tag "learning_plus_$book") }
    Ui-Shot 'knowledge-learning'
    Row-Menu $book 'Edit'; Ui-Fill 'field_total_units_pages_lessons' '6'; Save-Form
    Check 'edit learning: total 6 -> 3 / 6 = 50%' { Ui-Has -Text '3 / 6*50%' -Contains }
    "   screen: $(Screen)"
}

Step 'flashcards' {
    K-Tab 'Flashcards'; Ui-Tap -Tag 'fab_add'
    Ui-Fill 'field_deck_name' ''; Save-Form
    Check 'card: empty form rejected (deck, front, back)' { (Form-Open) -and (Ui-Has -Text 'Deck name is required') -and (Ui-Has -Text 'Front is required') -and (Ui-Has -Text 'Back is required') }
    Cancel-Form
    New-Card 'QA1Q1' 'QA1A1'
    Check 'card: first card created, deck derived' { (Form-Closed) -and (((Row-Texts $deck) -join ' ') -like '1 card*1 due today*') }
    New-Card 'QA1Q2' 'QA1A2'
    Check 'card: deck shows 2 cards, 2 due today' { ((Row-Texts $deck) -join ' ') -like '2 cards*2 due today*' }
    Ui-Tap -Tag "review_$deck"; Start-Sleep -Milliseconds 600
    Check 'review: opens with 2 cards due, answer hidden' { (Ui-Has -Text "Review: $deck") -and (Ui-Has -Text '2 cards due') -and -not (Ui-FindNode -Tag 'review_back') }
    $first = Field-Text 'review_front'
    Ui-Tap -Tag 'review_reveal'
    Check 'review: reveal shows the matching back' { (Field-Text 'review_back') -eq ($first -replace 'Q(\d)$', 'A$1') }
    Check 'review: new card Good is scheduled 1 day, Again today' { (Ui-FindNode -Desc 'Good, next review 1 day') -and (Ui-FindNode -Desc 'Again, next review today') }
    Ui-Shot 'knowledge-review'
    Ui-Tap -Tag 'grade_Good'; Start-Sleep -Milliseconds 600
    Check 'review: after Good, 1 card due and the other card is shown' { (Ui-Has -Text '1 card due') -and ((Field-Text 'review_front') -ne $first) }
    Ui-Tap -Tag 'review_reveal'; Ui-Tap -Tag 'grade_Again'; Start-Sleep -Milliseconds 600
    Check 'review: Again keeps the card due today, answer hidden again' { (Ui-Has -Text '1 card due') -and -not (Ui-FindNode -Tag 'review_back') }
    Ui-Tap -Tag 'review_reveal'; Ui-Tap -Tag 'grade_Easy'; Start-Sleep -Milliseconds 600
    Check 'review: session ends with All done' { Ui-Has -Text 'All done' }
    Ui-Tap -Tag 'review_done'
    Check 'review: deck now 2 cards, none due; Review button gone' { (((Row-Texts $deck) -join ' ') -like '2 cards*none due*') -and -not (Ui-FindNode -Tag "review_$deck") }
    Check 'review: both cards due tomorrow' { ((Row-Texts 'QA1Q1') -join ' ') -like '*Due tomorrow*' -and ((Row-Texts 'QA1Q2') -join ' ') -like '*Due tomorrow*' }
    Ui-Shot 'knowledge-flashcards'
    Row-Menu 'QA1Q1' 'Edit'; Ui-Fill 'field_front_question' 'QA1Q1x'; Save-Form
    Check 'edit card: front updated, schedule kept' { ((Row-Texts 'QA1Q1x') -join ' ') -like '*Due tomorrow*' }
    Row-Menu $deck 'Edit'; Ui-Fill 'field_deck_name' "${deck}B"; Save-Form
    Check 'rename deck: cards follow' { ((Row-Texts "${deck}B") -join ' ') -like '2 cards*' }
}

Step 'rotation' {
    K-Tab 'Notes'; Ui-Tap -Tag 'fab_add'; Ui-Fill 'field_title' 'QA1rotate'; Ui-HideKeyboard
    Check 'rotate: typed note title survives rotation' { Rotate-InForm 'field_title' 'QA1rotate' }
    Cancel-Form
}

Step 'persistence' {
    Open-Module knowledge
    Check 'persist: notes (pin + edit)' { (((Row-Texts $n2) -join ' ') -like 'Pinned*') -and (((Row-Texts $n1) -join ' ') -like '*gamma rewritten*') }
    K-Tab 'Learning'
    Check 'persist: learning progress 3 / 6' { Ui-Has -Text '3 / 6*50%' -Contains }
    K-Tab 'Flashcards'
    Check 'persist: deck and schedule' { (((Row-Texts "${deck}B") -join ' ') -like '2 cards*none due*') -and (Ui-Has -Text 'QA1Q1x') }
}

Step 'offline' {
    Airplane $true
    K-Tab 'Notes'; Ui-Tap -Tag 'fab_add'; Ui-Fill 'field_title' "QA1Off$R"; Save-Form
    Check 'offline: note created in airplane mode' { (Form-Closed) -and (Ui-Has -Text "QA1Off$R") }
    Airplane $false
}
Airplane $false

Step 'search' {
    Open-Tab 'Search'
        Check 'search: finds the note' { Search-Hit $n1 'Knowledge' }
        Check 'search: finds the learning item' { Search-Hit $book 'Knowledge' }
        Check 'search: finds the flashcard' { Search-Hit 'QA1Q1x' 'Knowledge' }
    Ui-Shot 'knowledge-search'
}

Step 'delete' {
    Open-Module knowledge
    Row-Menu "QA1Off$R" 'Delete'
    Check 'delete note: confirm dialog' { Ui-Has -Text 'Delete note?' }
    Ui-Tap -Tag 'dialog_cancel'
    Check 'delete note: cancel keeps it' { Ui-Has -Text "QA1Off$R" }
    Row-Menu "QA1Off$R" 'Delete'
    Check 'delete note: confirmed and gone' { (Confirm-Delete) -and (Ui-Gone -Text "QA1Off$R") }
    foreach ($n in $n1, $n2) { Row-Menu $n 'Delete'; [void](Confirm-Delete) }
    Check 'delete notes: all QA1 notes gone' { -not (Ui-Has -Text $n1 -TimeoutSec 1) -and -not (Ui-Has -Text $n2 -TimeoutSec 1) }
    K-Tab 'Learning'; Row-Menu $book 'Delete'
    Check 'delete learning: confirmed and gone' { (Confirm-Delete) -and (Ui-Gone -Text $book) }
    K-Tab 'Flashcards'; Row-Menu 'QA1Q2' 'Delete'
    Check 'delete card: confirmed; deck shows 1 card' { (Confirm-Delete) -and (((Row-Texts "${deck}B") -join ' ') -like '1 card *') }
    Row-Menu "${deck}B" 'Delete'
    Check 'delete deck: confirm dialog states 1 card' { (Ui-Has -Text 'Delete deck?') -and (Ui-Has -Text 'its 1 card will be deleted' -Contains) }
    Check 'delete deck: deck and its card gone (cascade)' { (Confirm-Delete) -and (Ui-Gone -Text "${deck}B") -and -not (Ui-Has -Text 'QA1Q1x' -TimeoutSec 1) }
}

Check 'knowledge: no crash recorded' { No-Crash }
Results-Save 'journey-knowledge'


