# QA1 journey: Travel (trip + itinerary + packing + expenses incl. "Add to Finance").
. "$PSScriptRoot\_common.ps1"
$script:Results.Clear(); Log-Clear
$trip = "QA1 Trip $R"; $acct = "QA1 TBank $R"; $row = "$trip $([char]0xB7) Goa"; $today = Get-Date
function T-Tab([string]$t) { Ui-Tap -Tag "tab_$t"; Start-Sleep -Milliseconds 400 }
function Open-Trip { Open-Module travel; Ui-Tap -Text $trip -Contains; Start-Sleep -Milliseconds 600 }
function Fin-Balance {
    Open-Module finance; Ui-Tap -Tag 'tab_Accounts'; Start-Sleep -Milliseconds 400
    $r = Row-Texts $acct; if ($r.Count -ge 2) { Num $r[1] } else { $null }
}

Step 'finance account for posting' {
    Open-Module finance; Ui-Tap -Tag 'tab_Accounts'; Ui-Tap -Tag 'fab_add'
    Ui-Fill 'field_account_name' $acct; Ui-Fill 'field_opening_balance' '1000'; Save-Form
    Check 'setup: finance account created (1000.00)' { (Form-Closed) -and (Ui-Has -Text $acct) }
}

Step 'trip validation + create' {
    Open-Module travel
    Check 'travel: module opens' { Ui-Has -Text 'Travel' }
    Ui-Tap -Tag 'fab_add'; Save-Form
    Check 'trip: empty name rejected' { (Form-Open) -and (Ui-Has -Text 'Trip name is required') }
    Ui-Fill 'field_trip_name' $trip
    Pick-Day 'field_end_date' $today.AddDays(-5)
    Ui-Fill 'field_budget_optional' '1.234'; Save-Form
    Check 'trip: end before start rejected' { (Form-Open) -and (Ui-Has -Text 'End date cannot be before the start date') }
    Check 'trip: bad budget rejected' { Ui-Has -Text 'Enter a valid amount' -Contains }
    Cancel-Form
    Check 'trip: nothing saved after invalid attempts' { -not (Ui-Has -Text $trip -Contains -TimeoutSec 1) }
    Ui-Tap -Tag 'fab_add'
    Ui-Fill 'field_trip_name' $trip; Ui-Fill 'field_destination' 'Goa'
    Pick-Day 'field_start_date' $today.AddDays(-1); Pick-Day 'field_end_date' $today.AddDays(2)
    Ui-Fill 'field_budget_optional' '1000'; Save-Form
    Check 'trip: created and listed with destination' { (Form-Closed) -and (Ui-Has -Text $row) }
    Check 'trip: list shows 0.00 of 1,000.00 budget' { ((Row-Texts $row) -join ' ') -like '*0.00 of*1,000.00*' }
    Ui-Tap -Text $row; Start-Sleep -Milliseconds 600
    Check 'trip: detail opens with tabs' { (Ui-Has -Tag 'tab_Itinerary') -and (Ui-Has -Text 'Goa') }
}

Step 'itinerary' {
    T-Tab 'Itinerary'; Ui-Tap -Tag 'fab_add'; Save-Form
    Check 'itinerary: empty title rejected' { (Form-Open) -and (Ui-Has -Text 'Title is required') }
    Ui-Fill 'field_title' 'QA1Museum'; Pick-Day 'field_date' $today.AddDays(-6); Save-Form
    Check 'itinerary: date outside trip rejected' { (Form-Open) -and (Ui-Has -Text 'Pick a date within the trip' -Contains) }
    Pick-Day 'field_date' $today
    Ui-Tap -Tag 'field_time_optional'; Ui-Tap -Tag 'picker_ok'
    Ui-Fill 'field_location' 'Panjim'; Save-Form
    Check 'itinerary: created with time prefix' { (Form-Closed) -and (Ui-Has -Text 'QA1Museum' -Contains) }
    Check 'itinerary: grouped under Day 2 (start was yesterday)' { Ui-Has -Text 'Day 2' -Contains }
    Check 'itinerary: subtitle has kind and location' { Ui-Has -Text 'Activity*Panjim' -Contains }
    Ui-Shot 'travel-itinerary'
}

Step 'packing' {
    T-Tab 'Packing'; Ui-Tap -Tag 'fab_add'; Save-Form
    Check 'packing: empty name rejected' { (Form-Open) -and (Ui-Has -Text 'Item is required') }
    Ui-Fill 'field_item' 'QA1Museum'; Ui-Fill 'field_quantity' '0'; Save-Form
    Check 'packing: zero quantity rejected' { (Form-Open) -and (Ui-Has -Text 'Quantity must be greater than zero') }
    Ui-Fill 'field_quantity' '5000'; Save-Form
    Check 'packing: quantity above 999 rejected' { (Form-Open) -and (Ui-Has -Text 'Quantity must be at most 999') }
    Ui-Fill 'field_quantity' '3'; Save-Form
    Check 'packing: item created with quantity' { (Form-Closed) -and (((Row-Texts 'QA1Museum') -join ' ') -like 'Quantity 3*Not packed*') }
    Ui-Tap -Tag 'fab_add'; Ui-Fill 'field_item' 'QA1Charger'; Save-Form
    Check 'packing: progress 0 of 2 items' { Ui-Has -Text '0 of 2 items' }
    Ui-Tap -Tag 'packed_QA1Socks'
    Check 'packing: tick -> 1 of 2 items' { Ui-Has -Text '1 of 2 items' }
    Ui-Tap -Tag 'packed_QA1Charger'
    Check 'packing: all ticked -> Everything is packed, 2 of 2' { (Ui-Has -Text 'Everything is packed') -and (Ui-Has -Text '2 of 2 items') }
    Ui-Tap -Tag 'packed_QA1Charger'
    Check 'packing: untick -> 1 of 2 items' { Ui-Has -Text '1 of 2 items' }
    Ui-Shot 'travel-packing'
}

Step 'expenses' {
    T-Tab 'Expenses'; Ui-Tap -Tag 'fab_add'; Save-Form
    Check 'expense: empty amount rejected' { (Form-Open) -and (Ui-Has -Text 'Amount is required') }
    Ui-Fill 'field_amount' '0'; Save-Form
    Check 'expense: zero amount rejected' { (Form-Open) -and (Ui-Has -Text 'Amount must be greater than zero') }
    Ui-Fill 'field_amount' '400'; Pick 'field_category' 'Food'; Ui-Fill 'field_note' 'QA1dinner'; Save-Form
    Check 'expense: plain expense created' { (Form-Closed) -and (((Row-Texts 'Food') -join ' ') -like '*QA1dinner*400.00*') }
    Ui-Tap -Tag 'fab_add'
    Ui-Fill 'field_amount' '250.50'; Pick 'field_category' 'Transport'; Ui-HideKeyboard
    Ui-Tap -Tag 'switch_add_to_finance'
    if (-not ((Field-Text 'field_paid_from_account') -like "*$acct*")) { Pick 'field_paid_from_account' $acct }
    Save-Form
    Check 'expense: posted expense shows In Finance (account)' { (Form-Closed) -and (((Row-Texts 'Transport') -join ' ') -like "*In Finance ($acct)*250.50*") }
    Check 'expense: spent = 650.50 (2 expenses)' { (Num (After 'Spent')) -eq 650.50 -and (Ui-Has -Text '2 expenses') }
    Check 'expense: budget left = 1000 - 650.50 = 349.50' { (Num (After 'Budget left')) -eq 349.50 }
    Ui-Shot 'travel-expenses'
}

Step 'finance posting' {
    Check 'cross: finance account balance 1000 - 250.50 = 749.50' { (Fin-Balance) -eq 749.50 }
    Ui-Tap -Tag 'tab_Transactions'
    Check 'cross: finance lists the travel expense (from Travel)' { (Ui-Has -Text 'from Travel' -Contains) -and (Ui-Has -Text '250.50' -Contains) }
    Ui-Shot 'travel-in-finance'
}

Step 'edit' {
    Open-Trip; T-Tab 'Expenses'
    Row-Menu 'Food' 'Edit'; Ui-Fill 'field_amount' '900'; Save-Form
    Check 'edit expense: over budget by 150.50' { (Num (After 'Over budget by')) -eq 150.50 }
    Row-Menu 'Transport' 'Edit'; Ui-Fill 'field_amount' '300'; Save-Form
    Check 'edit posted expense: spent = 1200.00' { (Num (After 'Spent')) -eq 1200 }
    Ui-Back
    Row-Menu $row 'Edit'; Ui-Fill 'field_budget_optional' '2000'; Save-Form
    Check 'edit trip: list shows 1,200.00 of 2,000.00' { ((Row-Texts $row) -join ' ') -like '*1,200.00 of*2,000.00*' }
    Check 'edit posted expense: finance balance follows (700.00)' { (Fin-Balance) -eq 700 }
}

Step 'rotation' {
    Open-Trip; T-Tab 'Packing'; Ui-Tap -Tag 'fab_add'
    Ui-Fill 'field_item' 'QA1rotate'; Ui-HideKeyboard
    Check 'rotate: typed text survives rotation in packing form' { Rotate-InForm 'field_item' 'QA1rotate' }
    Cancel-Form
}

Step 'persistence' {
    Open-Trip
    Check 'persist: itinerary' { Ui-Has -Text 'QA1Museum' -Contains }
    T-Tab 'Packing'
    Check 'persist: packing state 1 of 2' { (Ui-Has -Text '1 of 2 items') -and (((Row-Texts 'QA1Museum') -join ' ') -like '*Packed*') }
    T-Tab 'Expenses'
    Check 'persist: expenses and budget left 800.00' { (Num (After 'Spent')) -eq 1200 -and (Num (After 'Budget left')) -eq 800 }
}

Step 'offline' {
    Airplane $true
    T-Tab 'Packing'; Ui-Tap -Tag 'fab_add'; Ui-Fill 'field_item' 'QA1Offline'; Save-Form
    Check 'offline: packing item added in airplane mode (1 of 3)' { (Ui-Has -Text 'QA1Offline') -and (Ui-Has -Text '1 of 3 items') }
    Airplane $false
}
Airplane $false

Step 'search' {
    Open-Tab 'Search'
        Check 'search: finds the trip' { Search-Hit $trip 'Travel' }
        Check 'search: finds the itinerary item' { Search-Hit 'QA1Museum' 'Travel' }
}

Step 'delete' {
    Open-Trip; T-Tab 'Packing'
    Row-Menu 'QA1Offline' 'Delete'
    Check 'delete packing: confirm dialog' { Ui-Has -Text 'Delete item?' }
    Check 'delete packing: gone, progress 1 of 2' { (Confirm-Delete) -and (Ui-Gone -Text 'QA1Offline') -and (Ui-Has -Text '1 of 2 items') }
    T-Tab 'Expenses'; Row-Menu 'Food' 'Delete'
    Check 'delete expense: confirmed, spent = 300.00' { (Confirm-Delete) -and (Num (After 'Spent')) -eq 300 }
    Ui-Back
    Row-Menu $row 'Delete'
    Check 'delete trip: confirm dialog mentions Finance' { (Ui-Has -Text 'Delete trip?') -and (Ui-Has -Text 'removed from Finance' -Contains) }
    Check 'delete trip: confirmed and gone' { (Confirm-Delete) -and (Ui-Gone -Text $row) }
    Check 'cascade: posted finance transaction removed (balance 1000.00)' { (Fin-Balance) -eq 1000 }
    Ui-Tap -Tag 'tab_Transactions'
    Check 'cascade: no travel transaction left in Finance' { -not (Ui-Has -Text 'from Travel' -Contains -TimeoutSec 1) }
    Open-Tab 'Search'
        Check 'cascade: itinerary item of deleted trip not found by search' { -not (Search-Hit 'QA1Museum' 'QA1Museum') }
    Open-Module finance; Ui-Tap -Tag 'tab_Accounts'; Row-Menu $acct 'Delete'; [void](Confirm-Delete)
}

Check 'travel: no crash recorded' { No-Crash }
Results-Save 'journey-travel'


