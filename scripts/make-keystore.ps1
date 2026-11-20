# Creates the AD ONE release signing key OUTSIDE the repository, once.
# Location: %USERPROFILE%\.adone-signing\  (keystore + keystore.properties, readable by the current user only)
# The password is random and is never printed. Back this folder up: losing it means you can no longer
# ship updates that install over an existing AD ONE.
$ErrorActionPreference = 'Stop'
. "$PSScriptRoot\env.ps1"

$dir = Join-Path $env:USERPROFILE '.adone-signing'
$store = Join-Path $dir 'adone-release.jks'
$props = Join-Path $dir 'keystore.properties'

if ((Test-Path $store) -and (Test-Path $props)) {
    Write-Output "Signing key already exists in $dir - nothing to do."
    return
}
if ((Test-Path $store) -or (Test-Path $props)) {
    throw "Found only part of the signing material in $dir. Refusing to overwrite; inspect it manually."
}

New-Item -ItemType Directory -Force $dir | Out-Null

# 32 random bytes -> URL-safe text password
$bytes = New-Object byte[] 32
[Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($bytes)
$password = [Convert]::ToBase64String($bytes).Replace('+', '-').Replace('/', '_').TrimEnd('=')

# Pass the password through environment variables so it never appears on a command line or in output.
$env:ADONE_KS_PASS = $password
try {
    # keytool reports progress on stderr; Windows PowerShell would treat that as a terminating error.
    $ErrorActionPreference = 'Continue'
    & keytool -genkeypair `
        -keystore $store -storetype PKCS12 `
        -alias adone -keyalg RSA -keysize 4096 -validity 10000 `
        -storepass:env ADONE_KS_PASS -keypass:env ADONE_KS_PASS `
        -dname 'CN=AD ONE, O=AD ONE, C=IN' 2>$null | Out-Null
    $code = $LASTEXITCODE
    $ErrorActionPreference = 'Stop'
    if ($code -ne 0 -or -not (Test-Path $store)) { throw "keytool failed with exit code $code" }
} finally {
    Remove-Item Env:\ADONE_KS_PASS -ErrorAction SilentlyContinue
}

$storeForGradle = $store -replace '\\', '/'
$content = "storeFile=$storeForGradle`nstorePassword=$password`nkeyAlias=adone`nkeyPassword=$password`n"
[IO.File]::WriteAllText($props, $content, (New-Object Text.UTF8Encoding $false))
$password = $null

# Restrict the folder to the current user.
& icacls $dir /inheritance:r /grant:r "$($env:USERNAME):(OI)(CI)F" | Out-Null

Write-Output "Created release signing key in $dir (password stored in keystore.properties, not shown)."
