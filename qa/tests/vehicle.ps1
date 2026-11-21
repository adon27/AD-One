# QA1 journey: Vehicles (vehicle + fuel logs + service + documents).
. "$PSScriptRoot\_common.ps1"
$script:Results.Clear(); Log-Clear
$car = "QA1 Car $R"; $today = Get-Date
function V-Tab([string]$t) { Ui-Tap -Tag "tab_$t"; Start-Sleep -Milliseconds 400 }
function Open-Car { Open-Module vehicle; Ui-Tap -Text $car; Start-Sleep -Milliseconds 600 }
function D([datetime]$d) { $d.ToString('MMM d, yyyy', [Globalization.CultureInfo]::InvariantCulture) }
function Add-Fuel([datetime]$day, [string]$odo, [string]$qty, [string]$cost) {
    Ui-Tap -Tag 'fab_add'
    if ($day.Date -ne $today.Date) { Pick-Day 'field_date' $day }
    Ui-Fill 'field_odometer_km' $odo; Ui-Fill 'field_quantity_l' $qty; Ui-Fill 'field_total_cost' $cost
    Save-Form
}

Step 'vehicle validation + create' {
    Open-Module vehicle
    Check 'vehicle: module opens' { Ui-Has -Text 'Vehicles' }
    Ui-Tap -Tag 'fab_add'; Save-Form
    Check 'vehicle: empty name rejected' { (Form-Open) -and (Ui-Has -Text 'Name is required') }
    Ui-Fill 'field_name' $car; Ui-Fill 'field_year' '1200'; Save-Form
    Check 'vehicle: implausible year 1200 rejected' { Form-Open }
    "   screen: $(Screen)"
    Ui-Fill 'field_year' 'abcd'
    Check 'vehicle: letters cannot be typed into year' { -not ((Field-Text 'field_year') -like '*abcd*') }
    Cancel-Form
    Check 'vehicle: nothing saved after invalid attempts' { -not (Ui-Has -Text $car -TimeoutSec 1) }
    Ui-Tap -Tag 'fab_add'
    Ui-Fill 'field_name' $car; Ui-Fill 'field_make' 'Maruti'; Ui-Fill 'field_model' 'Swift'; Ui-Fill 'field_year' '2020'; Ui-Fill 'field_plate_number' 'KA01QA1'
    Save-Form
    Check 'vehicle: created with summary line' { (Form-Closed) -and (((Row-Texts $car) -join ' ') -like '*Maruti Swift*2020*KA01QA1*Petrol*') }
    Ui-Tap -Text $car; Start-Sleep -Milliseconds 600
    Check 'vehicle: detail opens with tabs' { (Ui-Has -Tag 'tab_Fuel') -and (Ui-Has -Text 'No fuel logs yet') }
}

Step 'fuel' {
    V-Tab 'Fuel'; Ui-Tap -Tag 'fab_add'; Save-Form
    Check 'fuel: empty form rejected (odometer, quantity, cost)' { (Form-Open) -and (Ui-Has -Text 'Odometer is required') -and (Ui-Has -Text 'Quantity is required') -and (Ui-Has -Text 'Cost is required') }
    Ui-Fill 'field_odometer_km' '0'; Ui-Fill 'field_quantity_l' '99999'; Ui-Fill 'field_total_cost' '10'; Save-Form
    Check 'fuel: zero odometer and huge quantity rejected' { (Form-Open) -and (Ui-Has -Text 'Odometer must be greater than zero') -and (Ui-Has -Text 'Quantity is too large') }
    Ui-Fill 'field_odometer_km' '100'; Ui-Fill 'field_quantity_l' '5'; Pick-Day 'field_date' $today.AddDays(2); Save-Form
    Check 'fuel: future date rejected' { (Form-Open) -and (Ui-Has -Text 'Date cannot be in the future') }
    Cancel-Form
    Check 'fuel: nothing saved after invalid attempts' { Ui-Has -Text 'No fuel logs yet' }
    Add-Fuel $today.AddDays(-4) '10000' '30' '3000'
    Check 'fuel: first fill saved; economy needs two fills' { (Form-Closed) -and (Ui-Has -Text 'Not enough data') -and (Ui-Has -Text '1 fill') }
    Add-Fuel $today.AddDays(-2) '10450' '30' '3150'
    Add-Fuel $today '10900' '25' '2700'
    Check 'fuel: three fills listed' { (Ui-Has -Text '3 fills') -and (Ui-Has -Text "$(D $today)*25 L" -Contains) }
    Check 'calc: economy = 900 km / 55 L = 16.36 km/L' { (After 'Fuel economy') -eq '16.36 km/L' }
    Check 'calc: cost per km = (3150+2700)/900 = 6.50' { (Num (After 'Cost per km')) -eq 6.50 }
    Check 'calc: total fuel spend = 8850.00' { (Num (After 'Total fuel spend')) -eq 8850 }
    Check 'calc: distance tracked = 900 km' { (After 'Distance tracked') -eq '900 km' }
    Ui-Shot 'vehicle-fuel'
    Ui-Tap -Tag 'fab_add'; Ui-Fill 'field_odometer_km' '9000'; Ui-HideKeyboard
    Check 'fuel: lower odometer than earlier fill shows a warning in the form' { Ui-Has -Text 'Warning' -Contains }
    Cancel-Form
}

Step 'service' {
    V-Tab 'Service'; Ui-Tap -Tag 'fab_add'; Save-Form
    Check 'service: empty type rejected' { (Form-Open) -and (Ui-Has -Text 'Service type is required') }
    Ui-Fill 'field_service_type' 'QA1Oil'; Ui-Fill 'field_cost' '1500'; Ui-HideKeyboard; Ui-ScrollDown
    Pick-Day 'field_next_due_date_optional' $today.AddDays(-3); Save-Form
    Check 'service: next due before service date rejected' { (Form-Open) -and (Ui-Has -Text 'Next due date must be after the service date') }
    Pick-Day 'field_next_due_date_optional' $today.AddDays(5); Save-Form
    Check 'service: created with next-due line' { (Form-Closed) -and (((Row-Texts 'QA1Oil') -join ' ') -like "Next due $(D $today.AddDays(5))*1,500.00*") }
    Ui-Tap -Tag 'fab_add'; Ui-Fill 'field_service_type' 'QA1Tyres'; Ui-Fill 'field_cost' '500.25'; Save-Form
    Check 'calc: total service spend = 2000.25 (2 records)' { (Num (After 'Total service spend')) -eq 2000.25 -and (Ui-Has -Text '2 records') }
    Ui-Shot 'vehicle-service'
}

Step 'documents' {
    V-Tab 'Documents'; Ui-Tap -Tag 'fab_add'; Save-Form
    Check 'doc: missing expiry rejected' { (Form-Open) -and (Ui-Has -Text 'Expiry date is required') }
    Ui-Fill 'field_remind_days_before' ''; Save-Form
    Check 'doc: empty remind days rejected' { (Form-Open) -and (Ui-Has -Text 'Remind days is required') }
    Ui-Fill 'field_remind_days_before' '15'; Ui-Fill 'field_document_number' 'POL123'
    Pick-Day 'field_expiry_date' $today.AddDays(5); Save-Form
    Check 'doc: insurance expiring in 5 days shows Expiring soon' { (Form-Closed) -and (((Row-Texts "Insurance $([char]0xB7) POL123") -join ' ') -like '*Expiring soon*') }
    Ui-Tap -Tag 'fab_add'; Pick 'field_document_type' 'Pollution'; Pick-Day 'field_expiry_date' $today.AddDays(-3); Save-Form
    Check 'doc: pollution expired 3 days ago shows Expired' { (Form-Closed) -and (((Row-Texts 'Pollution') -join ' ') -like '*Expired*') }
    "   screen: $(Screen)"
    Ui-Shot 'vehicle-documents'
    Ui-Back
    Check 'vehicle list: alerts 1 document expired, 1 expiring soon' { ((Row-Texts $car) -join ' ') -like '*1 document expired*1 expiring soon*' }
}

Step 'edit' {
    Open-Car; V-Tab 'Fuel'
    Ui-Tap -Desc "More options for $(D $today)" -Contains; Ui-Tap -Text 'Edit'
    Check 'edit fuel: form prefilled' { (Field-Text 'field_quantity_l') -eq '25' -and (Field-Text 'field_odometer_km') -eq '10900' }
    Ui-Fill 'field_quantity_l' '30'; Save-Form
    Check 'edit fuel: economy recalculated 900/60 = 15 km/L' { (After 'Fuel economy') -eq '15 km/L' }
    Ui-Back
    Row-Menu $car 'Edit'; Ui-Fill 'field_model' 'Baleno'; Save-Form
    Check 'edit vehicle: summary updated' { ((Row-Texts $car) -join ' ') -like '*Maruti Baleno*' }
    Ui-Tap -Text $car; V-Tab 'Service'
    Row-Menu 'QA1Tyres' 'Edit'; Ui-Fill 'field_cost' '1000'; Save-Form
    Check 'edit service: total service spend = 2500.00' { (Num (After 'Total service spend')) -eq 2500 }
}

Step 'rotation' {
    V-Tab 'Fuel'; Ui-Tap -Tag 'fab_add'; Ui-Fill 'field_odometer_km' '12345'; Ui-HideKeyboard
    Check 'rotate: typed odometer survives rotation' { Rotate-InForm 'field_odometer_km' '12345' }
    Cancel-Form
}

Step 'persistence' {
    Open-Car
    Check 'persist: fuel stats (15 km/L, 9150.00... spend 8850.00, 3 fills)' { (After 'Fuel economy') -eq '15 km/L' -and (Num (After 'Total fuel spend')) -eq 8850 -and (Ui-Has -Text '3 fills') }
    V-Tab 'Service'
    Check 'persist: services' { (Ui-Has -Text 'QA1Oil') -and (Num (After 'Total service spend')) -eq 2500 }
    V-Tab 'Documents'
    Check 'persist: documents' { (Ui-Has -Text 'Pollution') -and (Ui-Has -Text 'POL123' -Contains) }
}

Step 'offline' {
    Airplane $true
    V-Tab 'Service'; Ui-Tap -Tag 'fab_add'; Ui-Fill 'field_service_type' 'QA1Offline'; Ui-Fill 'field_cost' '100'; Save-Form
    Check 'offline: service added in airplane mode (total 2600.00)' { (Ui-Has -Text 'QA1Offline') -and (Num (After 'Total service spend')) -eq 2600 }
    Airplane $false
}
Airplane $false

Step 'search + dashboard' {
    Open-Tab 'Search'
        Check 'search: finds the vehicle' { Search-Hit $car 'Vehicles' }
        Check 'search: finds the vehicle by plate' { Search-Hit 'KA01QA1' 'Vehicles' }
    "   info: service record searchable = $(Search-Hit 'QA1Oil' 'Vehicles') (service records / documents are not part of global search)"
    Ui-Tap -Tag 'tab_Dashboard'; Start-Sleep 1
    Check 'dashboard: alert for the expired vehicle document' { Ui-Has -Text 'vehicle document expired' -Contains }
    "   dashboard: $(Screen)"
    Ui-Shot 'vehicle-dashboard'
}

Step 'delete' {
    Open-Car; V-Tab 'Fuel'
    Ui-Tap -Desc "More options for $(D $today)" -Contains; Ui-Tap -Text 'Delete'
    Check 'delete fuel: confirm dialog' { Ui-Has -Text 'Delete fuel log?' }
    Check 'delete fuel: confirmed; 2 fills left' { (Confirm-Delete) -and (Ui-Has -Text '2 fills') }
    Check 'delete fuel: economy 450/30 = 15 km/L, cost/km 3150/450 = 7.00, distance 450 km' { (After 'Fuel economy') -eq '15 km/L' -and (Num (After 'Cost per km')) -eq 7 -and (After 'Distance tracked') -eq '450 km' }
    V-Tab 'Service'; Row-Menu 'QA1Offline' 'Delete'
    Check 'delete service: confirmed, total back to 2500.00' { (Confirm-Delete) -and (Ui-Gone -Text 'QA1Offline') -and (Num (After 'Total service spend')) -eq 2500 }
    V-Tab 'Documents'; Row-Menu "Insurance $([char]0xB7) POL123" 'Delete'
    Check 'delete doc: confirmed and gone' { (Confirm-Delete) -and (Ui-Gone -Text 'POL123' -Contains) }
    Ui-Back
    Check 'vehicle list: expiring-soon alert cleared, expired remains' { $t = (Row-Texts $car) -join ' '; ($t -like '*1 document expired*') -and ($t -notlike '*expiring soon*') }
    Row-Menu $car 'Delete'
    Check 'delete vehicle: confirm dialog' { Ui-Has -Text 'Delete vehicle?' }
    Check 'delete vehicle: confirmed and gone' { (Confirm-Delete) -and (Ui-Gone -Text $car) }
    Open-Tab 'Dashboard'
    Check 'cascade: dashboard alert for the deleted vehicle''s expired document is gone' { -not (Ui-Has -Text 'vehicle document expired' -Contains -TimeoutSec 2) }
    Open-Tab 'Search'
    Check 'cascade: deleted vehicle not found by search' { -not (Search-Hit $car $car) }
}

Check 'vehicle: no crash recorded' { No-Crash }
Results-Save 'journey-vehicle'


