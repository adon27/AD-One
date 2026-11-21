# QA1 journey: Shopping & Home (lists + items + inventory + chores).
. "$PSScriptRoot\_common.ps1"
$script:Results.Clear(); Log-Clear
$list = "QA1 List $R"; $today = Get-Date
function S-Tab([string]$t) { Ui-Tap -Tag "tab_$t"; Start-Sleep -Milliseconds 400 }
function Open-List { Open-Module shopping; Ui-Tap -Text $list; Start-Sleep -Milliseconds 600 }
function Sd([datetime]$d) { $d.ToString('d MMM', [Globalization.CultureInfo]::InvariantCulture) }
function Add-Item([string]$name, [string]$qty, [string]$unit, [string]$price) {
    Ui-Tap -Tag 'fab_add'
    Ui-Fill 'field_item_name' $name; Ui-Fill 'field_quantity' $qty
    if ($unit) { Ui-Fill 'field_unit' $unit }
    if ($price) { Ui-Fill 'field_estimated_price_per_unit' $price }
    Save-Form
}

Step 'lists' {
    Open-Module shopping
    Check 'shopping: module opens' { (Ui-Has -Text 'Shopping & Home') -and (Ui-Has -Tag 'tab_Lists') }
    Ui-Tap -Tag 'fab_add'; Save-Form
    Check 'list: empty name rejected' { (Form-Open) -and (Ui-Has -Text 'List name is required') }
    Ui-Fill 'field_list_name' '   '; Save-Form
    Check 'list: blank (spaces) name rejected' { (Form-Open) -and (Ui-Has -Text 'List name is required') }
    Ui-Fill 'field_list_name' $list; Save-Form
    Check 'list: created with No items' { (Form-Closed) -and (((Row-Texts $list) -join ' ') -like 'No items*') }
    Ui-Tap -Text $list; Start-Sleep -Milliseconds 600
    Check 'list: detail opens empty' { (Ui-Has -Text 'No items yet') -and (Ui-Has -Text '0 of 0') }
}

Step 'items' {
    Ui-Tap -Tag 'fab_add'; Save-Form
    Check 'item: empty name rejected' { (Form-Open) -and (Ui-Has -Text 'Item name is required') }
    Ui-Fill 'field_item_name' 'QA1Milk'; Ui-Fill 'field_quantity' '0'; Ui-Fill 'field_estimated_price_per_unit' '1.234'; Save-Form
    Check 'item: zero quantity rejected' { (Form-Open) -and (Ui-Has -Text 'Quantity must be greater than zero') }
    Check 'item: bad price rejected' { Ui-Has -Text 'Enter a valid amount' -Contains }
    Ui-Fill 'field_quantity' '99999999999'; Save-Form
    Check 'item: huge quantity rejected' { (Form-Open) -and (Ui-Has -Text 'Quantity is too large') }
    Cancel-Form
    Check 'item: nothing saved after invalid attempts' { Ui-Has -Text 'No items yet' }
    Add-Item 'QA1Milk' '2' 'L' '55.50'
    Check 'item: created; line total 2 x 55.50 = 111.00' { (Form-Closed) -and (((Row-Texts 'QA1Milk') -join ' ') -like '2 L*111.00*') }
    Add-Item 'QA1Rice' '1.5' 'kg' '80'
    Check 'item: decimal quantity; line total 1.5 x 80 = 120.00' { ((Row-Texts 'QA1Rice') -join ' ') -like '1.5 kg*120.00*' }
    Check 'calc: whole list = 231.00, still to buy = 231.00, 0 of 2' { (Num (After 'Whole list')) -eq 231 -and (Num (After 'Still to buy')) -eq 231 -and (Ui-Has -Text '0 of 2') }
    Ui-Tap -Desc 'Check off QA1Milk'
    Check 'check off: 1 of 2, still to buy = 120.00, whole list unchanged' { (Ui-Has -Text '1 of 2') -and (Num (After 'Still to buy')) -eq 120 -and (Num (After 'Whole list')) -eq 231 }
    Ui-Shot 'shopping-list'
    Row-Menu 'QA1Rice' 'Edit'
    Check 'edit item: form prefilled' { (Field-Text 'field_quantity') -eq '1.5' -and (Field-Text 'field_estimated_price_per_unit') -eq '80.00' }
    Ui-Fill 'field_quantity' '2'; Save-Form
    Check 'edit item: line 160.00, whole list 271.00, still to buy 160.00' { (((Row-Texts 'QA1Rice') -join ' ') -like '2 kg*160.00*') -and (Num (After 'Whole list')) -eq 271 -and (Num (After 'Still to buy')) -eq 160 }
    Ui-Back
    Check 'list row: 1 of 2 checked' { ((Row-Texts $list) -join ' ') -like '1 of 2 checked*' }
}

Step 'inventory' {
    S-Tab 'Inventory'; Ui-Tap -Tag 'fab_add'
    Ui-Fill 'field_quantity' ''; Save-Form
    Check 'inventory: empty name rejected' { (Form-Open) -and (Ui-Has -Text 'Name is required') }
    "   screen: $(Screen)"
    Ui-Fill 'field_name' 'QA1Flour'; Ui-Fill 'field_location' 'Shelf'; Ui-Fill 'field_quantity' '2'; Ui-Fill 'field_minimum_quantity_low_stock_alert' '3'
    Pick-Day 'field_expiry_date' $today.AddDays(2); Save-Form
    Check 'inventory: created; shows quantity 2 and expiry label' { (Form-Closed) -and (((Row-Texts 'QA1Flour') -join ' ') -like '*Expires in 2 days*Shelf*2*') }
    "   row: $((Row-Texts 'QA1Flour') -join ' | ')"
    Ui-Tap -Tag 'chip_Low stock'
    Check 'inventory: 2 < min 3 -> listed under Low stock' { Ui-Has -Text 'QA1Flour' }
    Ui-Tap -Tag 'chip_All'
    Ui-Tap -Desc 'Increase QA1Flour'; Ui-Tap -Desc 'Increase QA1Flour'
    Check 'inventory: + twice -> quantity 4' { (Row-Texts 'QA1Flour') -contains '4' }
    Ui-Tap -Tag 'chip_Low stock'
    Check 'inventory: 4 >= min 3 -> no longer Low stock' { -not (Ui-Has -Text 'QA1Flour' -TimeoutSec 1) }
    Ui-Tap -Tag 'chip_Expiring'
    Check 'inventory: listed under Expiring' { Ui-Has -Text 'QA1Flour' }
    Ui-Tap -Tag 'chip_All'
    Ui-Tap -Desc 'Decrease QA1Flour'
    Check 'inventory: - once -> quantity 3' { (Row-Texts 'QA1Flour') -contains '3' }
    Ui-Shot 'shopping-inventory'
    Row-Menu 'QA1Flour' 'Add to shopping list'
    Check 'inventory: add-to-list dialog offers the list' { (Ui-Has -Text 'Add to shopping list') -and ((Field-Text 'field_shopping_list') -like "*$list*") }
    Save-Form
    S-Tab 'Lists'
    Check 'inventory -> list: list now has 3 items (1 of 3 checked)' { ((Row-Texts $list) -join ' ') -like '1 of 3 checked*' }
}

Step 'chores' {
    S-Tab 'Chores'; Ui-Tap -Tag 'fab_add'; Save-Form
    Check 'chore: empty title rejected' { (Form-Open) -and (Ui-Has -Text 'Title is required') }
    Ui-Fill 'field_title' 'QA1Sweep'; Ui-Fill 'field_repeat_every_days_0_one_off' '9999'; Save-Form
    Check 'chore: interval 9999 rejected' { (Form-Open) -and (Ui-Has -Text 'Repeat interval must be between' -Contains) }
    Ui-Fill 'field_repeat_every_days_0_one_off' '3'; Save-Form
    Check 'chore: created, due today, every 3 days' { (Form-Closed) -and (((Row-Texts 'QA1Sweep') -join ' ') -like "Due today ($(Sd $today))*Every 3 days*") }
    Ui-Tap -Desc 'Mark QA1Sweep done'
    Check 'chore: done -> next due today+3, last done today' { ((Row-Texts 'QA1Sweep') -join ' ') -like "*($(Sd $today.AddDays(3)))*Every 3 days*Last done $(Sd $today)*" }
    "   row: $((Row-Texts 'QA1Sweep') -join ' | ')"
    Row-Menu 'QA1Sweep' 'Edit'; Ui-Fill 'field_title' 'QA1Mop'; Ui-Fill 'field_repeat_every_days_0_one_off' '7'; Save-Form
    Check 'edit chore: renamed, every week' { ((Row-Texts 'QA1Mop') -join ' ') -like '*Every week*' }
    Ui-Shot 'shopping-chores'
}

Step 'rotation' {
    Open-List; Ui-Tap -Tag 'fab_add'; Ui-Fill 'field_item_name' 'QA1rotate'; Ui-HideKeyboard
    Check 'rotate: typed item name survives rotation' { Rotate-InForm 'field_item_name' 'QA1rotate' }
    Cancel-Form
}

Step 'persistence' {
    Open-List
    Check 'persist: items, checked state and totals' { (Ui-Has -Text '1 of 3') -and (((Row-Texts 'QA1Milk') -join ' ') -like 'Checked*') -and (Num (After 'Whole list')) -eq 271 }
    Ui-Back; S-Tab 'Inventory'
    Check 'persist: inventory quantity 3' { (Row-Texts 'QA1Flour') -contains '3' }
    S-Tab 'Chores'
    Check 'persist: chore' { Ui-Has -Text 'QA1Mop' }
}

Step 'offline' {
    Airplane $true
    S-Tab 'Lists'; Ui-Tap -Text $list; Start-Sleep -Milliseconds 500
    Add-Item 'QA1Offline' '1' '' '9'
    Check 'offline: item added in airplane mode (whole list 280.00)' { (Ui-Has -Text 'QA1Offline') -and (Num (After 'Whole list')) -eq 280 }
    Airplane $false
}
Airplane $false

Step 'search' {
    Open-Tab 'Search'
        Check 'search: finds the shopping item' { Search-Hit 'QA1Rice' 'Shopping' }
        Check 'search: finds the chore' { Search-Hit 'QA1Mop' 'Shopping' }
}

Step 'delete' {
    Open-List
    Row-Menu 'QA1Offline' 'Delete'
    Check 'delete item: confirm dialog' { Ui-Has -Text 'Delete item?' }
    Check 'delete item: gone, whole list 271.00' { (Confirm-Delete) -and (Ui-Gone -Text 'QA1Offline') -and (Num (After 'Whole list')) -eq 271 }
    Ui-Tap -Text 'Clear checked'
    Check 'clear checked: confirm dialog states 1 item' { (Ui-Has -Text 'Clear checked items?') -and (Ui-Has -Text '1 checked item(s)' -Contains) }
    Check 'clear checked: milk removed, whole list 160.00, 0 of 2' { (Confirm-Delete) -and (Ui-Gone -Text 'QA1Milk') -and (Num (After 'Whole list')) -eq 160 -and (Ui-Has -Text '0 of 2') }
    Ui-Back; S-Tab 'Inventory'; Row-Menu 'QA1Flour' 'Delete'
    Check 'delete inventory: confirmed and gone' { (Confirm-Delete) -and (Ui-Gone -Text 'QA1Flour') }
    S-Tab 'Chores'; Row-Menu 'QA1Mop' 'Delete'
    Check 'delete chore: confirm dialog' { Ui-Has -Text 'Delete chore?' }
    Check 'delete chore: confirmed and gone' { (Confirm-Delete) -and (Ui-Gone -Text 'QA1Mop') }
    S-Tab 'Lists'; Row-Menu $list 'Delete'
    Check 'delete list: confirm dialog states 2 item(s)' { (Ui-Has -Text 'Delete list?') -and (Ui-Has -Text 'its 2 item(s)' -Contains) }
    Check 'delete list: confirmed and gone' { (Confirm-Delete) -and (Ui-Gone -Text $list) }
    Open-Tab 'Search'
        Check 'cascade: item of deleted list not found by search' { -not (Search-Hit 'QA1Rice' 'QA1Rice') }
}

Check 'shopping: no crash recorded' { No-Crash }
Results-Save 'journey-shopping'


