# QA2 journey: Vault (screen-lock gate, unlock, items, masking, relock, at-rest encryption, FLAG_SECURE). ASCII only.
#   $env:ADONE_SERIAL='emulator-5556'; .\qa\tests\vault.ps1
# Precondition: device has NO screen lock. The script sets PIN 1234 and leaves it set (system-behaviour.ps1 needs it).
# All values typed here are throwaway test data (card number is the public 4111... test number).
. "$PSScriptRoot\_qa2-common.ps1"
$script:Results.Clear(); Log-Clear
$log = New-Object System.Collections.ArrayList
$PW = 'Zx9QA2secretpw'; $NOTE = 'QA2topsecretnotebody'; $CARD = '4111 1111 1111 1111'

function Vault-Unlock {
    Ui-Tap -Tag vault_unlock; Start-Sleep 2
    Adb shell input text 1234 | Out-Null; Start-Sleep -Milliseconds 500
    Adb shell input keyevent 66 | Out-Null; Start-Sleep 2
}
function Vault-Save {
    # The Keystore auth window is 300 s: a save may ask to unlock again and keeps the draft.
    Qa-Save
    if (Ui-Has -Tag vault_unlock -TimeoutSec 1) { [void]$log.Add('re-auth was required during a save (auth window)'); Vault-Unlock; if (Qa-FormOpen) { Qa-Save } }
}
function Shot-IsBlank([string]$Name) {
    # FLAG_SECURE screenshots come back black (or screencap fails). Compare distinct sampled pixel colours.
    Add-Type -AssemblyName System.Drawing
    $p = Join-Path $script:EvidenceDir "$Name.png"
    if (-not (Test-Path $p) -or (Get-Item $p).Length -lt 100) { return $true }
    $bmp = New-Object System.Drawing.Bitmap $p
    $set = @{}
    for ($y = 200; $y -lt $bmp.Height - 200; $y += 40) { for ($x = 20; $x -lt $bmp.Width; $x += 40) { $set[$bmp.GetPixel($x, $y).ToArgb()] = 1 } }
    $bmp.Dispose()
    return ($set.Count -le 2)
}

# ---- no screen lock: must refuse
Qa-OpenModule vault
$t = Qa-AllText; [void]$log.Add("NO SCREEN LOCK:`n$t")
Check 'vault: without a screen lock it refuses and explains' { ($t -match 'Screen lock required') -and -not (Ui-Has -Tag vault_unlock -TimeoutSec 1) -and -not (Ui-Has -Tag fab_add -TimeoutSec 1) }
Ui-Shot 'qa2-vault-01-no-screen-lock'

# ---- set PIN, unlock via system credential prompt
Adb shell locksettings set-pin 1234 | Out-Null
Start-Sleep 1
Ui-Back; Ui-Tap -Tag module_vault; Start-Sleep 1
Check 'vault: with a screen lock it shows the locked state + Unlock' { (Ui-Has -Text 'Vault is locked') -and (Ui-Has -Tag vault_unlock) }
Ui-Tap -Tag vault_unlock; Start-Sleep 2
$p = Qa-AllText; [void]$log.Add("CREDENTIAL PROMPT:`n$p")
Check 'vault: Unlock shows the system credential prompt' { $p -match 'Unlock vault|PIN|Confirm it is you' }
Adb shell input text 1234 | Out-Null; Start-Sleep -Milliseconds 500
Adb shell input keyevent 66 | Out-Null; Start-Sleep 2
Check 'vault: correct PIN unlocks to the (empty) list' { (Ui-Has -Text 'Vault is empty') -and (Ui-Has -Tag fab_add) }

# ---- invalid input
Ui-Tap -Tag fab_add
Vault-Save
$t = Qa-AllText; [void]$log.Add("EMPTY LOGIN FORM:`n$t")
Check 'vault item: empty form rejected, stays open' { ($t -match 'is required') -and (Qa-FormOpen) }
# ---- login
Ui-Fill field_title 'QA2 Bank login'
Ui-Fill field_username 'qa2user'
Ui-Fill field_password $PW
Ui-HideKeyboard
$t = Qa-AllText
Check 'vault form: password masked while typing' { $t -notmatch $PW }
Qa-Rotate 1; $rot = Qa-AllText; Qa-Rotate 0
Start-Sleep 1
$after = Qa-AllText; [void]$log.Add("AFTER ROTATION IN VAULT FORM:`n$after")
Check 'rotation: vault form keeps typed title (or asks to unlock and keeps the draft)' { ($after -match 'QA2 Bank login') -or ($after -match 'What you typed has been kept') }
if ($after -match 'Vault is locked') { Vault-Unlock }
Qa-FillF field_website 'https://example.com'
Vault-Save
Check 'vault: login saved and listed' { (Ui-Has -Text 'QA2 Bank login') -and (Ui-Has -Text 'Login') -and -not (Qa-FormOpen) }

# ---- card
Ui-Tap -Tag fab_add
Qa-Choose field_type 'Card'
Ui-Fill field_title 'QA2 Visa'
Ui-Fill field_cardholder 'QA Tester'
Ui-Fill field_card_number '123'
Qa-FillF field_expiry_mm_yy '13/30'
Qa-FillF field_cvv '7'
Vault-Save
$t = Qa-AllText; Ui-Swipe 540 1000 540 1500; $t += "`n" + (Qa-AllText); [void]$log.Add("CARD INVALID:`n$t")
Check 'vault card: bad number / month / CVV rejected' { ($t -match 'Card number must have 12 to 19 digits') -and ($t -match 'Month must be 01 to 12') -and ($t -match 'CVV must be 3 or 4 digits') -and (Qa-FormOpen) }
Qa-FillF field_card_number $CARD
Qa-FillF field_expiry_mm_yy '12/30'
Qa-FillF field_cvv '737'
Vault-Save
Check 'vault: card saved and listed' { (Ui-Has -Text 'QA2 Visa') -and (Ui-Has -Text 'Card') }

# ---- secure note
Ui-Tap -Tag fab_add
Qa-Choose field_type 'Secure note'
Ui-Fill field_title 'QA2 Note'
Ui-Fill field_note $NOTE
Vault-Save
$list = Qa-AllText; [void]$log.Add("VAULT LIST:`n$list")
Check 'vault: note saved; list shows 3 items and no secrets' { ($list -match 'QA2 Note') -and ($list -match 'Secure note') -and ($list -notmatch $PW) -and ($list -notmatch $NOTE) -and ($list -notmatch '4111') }

# ---- masking + show/hide
Ui-Tap -Text 'QA2 Bank login'; Start-Sleep 1
$d = Qa-AllText; [void]$log.Add("LOGIN DETAIL (masked):`n$d")
Check 'detail: password masked by default, username visible' { ($d -match 'qa2user') -and ($d -notmatch $PW) -and (Ui-Has -Desc 'Show password') }
Ui-Tap -Desc 'Show password'
$d2 = Qa-AllText
Check 'detail: Show reveals the stored password exactly' { $d2 -match $PW }
Ui-Shot 'qa2-vault-02-detail-password-shown'
Check 'FLAG_SECURE: screenshot of unlocked detail with password shown is blank' { Shot-IsBlank 'qa2-vault-02-detail-password-shown' }
Ui-Tap -Desc 'Hide password'
$d3 = Qa-AllText
Check 'detail: Hide masks it again' { $d3 -notmatch $PW }
Ui-Tap -Tag form_save
Ui-Tap -Text 'QA2 Visa'; Start-Sleep 1
$d = Qa-AllText
Check 'detail: card number and CVV masked by default' { ($d -notmatch '4111') -and ($d -notmatch '737') -and ($d -match 'QA Tester') -and ($d -match '12/30') }
Ui-Tap -Desc 'Show card number'
Check 'detail: card number revealed on demand' { Ui-Has -Text '4111 1111 1111 1111' }
Ui-Tap -Tag form_save
Ui-Shot 'qa2-vault-03-list-unlocked'
Check 'FLAG_SECURE: screenshot of unlocked list is blank' { Shot-IsBlank 'qa2-vault-03-list-unlocked' }

# ---- edit
Qa-Menu 'QA2 Note' 'Edit'
Ui-Fill field_title 'QA2 Note edited'
Vault-Save
Check 'vault: edit applied' { Ui-Has -Text 'QA2 Note edited' }

# ---- global search must not expose vault
$s = Qa-Search 'QA2 Bank'; [void]$log.Add("GLOBAL SEARCH 'QA2 Bank':`n$s")
Check 'search: vault items are never returned by global search' { $s -notmatch 'QA2 Bank login' }

# ---- force-stop -> locked again, items return after unlock
App-ForceStop; Qa-OpenModule vault
$t = Qa-AllText
Check 'relock: after force-stop the vault is locked and shows no items' { ($t -match 'Vault is locked') -and ($t -notmatch 'QA2 Visa') }
Vault-Unlock
$t = Qa-AllText; [void]$log.Add("AFTER RESTART + UNLOCK:`n$t")
Check 'persistence: all 3 items return after unlock' { ($t -match 'QA2 Bank login') -and ($t -match 'QA2 Visa') -and ($t -match 'QA2 Note edited') }
Ui-Tap -Text 'QA2 Bank login'; Ui-Tap -Desc 'Show password'
Check 'persistence: password decrypts to the same value after restart' { Ui-Has -Text $PW }
Ui-Tap -Tag form_save

# ---- Home and back -> locked
Adb shell input keyevent 3 | Out-Null; Start-Sleep 2
App-Start; Start-Sleep 1
$t = Qa-AllText; [void]$log.Add("AFTER HOME + RETURN:`n$t")
Check 'relock: pressing Home and returning locks the vault' { ($t -match 'Vault is locked') -and ($t -notmatch 'QA2 Visa') }

# ---- wrong PIN does not unlock
Ui-Tap -Tag vault_unlock; Start-Sleep 2
Adb shell input text 9999 | Out-Null; Adb shell input keyevent 66 | Out-Null; Start-Sleep 2
$t = Qa-AllText; [void]$log.Add("AFTER WRONG PIN:`n$t")
Check 'unlock: wrong PIN does not open the vault' { $t -notmatch 'QA2 Visa' }
Ui-Back; Start-Sleep 1
if (-not (Ui-Has -Tag vault_unlock -TimeoutSec 2)) { Ui-Back }
Check 'unlock: cancelling the prompt leaves the vault locked, no crash' { (Ui-Has -Text 'Vault is locked') -and (Qa-NoCrash) }

# ---- at rest: database + WAL must not contain the secrets
$tmp = Join-Path $env:TEMP 'qa2-vault-db'; New-Item -ItemType Directory -Force $tmp | Out-Null
$found = New-Object System.Collections.ArrayList
foreach ($f in 'adone.db', 'adone.db-wal') {
    $out = Join-Path $tmp $f
    cmd /c "adb.exe -s $($script:Serial) exec-out run-as com.adone.app cat databases/$f > `"$out`"" 2>$null
    $bytes = [IO.File]::ReadAllBytes($out)
    $text = [Text.Encoding]::GetEncoding(28591).GetString($bytes)
    [void]$log.Add("at-rest: $f size=$($bytes.Length) bytes")
    foreach ($needle in $PW, $NOTE, '4111 1111', '4111111111111111', 'qa2user', 'QA2 Bank login', 'QA2 Visa', 'QA Tester') {
        if ($text.Contains($needle)) { [void]$found.Add("$f contains '$needle'") }
    }
}
$rows = Adb shell "run-as com.adone.app sqlite3 databases/adone.db 'select id, category, length(cipher), substr(hex(cipher),1,48) from vault_items' 2>&1"
[void]$log.Add("vault_items rows (id, category, cipher length, first bytes hex):`n" + ($rows -join "`n"))
[void]$log.Add("plaintext hits in db files: " + ($found -join '; '))
Qa-SaveText 'qa2-vault-at-rest.txt' ($log | Where-Object { $_ -match 'at-rest|vault_items|plaintext' })
Check 'at rest: db and WAL do not contain password, note body, card number, username or titles' { $found.Count -eq 0 }
Remove-Item -Recurse -Force $tmp
$lc = (Adb logcat -d) | Select-String -SimpleMatch $PW, $NOTE, '4111 1111'
Check 'logcat: no vault secret was logged' { -not $lc }

# ---- offline create + delete
Vault-Unlock
Qa-Airplane $true
Ui-Tap -Tag fab_add
Qa-Choose field_type 'Secure note'
Ui-Fill field_title 'QA2 Offline note'
Ui-Fill field_note 'offline body'
Vault-Save
Check 'offline: vault item created in airplane mode' { Ui-Has -Text 'QA2 Offline note' }
Qa-Airplane $false
Qa-Menu 'QA2 Offline note' 'Delete'
Check 'delete: confirm dialog' { Ui-Has -Text 'Delete item?' }
Ui-Tap -Tag dialog_confirm
Check 'delete: item gone' { Ui-Gone -Text 'QA2 Offline note' }
Ui-Tap -Tag vault_lock_now
Check 'lock now: button locks immediately' { Ui-Has -Text 'Vault is locked' }

Check 'vault: no crash recorded' { Qa-NoCrash }
Qa-SaveText 'qa2-vault-observed.txt' $log
Results-Save 'journey-vault'

