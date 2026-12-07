# Bitwarden Secrets Manager helpers. Dot-source:  . scripts/bws-secret.ps1
# Requires `bws` on PATH and BWS_ACCESS_TOKEN set. Secret values are never written to the host:
# `bws secret list -o json` prints values, so its output is only ever captured into a variable.
$script:BwsProjectId = '876ff2b2-dfa0-4330-a0c4-b4fd00949b01'

function Get-BwsProjectSecrets {
    # Windows PowerShell 5.1 turns any native stderr line into a terminating error under 'Stop',
    # even on exit 0; run the call under 'Continue' and decide on the exit code alone.
    $prevEap = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        $raw = & bws secret list $script:BwsProjectId -o json 2>$null
        $code = $LASTEXITCODE
    } finally { $ErrorActionPreference = $prevEap }
    if ($code -ne 0) { throw "bws secret list failed (exit $code)" }
    $text = (@($raw) -join "`n")
    if ([string]::IsNullOrWhiteSpace($text)) { return @() }
    # Windows PowerShell 5.1 hands back the parsed array as ONE pipeline object; piping it
    # through ForEach-Object forces one object per secret on both 5.1 and 7.
    $parsed = $text | ConvertFrom-Json
    return @($parsed | ForEach-Object { $_ })
}

# Names of all secrets in the project (no values).
function Get-BwsSecretKeys {
    return @(Get-BwsProjectSecrets | ForEach-Object { $_.key })
}

function Test-BwsSecret {
    param([Parameter(Mandatory)][string]$Key)
    return [bool](@(Get-BwsProjectSecrets | Where-Object { $_.key -eq $Key }).Count -gt 0)
}

# Returns the secret value; the caller must keep it in a variable, never print it.
function Get-BwsSecret {
    param([Parameter(Mandatory)][string]$Key)
    $hit = @(Get-BwsProjectSecrets | Where-Object { $_.key -eq $Key }) | Select-Object -First 1
    if (-not $hit) { throw "bws secret $Key not found" }
    return [string]$hit.value
}
