# Builds the signed release AAB + APK with the upload key from Bitwarden Secrets Manager, then
# runs the release checks.
# Usage: powershell -NoProfile -ExecutionPolicy Bypass -File scripts/build-release.ps1
#        [-CheckVersionOnly] [-GradleTasks <task>]
# (-GradleTasks takes a single Gradle task: a comma or space list does not survive
#  `powershell -File`. Default: bundleRelease and assembleRelease.)
# Needs: bws on PATH + BWS_ACCESS_TOKEN, ANDROID_HOME (or ANDROID_SDK_ROOT), keytool (JAVA_HOME or
# PATH), the usual build toolchain (see scripts/check-env.ps1). Exit 0 and prints the AAB path
# only if everything passes.
param(
    [switch]$CheckVersionOnly,
    # Overridable so the cleanup path can be tested with a failing task (pass ONE task name).
    [string[]]$GradleTasks = @(':app:bundleRelease', ':app:assembleRelease')
)
$ErrorActionPreference = 'Stop'

$repoRoot = Split-Path -Parent $PSScriptRoot
$gradleFile = Join-Path $repoRoot 'app\build.gradle.kts'
$versionsFile = Join-Path $repoRoot 'docs\release\versions.md'
$aabRel = 'app\build\outputs\bundle\release\app-release.aab'
$apkRel = 'app\build\outputs\apk\release\app-release.apk'

# --- (1) version guard ---------------------------------------------------------------------
$m = [regex]::Match((Get-Content -Raw $gradleFile), '(?m)^\s*versionCode\s*=\s*(\d+)\s*$')
if (-not $m.Success) { Write-Host 'FAIL cannot find "versionCode = <n>" in app/build.gradle.kts'; exit 1 }
$versionCode = [int]$m.Groups[1].Value
$last = 0
foreach ($line in (Get-Content $versionsFile)) {
    $row = [regex]::Match($line, '^\|\s*(\d+)\s*\|')
    if ($row.Success -and [int]$row.Groups[1].Value -gt $last) { $last = [int]$row.Groups[1].Value }
}
if ($versionCode -le $last) {
    Write-Host "FAIL versionCode $versionCode already uploaded (last $last); bump it in app/build.gradle.kts"
    exit 1
}
Write-Host "OK versionCode $versionCode is new (last uploaded $last)"
if ($CheckVersionOnly) { exit 0 }

# --- toolchain location: plain-shell friendly -----------------------------------------------
$sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } elseif ($env:ANDROID_SDK_ROOT) { $env:ANDROID_SDK_ROOT } else { $null }
if (-not $sdk -or -not (Test-Path $sdk)) {
    Write-Host 'FAIL Android SDK not found: set ANDROID_HOME (or ANDROID_SDK_ROOT)'
    exit 1
}
$apksigner = Get-ChildItem (Join-Path $sdk 'build-tools') -Directory -ErrorAction SilentlyContinue |
    Sort-Object { try { [version]$_.Name } catch { [version]'0.0' } } -Descending |
    ForEach-Object { Join-Path $_.FullName 'apksigner.bat' } |
    Where-Object { Test-Path $_ } | Select-Object -First 1
if (-not $apksigner) { Write-Host "FAIL apksigner.bat not found under $sdk\build-tools"; exit 1 }
$keytool = $null
if ($env:JAVA_HOME -and (Test-Path (Join-Path $env:JAVA_HOME 'bin\keytool.exe'))) {
    $keytool = Join-Path $env:JAVA_HOME 'bin\keytool.exe'
} else {
    $kt = Get-Command keytool -ErrorAction SilentlyContinue
    if ($kt) { $keytool = $kt.Source }
}
if (-not $keytool) { Write-Host 'FAIL keytool not found: set JAVA_HOME or put keytool on PATH'; exit 1 }

. (Join-Path $PSScriptRoot 'bws-secret.ps1')

$uploadEnv = 'PV_UPLOAD_STORE_FILE', 'PV_UPLOAD_STORE_PASSWORD', 'PV_UPLOAD_KEY_ALIAS', 'PV_UPLOAD_KEY_PASSWORD'
$savedPath = $env:PATH
$savedHome = $env:ANDROID_HOME
$tmpJks = Join-Path $env:TEMP ("pv-upload-" + [guid]::NewGuid().ToString('N') + '.jks')
# Gradle's buildCore preflight and the check scripts need adb on PATH and ANDROID_HOME.
$env:ANDROID_HOME = $sdk
$env:PATH = (Join-Path $sdk 'platform-tools') + ';' + $env:PATH
try {
    Push-Location $repoRoot
    try {
        # --- (2) fetch the upload key and build with it --------------------------------------------
        [IO.File]::WriteAllBytes($tmpJks, [Convert]::FromBase64String((Get-BwsSecret -Key 'PROVIEWER_UPLOAD_KEYSTORE_B64')))
        $env:PV_UPLOAD_STORE_FILE = $tmpJks
        $env:PV_UPLOAD_STORE_PASSWORD = Get-BwsSecret -Key 'PROVIEWER_UPLOAD_STORE_PASSWORD'
        $env:PV_UPLOAD_KEY_ALIAS = Get-BwsSecret -Key 'PROVIEWER_UPLOAD_KEY_ALIAS'
        $env:PV_UPLOAD_KEY_PASSWORD = Get-BwsSecret -Key 'PROVIEWER_UPLOAD_KEY_PASSWORD'

        & (Join-Path $repoRoot 'gradlew.bat') @GradleTasks
        if ($LASTEXITCODE -ne 0) { Write-Host "FAIL gradlew $($GradleTasks -join ' ') (exit $LASTEXITCODE)"; exit 1 }
    } catch {
        Write-Host "FAIL $($_.Exception.Message)"
        exit 1
    } finally {
        # --- (3) the key never outlives the Gradle call ------------------------------------------
        $uploadEnv | ForEach-Object { Remove-Item "Env:\$_" -ErrorAction SilentlyContinue }
        Remove-Item -Force $tmpJks -ErrorAction SilentlyContinue
        Pop-Location
    }

    # --- (4) checks on the build outputs ------------------------------------------------------
    $aab = Join-Path $repoRoot $aabRel
    $apk = Join-Path $repoRoot $apkRel
    $failed = $false
    foreach ($f in $aab, $apk) {
        if (-not (Test-Path $f)) { Write-Host "FAIL missing build output $f"; $failed = $true }
    }
    if ($failed) { exit 1 }

    function Invoke-Check([string]$Script, [string]$Flag, [string]$Path) {
        & powershell -NoProfile -ExecutionPolicy Bypass -File (Join-Path $PSScriptRoot $Script) $Flag $Path
        if ($LASTEXITCODE -ne 0) { Write-Host "FAIL $Script $Flag"; $script:failed = $true }
    }
    Invoke-Check 'check-16kb.ps1' '-Apk' $apk
    Invoke-Check 'check-release-clean.ps1' '-Apk' $apk
    Invoke-Check 'check-16kb.ps1' '-Aab' $aab
    Invoke-Check 'check-release-clean.ps1' '-Aab' $aab

    # Windows PowerShell 5.1 throws on any native stderr line under 'Stop' (even on exit 0) once
    # stderr is redirected: run the native calls under 'Continue' and decide on the exit code.
    $ErrorActionPreference = 'Continue'
    $certs = & $apksigner verify --print-certs $apk 2>&1
    $signerCode = $LASTEXITCODE
    $aabCerts = & $keytool -printcert -jarfile $aab 2>&1
    $aabCode = $LASTEXITCODE
    $ErrorActionPreference = 'Stop'
    if ($signerCode -ne 0) {
        Write-Host "FAIL apksigner verify: $(($certs | ForEach-Object { "$_" }) -join ' | ')"; $failed = $true
    } else {
        $certs | ForEach-Object { Write-Host "$_" }
        if (-not (($certs | Out-String) -match 'CN=ProViewer Upload')) {
            Write-Host 'FAIL APK is not signed with the ProViewer upload key'; $failed = $true
        }
    }
    # The AAB is what gets uploaded: check its signer too.
    if ($aabCode -ne 0) {
        Write-Host "FAIL keytool -printcert on the AAB: $(($aabCerts | ForEach-Object { "$_" }) -join ' | ')"; $failed = $true
    } else {
        $aabCerts | ForEach-Object { "$_" } | Where-Object { $_ -match 'Owner:|SHA256:' } | ForEach-Object { Write-Host "AAB $($_.Trim())" }
        if (-not (($aabCerts | Out-String) -match 'CN=ProViewer Upload')) {
            Write-Host 'FAIL AAB is not signed with the ProViewer upload key'; $failed = $true
        }
    }

    if ($failed) { exit 1 }
    Write-Host "OK release build passed all checks (versionCode $versionCode)"
    Write-Host $aab
    exit 0
} finally {
    $env:PATH = $savedPath
    $env:ANDROID_HOME = $savedHome
}
