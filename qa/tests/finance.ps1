# QA1 journey: Finance. Re-runnable; all records use the "QA1 ... <suffix>" naming.
. "$PSScriptRoot\_common.ps1"
$script:Results.Clear(); Log-Clear
$bank = "QA1 Bank $R"; $cash = "QA1 Cash $R"; $cat = "QA1 Cat $R"; $inc = "QA1 Inc $R"; $note = "QA1lunch$R"

function Fin-Tab([string]$t) { Ui-Tap -Tag "tab_$t"; Start-Sleep -Milliseconds 400 }
function Overview {
    Fin-Tab 'Overview'
    @{ Income = (Num (After 'Income')); Expense = (Num (After 'Expense')); Net = (Num (After 'Net this month')); Total = (Num (After 'Total balance')) }
}
function Acct-Balance([string]$name) { Fin-Tab 'Accounts'; $r = Row-Texts $name; if ($r.Count -ge 2) { Num $r[1] } else { $null } }
function New-Tx([string]$type, [string]$amount, [string]$from, [string]$to, [string]$category, [string]$n) {
    Fin-Tab 'Transactions'; Ui-Tap -Tag 'fab_add'
    Ui-Tap -Tag "chip_$type"
    Ui-Fill 'field_amount' $amount
    if ($type -eq 'Transfer') { Pick 'field_from_account' $from; Pick 'field_to_account' $to }
    else { Pick 'field_account' $from; if ($category) { Pick 'field_category' $category } }
    if ($n) { Ui-Fill 'field_note' $n }
    Save-Form
}

Step 'open' {
    Open-Module finance
    Check 'finance: module opens from Modules tab' { (Ui-Has -Text 'Finance') -and (Ui-Has -Tag 'tab_Overview') }
    $script:base = Overview
}

# ---------- 2. invalid input ----------
Step 'account validation' {
    Fin-Tab 'Accounts'; Ui-Tap -Tag 'fab_add'
    Save-Form
    Check 'account: empty name rejected, form stays open' { (Form-Open) -and (Ui-Has -Text 'Account name is required') }
    Ui-Fill 'field_account_name' $bank
    Ui-Fill 'field_opening_balance' 'abc'
    Check 'account: letters cannot be typed into opening balance' { -not ((Field-Text 'field_opening_balance') -like '*abc*') }
    Ui-Fill 'field_opening_balance' '1.234'
    Save-Form
    Check 'account: 3-decimal opening balance rejected' { (Form-Open) -and (Ui-Has -Text 'Enter a valid amount' -Contains) }
    Ui-Fill 'field_opening_balance' '99999999999999'
    Save-Form
    Check 'account: huge opening balance rejected' { (Form-Open) -and (Ui-Has -Text 'Enter a valid amount' -Contains) }
    Cancel-Form
    Check 'account: nothing saved after invalid attempts' { -not (Ui-Has -Text $bank -TimeoutSec 1) }
}

# ---------- 3. create ----------
Step 'create accounts' {
    Fin-Tab 'Accounts'; Ui-Tap -Tag 'fab_add'
    Ui-Fill 'field_account_name' $bank; Ui-Fill 'field_opening_balance' '10000'; Save-Form
    Check 'account: bank created' { (Form-Closed) -and (Ui-Has -Text $bank) }
    Ui-Tap -Tag 'fab_add'
    Ui-Fill 'field_account_name' $cash; Pick 'field_type' 'Cash'; Ui-Fill 'field_opening_balance' '500.50'; Save-Form
    Check 'account: cash created with type Cash' { (Form-Closed) -and (((Row-Texts $cash) -join ' ') -like 'Cash*500.50*') }
    Ui-Tap -Tag 'fab_add'
    Ui-Fill 'field_account_name' $bank.ToLower(); Save-Form
    Check 'account: duplicate name (different case) rejected' { (Form-Open) -and (Ui-Has -Text 'already exists' -Contains) }
    Cancel-Form
    Check 'account: opening balances shown' { (Acct-Balance $bank) -eq 10000 -and (Acct-Balance $cash) -eq 500.50 }
    Check 'account: total balance = baseline + 10500.50' { (Num (After 'Total balance')) -eq ($base.Total + 10500.50) }
}

Step 'categories' {
    Fin-Tab 'Categories'
    Check 'category: default categories exist' { (Ui-Has -Text 'Groceries') -and (Ui-Has -Text 'Food & Dining') }
    Ui-Tap -Tag 'fab_add'; Save-Form
    Check 'category: empty name rejected' { (Form-Open) -and (Ui-Has -Text 'Category name is required') }
    Ui-Fill 'field_category_name' 'groceries'; Save-Form
    Check 'category: duplicate rejected' { (Form-Open) -and (Ui-Has -Text 'already exists' -Contains) }
    Ui-Fill 'field_category_name' $cat; Save-Form
    Check 'category: expense category created' { Form-Closed }
    Ui-Tap -Tag 'fab_add'; Ui-Fill 'field_category_name' $inc; Pick 'field_kind' 'Income'; Save-Form
    Check 'category: income category created' { Form-Closed }
}

Step 'transaction validation' {
    Fin-Tab 'Transactions'; Ui-Tap -Tag 'fab_add'
    Save-Form
    Check 'tx: empty form rejected (amount + account errors)' { (Form-Open) -and (Ui-Has -Text 'Amount is required') -and (Ui-Has -Text 'Account is required') }
    Ui-Fill 'field_amount' '0'; Save-Form
    Check 'tx: zero amount rejected' { (Form-Open) -and (Ui-Has -Text 'Amount must be greater than zero') }
    Ui-Fill 'field_amount' '-5'
    Check 'tx: minus sign cannot be typed' { -not ((Field-Text 'field_amount') -like '*-*') }
    Ui-Fill 'field_amount' '99999999999999'; Pick 'field_account' $bank; Save-Form
    Check 'tx: huge amount rejected' { (Form-Open) -and (Ui-Has -Text 'Enter a valid amount' -Contains) }
    Ui-Tap -Tag 'chip_Transfer'; Ui-Fill 'field_amount' '10'; Save-Form
    Check 'tx: transfer without destination rejected' { (Form-Open) -and (Ui-Has -Text 'Destination account is required') }
    Cancel-Form
    Check 'tx: nothing saved after invalid attempts' { (Acct-Balance $bank) -eq 10000 }
}

Step 'create transactions' {
    New-Tx 'Expense' '1250.50' $bank $null $cat $note
    Check 'tx: expense created and listed' { (Form-Closed) -and ((Row-Texts $cat) -join ' ') -like "*$bank*$note*1,250.50*" }
    New-Tx 'Expense' '300' $cash $null 'Groceries' $null
    Check 'tx: second expense created' { (Form-Closed) -and (Ui-Has -Text 'Groceries') }
    New-Tx 'Income' '5000' $bank $null $inc $null
    Check 'tx: income created with + sign' { (Form-Closed) -and ((Row-Texts $inc) -join ' ') -like '*+*5,000.00*' }
    New-Tx 'Transfer' '2000' $bank $cash $null $null
    Check 'tx: transfer created' { (Form-Closed) -and ((Row-Texts 'Transfer') -join ' ') -like "*$bank*$cash*2,000.00*" }
    Ui-Tap -Tag 'chip_Income'
    Check 'tx: type filter Income hides expenses' { (Ui-Has -Text $inc) -and -not (Ui-Has -Text $cat -TimeoutSec 1) }
    Ui-Tap -Tag 'chip_All'
}

# ---------- 4. computed values ----------
Step 'computed' {
    Check 'calc: bank = 10000 - 1250.50 + 5000 - 2000 = 11749.50' { (Acct-Balance $bank) -eq 11749.50 }
    Check 'calc: cash = 500.50 - 300 + 2000 = 2200.50' { (Acct-Balance $cash) -eq 2200.50 }
    $o = Overview
    Check 'calc: month income +5000 (transfer not counted)' { $o.Income -eq ($base.Income + 5000) }
    Check 'calc: month expense +1550.50' { $o.Expense -eq ($base.Expense + 1550.50) }
    Check 'calc: net = income - expense' { $o.Net -eq ($o.Income - $o.Expense) }
    Check 'calc: total balance +13950.00' { $o.Total -eq ($base.Total + 13950.00) }
    Ui-Shot 'finance-overview'
}

Step 'budget' {
    Fin-Tab 'Budgets'; Ui-Tap -Tag 'fab_add'; Save-Form
    Check 'budget: empty form rejected' { (Form-Open) -and (Ui-Has -Text 'Pick an expense category') -and (Ui-Has -Text 'Monthly limit is required') }
    Pick 'field_category' $cat; Ui-Fill 'field_monthly_limit' '0'; Save-Form
    Check 'budget: zero limit rejected' { (Form-Open) -and (Ui-Has -Text 'Monthly limit must be greater than zero') }
    Ui-Fill 'field_monthly_limit' '2000'; Save-Form
    Check 'budget: created' { (Form-Closed) -and (Ui-Has -Text $cat) }
    Check 'budget: 2000 - 1250.50 = 749.50 left, 62% used' { ((Row-Texts $cat) -join " ") -like '*749.50 left (62% used)' }
    Check 'budget: progress label shows spent of limit' { Ui-Has -Text '1,250.50 of' -Contains }
    Ui-Shot 'finance-budget'
}

# ---------- 5. edit ----------
Step 'edit' {
    Fin-Tab 'Transactions'; Row-Menu $cat 'Edit'
    Check 'edit tx: form prefilled' { (Field-Text 'field_amount') -eq '1250.50' }
    Ui-Fill 'field_amount' '2500'; Save-Form
    Check 'edit tx: amount updated in list' { (Form-Closed) -and ((Row-Texts $cat) -join ' ') -like '*2,500.00*' }
    Check 'edit tx: bank balance follows (10500.00)' { (Acct-Balance $bank) -eq 10500 }
    Fin-Tab 'Budgets'
    Check 'edit tx: budget now over by 500.00 (125% used)' { ((Row-Texts $cat) -join " ") -like 'Over budget by*500.00 (125% used)' }
    Row-Menu $cat 'Edit'; Ui-Fill 'field_monthly_limit' '5000'; Save-Form
    Check 'edit budget: 5000 limit -> 2500.00 left (50% used)' { ((Row-Texts $cat) -join " ") -like '*2,500.00 left (50% used)' }
    Fin-Tab 'Accounts'; Row-Menu $bank 'Edit'
    Ui-Fill 'field_opening_balance' '20000'; Save-Form
    Check 'edit account: opening 20000 -> balance 20500.00' { (Acct-Balance $bank) -eq 20500 }
}

# ---------- 10. rotation inside a form ----------
Step 'rotation' {
    Fin-Tab 'Transactions'; Ui-Tap -Tag 'fab_add'
    Ui-Fill 'field_note' 'QA1rotate'; Ui-Fill 'field_amount' '77'; Ui-HideKeyboard
    Check 'rotate: typed note survives rotation both ways' { Rotate-InForm 'field_note' 'QA1rotate' }
    Check 'rotate: amount survives and form still open' { (Form-Open) -and ((Field-Text 'field_amount') -eq '77') }
    Cancel-Form
}

# ---------- 6. persistence ----------
Step 'persistence' {
    Open-Module finance
    Check 'persist: balances after force-stop' { (Acct-Balance $bank) -eq 20500 -and (Acct-Balance $cash) -eq 2200.50 }
    Fin-Tab 'Transactions'
    Check 'persist: transactions after force-stop' { (Ui-Has -Text $cat) -and (Ui-Has -Text $inc) -and (Ui-Has -Text 'Transfer') }
    Fin-Tab 'Budgets'
    Check 'persist: budget after force-stop' { ((Row-Texts $cat) -join " ") -like '*2,500.00 left (50% used)' }
}

# ---------- 9. cross-module ----------
Step 'cross-module' {
    $o = Overview
    Open-Tab 'Dashboard'
    $t = Screen
    Check 'dashboard: This month income matches Finance' { (Num (After 'Income')) -eq $o.Income }
    Check 'dashboard: This month spent matches Finance' { (Num (After 'Spent')) -eq $o.Expense }
    Check 'dashboard: net matches' { (Num ((After 'Net') -replace '^\+', '')) -eq $o.Net }
    Ui-Shot 'finance-dashboard'
    Ui-Tap -Tag 'tab_Search'
        Check 'search: finds the transaction by note' { Search-Hit $note 'Finance' }
        Check 'search: finds the account by name' { Search-Hit $bank 'Finance' }
    Ui-Shot 'finance-search'
}

# ---------- 8. offline ----------
Step 'offline' {
    Airplane $true
    Open-Module finance
    New-Tx 'Expense' '49.50' $cash $null 'Transport' 'QA1offline'
    Check 'offline: expense saved in airplane mode' { (Form-Closed) -and (Ui-Has -Text 'Transport') }
    Check 'offline: cash balance 2151.00' { (Acct-Balance $cash) -eq 2151.00 }
    Airplane $false
}
Airplane $false

# ---------- 7. delete + cascades ----------
Step 'delete' {
    Open-Module finance
    Fin-Tab 'Transactions'; Row-Menu 'Transfer' 'Delete'
    Check 'delete tx: confirm dialog appears' { Ui-Has -Text 'Delete transaction?' }
    Ui-Tap -Tag 'dialog_cancel'
    Check 'delete tx: cancel keeps it' { Ui-Has -Text 'Transfer' }
    Row-Menu 'Transfer' 'Delete'
    Check 'delete tx: confirmed and gone' { (Confirm-Delete) -and -not (Ui-FindNode -Desc 'More options for Transfer') }
    Check 'delete tx: balances revert (bank 22500, cash 151.00)' { (Acct-Balance $bank) -eq 22500 -and (Acct-Balance $cash) -eq 151 }
    Fin-Tab 'Budgets'; Row-Menu $cat 'Delete'
    Check 'delete budget: confirmed and gone' { (Confirm-Delete) -and (Ui-Gone -Text $cat) }
    Fin-Tab 'Categories'; Ui-ScrollDown; Row-Menu $cat 'Delete'
    Check 'delete category: confirm dialog appears' { Ui-Has -Text 'Delete category?' }
    Check 'delete category: confirmed and gone' { (Confirm-Delete) -and (Ui-Gone -Text $cat) }
    Fin-Tab 'Transactions'
    Check 'delete category: its expense kept as Uncategorised' { ((Row-Texts 'Uncategorised expense') -join ' ') -like '*2,500.00*' }
    Fin-Tab 'Accounts'; Row-Menu $bank 'Delete'
    Check 'delete account: confirm dialog appears' { Ui-Has -Text 'Delete account?' }
    Check 'delete account: confirmed and gone' { (Confirm-Delete) -and (Ui-Gone -Text $bank) }
    Fin-Tab 'Transactions'
    Check 'delete account: its transactions are removed (cascade)' { -not (Ui-Has -Text 'Uncategorised expense' -TimeoutSec 1) -and -not (Ui-Has -Text $inc -TimeoutSec 1) }
    $o = Overview
    Check 'delete account: month income back to baseline' { $o.Income -eq $base.Income }
    Check 'delete account: month expense = baseline + 349.50 (cash only)' { $o.Expense -eq ($base.Expense + 349.50) }
    Fin-Tab 'Accounts'; Row-Menu $cash 'Delete'
    Check 'delete last account: gone' { (Confirm-Delete) -and (Ui-Gone -Text $cash) }
    $o = Overview
    Check 'cleanup: totals back to baseline' { $o.Income -eq $base.Income -and $o.Expense -eq $base.Expense -and $o.Total -eq $base.Total }
    Fin-Tab 'Categories'; Ui-ScrollDown; Ui-ScrollDown; Row-Menu $inc 'Delete'; [void](Confirm-Delete)
}

Check 'finance: no crash recorded' { No-Crash }
Results-Save 'journey-finance'


