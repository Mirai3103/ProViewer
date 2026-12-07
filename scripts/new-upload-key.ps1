# Creates the Play upload key ONCE and stores it in Bitwarden Secrets Manager (project ProViewer).
# Usage: powershell -NoProfile -ExecutionPolicy Bypass -File scripts/new-upload-key.ps1
# Secrets created: PROVIEWER_UPLOAD_KEYSTORE_B64, PROVIEWER_UPLOAD_STORE_PASSWORD,
#                  PROVIEWER_UPLOAD_KEY_ALIAS, PROVIEWER_UPLOAD_KEY_PASSWORD.
# Refuses (exit 1, changes nothing) if any PROVIEWER_UPLOAD_* secret already exists.
# Prints only secret names and the certificate SHA-256 fingerprint, never a value
# (`bws secret create` echoes the value as JSON, so its output is discarded).
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'bws-secret.ps1')

$alias = 'proviewer-upload'
$keyNames = 'PROVIEWER_UPLOAD_KEYSTORE_B64', 'PROVIEWER_UPLOAD_STORE_PASSWORD',
            'PROVIEWER_UPLOAD_KEY_ALIAS', 'PROVIEWER_UPLOAD_KEY_PASSWORD'

$existing = @(Get-BwsSecretKeys | Where-Object { $_ -like 'PROVIEWER_UPLOAD_*' })
if ($existing.Count -gt 0) {
    Write-Host 'FAIL upload key secrets already exist; nothing changed:'
    $existing | ForEach-Object { Write-Host "  $_" }
    exit 1
}

# 32 URL-safe random characters (base64url of 24 random bytes); never starts with '-' so it is
# safe as a command-line argument.
function New-UrlSafePassword {
    $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
    try {
        do {
            $bytes = New-Object byte[] 24
            $rng.GetBytes($bytes)
            $pw = [Convert]::ToBase64String($bytes).Replace('+', '-').Replace('/', '_')
        } while ($pw.StartsWith('-'))
    } finally { $rng.Dispose() }
    return $pw
}

$tmpJks = Join-Path $env:TEMP ("pv-upload-new-" + [guid]::NewGuid().ToString('N') + '.jks')
$created = New-Object System.Collections.Generic.List[string]
try {
    # PKCS12 keystores ignore a separate key password (keytool warns and uses the store password),
    # so a single password is generated and stored under both secret names.
    $password = New-UrlSafePassword
    $env:PV_KEYTOOL_PASS = $password

    # keytool may write warnings to stderr; do not let that abort under 'Stop'.
    $ErrorActionPreference = 'Continue'
    $out = & keytool -genkeypair -v -keystore $tmpJks -storetype PKCS12 -keyalg RSA -keysize 4096 `
        -validity 10000 -alias $alias -dname 'CN=ProViewer Upload' -storepass:env PV_KEYTOOL_PASS 2>&1
    if ($LASTEXITCODE -ne 0) { throw "keytool -genkeypair failed (exit $LASTEXITCODE): $($out -join ' | ')" }

    $listing = & keytool -list -v -keystore $tmpJks -alias $alias -storepass:env PV_KEYTOOL_PASS 2>&1
    if ($LASTEXITCODE -ne 0) { throw "keytool -list failed (exit $LASTEXITCODE)" }
    $fp = @($listing | ForEach-Object { "$_" } | Where-Object { $_ -match '^\s*SHA256:\s*(\S+)' } |
        ForEach-Object { $Matches[1] }) | Select-Object -First 1
    $ErrorActionPreference = 'Stop'
    if (-not $fp) { throw 'could not read the SHA-256 fingerprint from keytool' }

    $values = [ordered]@{
        PROVIEWER_UPLOAD_KEYSTORE_B64   = [Convert]::ToBase64String([IO.File]::ReadAllBytes($tmpJks))
        PROVIEWER_UPLOAD_STORE_PASSWORD = $password
        PROVIEWER_UPLOAD_KEY_ALIAS      = $alias
        PROVIEWER_UPLOAD_KEY_PASSWORD   = $password
    }
    foreach ($name in $keyNames) {
        # Output holds the secret value as JSON: discard it, keep only the exit code.
        # Run under 'Continue' (Windows PowerShell 5.1 throws on native stderr under 'Stop') so the
        # failure path below stays reachable; the exit code alone decides.
        $ErrorActionPreference = 'Continue'
        $null = & bws secret create $name $values[$name] $script:BwsProjectId 2>$null
        $code = $LASTEXITCODE
        $ErrorActionPreference = 'Stop'
        if ($code -ne 0) {
            Write-Host "FAIL bws secret create $name (exit $code)"
            Write-Host ('Created before the failure: ' + $(if ($created.Count) { $created -join ', ' } else { '(none)' }))
            Write-Host 'Do NOT re-run this script; inspect the bws project by hand.'
            exit 1
        }
        $created.Add($name)
        Write-Host "created $name"
    }
    Write-Host "Alias: $alias"
    Write-Host "SHA-256 fingerprint: $fp"
} finally {
    Remove-Item Env:\PV_KEYTOOL_PASS -ErrorAction SilentlyContinue
    Remove-Item -Force $tmpJks -ErrorAction SilentlyContinue
}
exit 0
