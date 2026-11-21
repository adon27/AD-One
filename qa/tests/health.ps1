# QA1 journey: Health & Fitness (water, weight, blood pressure, steps, workouts, goals).
. "$PSScriptRoot\_common.ps1"
$script:Results.Clear(); Log-Clear
$run = "QA1Run$R"; $yoga = "QA1Yoga$R"; $today = Get-Date
function H-Tab([string]$t) { Ui-Tap -Tag "tab_$t"; Start-Sleep -Milliseconds 400 }
function Water {
    # "750 / 2000 ml ..." -> @(750, 2000)
    $t = (Texts | Where-Object { $_ -match '^\d+ / \d+ ml' } | Select-Object -First 1)
    if ($t -match '^(\d+) / (\d+) ml') { @([int]$Matches[1], [int]$Matches[2]) } else { $null }
}
function Mins([string]$s) { $m = 0; if ($s -match '(\d+)h') { $m += 60 * [int]$Matches[1] }; if ($s -match '(\d+)m') { $m += [int]$Matches[1] }; $m }
function Week { H-Tab 'Workouts'; @{ Min = (Mins (After 'Minutes this week')); Count = [int](After 'Workouts this week') } }

Step 'open + water' {
    Open-Module health
    Check 'health: module opens on Today' { (Ui-Has -Text 'Health & Fitness') -and (Ui-Has -Tag 'water_250') }
    $script:w0 = Water
    Check 'water: reading visible' { $null -ne $w0 }
    Ui-Tap -Tag 'water_250'; Ui-Tap -Tag 'water_500'; Start-Sleep -Milliseconds 500
    Check 'water: +250 +500 adds 750 ml' { (Water)[0] -eq ($w0[0] + 750) }
}

Step 'goals' {
    Ui-Tap -Text 'Edit goals'
    $script:gSteps = Field-Text 'field_steps_goal'; $script:gSleep = Field-Text 'field_sleep_goal_hours'
    Ui-Fill 'field_water_goal_ml' '0'; Ui-Fill 'field_steps_goal' ''; Ui-Fill 'field_sleep_goal_hours' '99'; Save-Form
    Check 'goals: zero water goal rejected' { (Form-Open) -and (Ui-Has -Text 'Water goal must be between 250 and 10000') }
    Check 'goals: empty steps goal rejected' { Ui-Has -Text 'Steps goal is required' }
    Check 'goals: sleep goal 99 rejected' { Ui-Has -Text 'Sleep goal must be between 3 and 14' }
    $goal = $w0[0] + 1000
    Ui-Fill 'field_water_goal_ml' "$goal"; Ui-Fill 'field_steps_goal' '8000'; Ui-Fill 'field_sleep_goal_hours' '7'; Save-Form
    Check 'goals: saved; water goal shown on Today' { (Form-Closed) -and (Water)[1] -eq $goal }
    Check 'goals: not reached yet at 750 of 1000' { -not (Ui-Has -Text 'Goal reached' -Contains -TimeoutSec 1) }
    Ui-Tap -Tag 'water_250'; Start-Sleep -Milliseconds 500
    Check 'goals: water goal reached exactly at goal' { ((Water)[0] -eq $goal) -and (Ui-Has -Text "$goal / $goal ml*Goal reached" -Contains) }
    Ui-Shot 'health-today'
}

Step 'weight' {
    H-Tab 'Metrics'; Chip 'Weight'; Ui-Tap -Tag 'fab_add'; Save-Form
    Check 'weight: empty value rejected' { (Form-Open) -and (Ui-Has -Text 'Weight is required') }
    Ui-Fill 'field_weight_kg' '0'; Save-Form
    Check 'weight: zero rejected' { (Form-Open) -and (Ui-Has -Text 'Weight must be between 1 and 500') }
    Ui-Fill 'field_weight_kg' '9999'; Save-Form
    Check 'weight: 9999 rejected' { (Form-Open) -and (Ui-Has -Text 'Weight must be between 1 and 500') }
    Ui-Fill 'field_weight_kg' 'abc'
    Check 'weight: letters cannot be typed' { -not ((Field-Text 'field_weight_kg') -like '*abc*') }
    Ui-Fill 'field_weight_kg' '80.5'; Pick-Day 'field_date' $today.AddDays(1); Save-Form
    Check 'weight: future date rejected' { (Form-Open) -and (Ui-Has -Text 'Date cannot be in the future') }
    Pick-Day 'field_date' $today.AddDays(-1); Ui-Fill 'field_note' "QA1w$R"; Save-Form
    Check 'weight: 80.5 kg logged for yesterday' { (Form-Closed) -and (Ui-Has -Text '80.5 kg') }
    Ui-Tap -Tag 'fab_add'; Ui-Fill 'field_weight_kg' '79.8'; Save-Form
    Check 'weight: 79.8 kg logged for today' { (Form-Closed) -and (Ui-Has -Text '79.8 kg') }
    H-Tab 'Today'; Ui-ScrollDown
    Check 'calc: Today shows latest 79.8 kg and -0.7 kg since previous' { (Ui-Has -Text '79.8 kg') -and (Ui-Has -Text '-0.7 kg since the previous entry' -Contains) }
    Ui-ScrollUp
}

Step 'blood pressure + steps' {
    H-Tab 'Metrics'; Chip 'Blood pressure'; Ui-Tap -Tag 'fab_add'
    Ui-Fill 'field_systolic_mmhg' '120'; Ui-Fill 'field_diastolic_mmhg' '130'; Save-Form
    Check 'bp: diastolic above systolic rejected' { (Form-Open) -and (Ui-Has -Text 'Diastolic must be lower than systolic') }
    Ui-Fill 'field_systolic_mmhg' '20'; Ui-Fill 'field_diastolic_mmhg' ''; Save-Form
    Check 'bp: out-of-range systolic and empty diastolic rejected' { (Form-Open) -and (Ui-Has -Text 'Systolic must be between 50 and 300') -and (Ui-Has -Text 'Diastolic is required') }
    Ui-Fill 'field_systolic_mmhg' '120'; Ui-Fill 'field_diastolic_mmhg' '80'; Save-Form
    Check 'bp: 120/80 mmHg logged' { (Form-Closed) -and (Ui-Has -Text '120/80 mmHg') }
    Ui-Shot 'health-bp'
    H-Tab 'Today'; Ui-Tap -Text 'Log steps'
    Check 'steps: form opens preset to Steps' { Ui-Has -Text 'Log steps' }
    Ui-Fill 'field_steps_steps' '4000'; Save-Form
    Check 'steps: Today shows 4000 / 8000' { (Form-Closed) -and (Ui-Has -Text '4000 / 8000' -Contains) }
    Ui-Tap -Text 'Log steps'; Ui-Fill 'field_steps_steps' '4500'; Save-Form
    Check 'calc: steps sum 8500 / 8000, goal reached' { Ui-Has -Text '8500 / 8000*Goal reached' -Contains }
}

Step 'workouts' {
    $script:wk0 = Week
    Ui-Tap -Tag 'fab_add'; Save-Form
    Check 'workout: empty form rejected' { (Form-Open) -and (Ui-Has -Text 'Workout name is required') -and (Ui-Has -Text 'Duration is required') }
    Ui-Fill 'field_workout_name' $run; Ui-Fill 'field_duration_minutes' '0'; Save-Form
    Check 'workout: zero duration rejected' { (Form-Open) -and (Ui-Has -Text 'Duration must be greater than zero') }
    Ui-Fill 'field_duration_minutes' '2000'; Ui-Fill 'field_calories_optional' '99999'; Save-Form
    Check 'workout: 2000 minutes and 99999 kcal rejected' { (Form-Open) -and (Ui-Has -Text 'Duration must be at most 1440 minutes') -and (Ui-Has -Text 'Calories must be between 0 and 20000') }
    Ui-Fill 'field_duration_minutes' '45'; Ui-Fill 'field_calories_optional' '300'; Save-Form
    Check 'workout: run created' { (Form-Closed) -and (((Row-Texts $run) -join ' ') -like 'Cardio*45m*300 kcal*') }
    Ui-Tap -Tag 'fab_add'; Ui-Fill 'field_workout_name' $yoga; Pick 'field_kind' 'Yoga'; Ui-Fill 'field_duration_minutes' '30'; Save-Form
    Check 'workout: yoga created' { (Form-Closed) -and (((Row-Texts $yoga) -join ' ') -like 'Yoga*30m*') }
    $w = Week
    Check 'calc: minutes this week +75, workouts +2' { $w.Min -eq ($wk0.Min + 75) -and $w.Count -eq ($wk0.Count + 2) }
    Ui-Shot 'health-workouts'
}

Step 'edit' {
    H-Tab 'Workouts'; Row-Menu $yoga 'Edit'
    Check 'edit workout: form prefilled' { (Field-Text 'field_duration_minutes') -eq '30' }
    Ui-Fill 'field_duration_minutes' '60'; Save-Form
    Check 'edit workout: minutes this week +105' { (Week).Min -eq ($wk0.Min + 105) }
    H-Tab 'Metrics'; Chip 'Weight'; Row-Menu '79.8 kg' 'Edit'
    Ui-Fill 'field_weight_kg' '81'; Save-Form
    H-Tab 'Today'; Ui-ScrollDown
    Check 'edit weight: Today shows 81 kg and +0.5 kg since previous' { (Ui-Has -Text '81 kg') -and (Ui-Has -Text '+0.5 kg since the previous entry' -Contains) }
    Ui-ScrollUp
}

Step 'rotation' {
    H-Tab 'Workouts'; Ui-Tap -Tag 'fab_add'; Ui-Fill 'field_workout_name' 'QA1rotate'; Ui-HideKeyboard
    Check 'rotate: typed workout name survives rotation' { Rotate-InForm 'field_workout_name' 'QA1rotate' }
    Cancel-Form
}

Step 'persistence + dashboard' {
    Open-Module health
    $w = Water
    Check 'persist: water total and custom goal' { $w[0] -eq ($w0[0] + 1000) -and $w[1] -eq ($w0[0] + 1000) }
    Check 'persist: steps 8500 / 8000' { Ui-Has -Text '8500 / 8000' -Contains }
    H-Tab 'Workouts'
    Check 'persist: workouts' { (Ui-Has -Text $run) -and (Ui-Has -Text $yoga) }
    H-Tab 'Metrics'; Chip 'Blood pressure'
    Check 'persist: blood pressure entry' { Ui-Has -Text '120/80 mmHg' }
    Open-Tab 'Dashboard'
    Check 'dashboard: water card matches Health' { Ui-Has -Text "$($w[0]) / $($w[1]) ml" }
    Ui-Shot 'health-dashboard'
    Ui-Tap -Tag 'tab_Search'
        Check 'search: finds the workout' { Search-Hit $run 'Health' }
}

Step 'offline' {
    Airplane $true
    Open-Module health
    $b = (Water)[0]
    Ui-Tap -Tag 'water_250'; Start-Sleep -Milliseconds 500
    Check 'offline: water +250 in airplane mode' { (Water)[0] -eq ($b + 250) }
    Airplane $false
}
Airplane $false

Step 'delete' {
    Open-Module health; H-Tab 'Workouts'
    Row-Menu $run 'Delete'
    Check 'delete workout: confirm dialog' { Ui-Has -Text 'Delete workout?' }
    Check 'delete workout: gone; week minutes +60, count +1' { (Confirm-Delete) -and (Ui-Gone -Text $run) -and (Week).Min -eq ($wk0.Min + 60) }
    Row-Menu $yoga 'Delete'; [void](Confirm-Delete)
    H-Tab 'Metrics'; Chip 'Weight'; Row-Menu '81 kg' 'Delete'
    Check 'delete weight: confirm dialog names the entry' { (Ui-Has -Text 'Delete entry?') -and (Ui-Has -Text 'Weight 81 kg' -Contains) }
    Check 'delete weight: gone' { (Confirm-Delete) -and (Ui-Gone -Text '81 kg') }
    H-Tab 'Today'; Ui-ScrollDown
    Check 'delete weight: Today falls back to 80.5 kg' { Ui-Has -Text '80.5 kg' }
    Ui-ScrollUp
    H-Tab 'Metrics'; Row-Menu '80.5 kg' 'Delete'; [void](Confirm-Delete)
    Chip 'Blood pressure'; Row-Menu '120/80 mmHg' 'Delete'
    Check 'delete bp: gone' { (Confirm-Delete) -and (Ui-Gone -Text '120/80 mmHg') }
    Chip 'Water'
    Row-Menu '500 ml' 'Delete'
    Check 'delete water entry: confirmed' { Confirm-Delete }
    foreach ($i in 1..3) { if (Ui-FindNode -Desc 'More options for 250 ml') { Row-Menu '250 ml' 'Delete'; [void](Confirm-Delete) } }
    Chip 'Steps'
    foreach ($t in '4000 steps', '4500 steps') { if (Ui-FindNode -Desc "More options for $t") { Row-Menu $t 'Delete'; [void](Confirm-Delete) } }
    H-Tab 'Today'
    Check 'delete water: Today total back to baseline' { (Water)[0] -eq $w0[0] }
    Ui-Tap -Text 'Edit goals'; Ui-Fill 'field_water_goal_ml' "$($w0[1])"; Ui-Fill 'field_steps_goal' $gSteps; Ui-Fill 'field_sleep_goal_hours' $gSleep; Save-Form
}

Check 'health: no crash recorded' { No-Crash }
Results-Save 'journey-health'




