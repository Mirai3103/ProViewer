<#
.SYNOPSIS
  Checks the Play Console listing text against Play's character limits.

.DESCRIPTION
  Reads docs/release/listing-en.md and listing-vi.md (UTF-8). Each file must hold exactly three
  fenced blocks, one under each of the headings "## Title", "## Short description" and
  "## Full description". Limits: title 30, short description 80, full description 4000.

  Counting rules (Play counts characters, not bytes):
    - the block content between the fences is taken with CRLF turned into LF and leading and
      trailing whitespace trimmed, so the blank lines around the text do not count;
    - the text is normalised to Unicode form C, so a Vietnamese letter with diacritics counts as
      one character whichever way it was typed;
    - the count is in Unicode code points (a character outside the BMP counts once).

  Exit 0 when every field fits, 1 otherwise (each problem names the file and the field).
  Works in Windows PowerShell 5.1 and pwsh 7.

.PARAMETER Dir
  Folder holding the listing-*.md files. Defaults to docs/release; used by tests only.
#>
param(
    [string]$Dir = (Join-Path $PSScriptRoot '..\docs\release')
)

$ErrorActionPreference = 'Stop'

$fields = @(
    @{ Heading = 'Title';             Limit = 30 },
    @{ Heading = 'Short description'; Limit = 80 },
    @{ Heading = 'Full description';  Limit = 4000 }
)
$files = @('listing-en.md', 'listing-vi.md')

function Get-CharCount([string]$text) {
    $n = 0
    # Code points, not UTF-16 units: surrogate pairs count once.
    $i = 0
    while ($i -lt $text.Length) {
        if ([char]::IsHighSurrogate($text[$i]) -and ($i + 1) -lt $text.Length -and [char]::IsLowSurrogate($text[$i + 1])) { $i += 2 } else { $i += 1 }
        $n++
    }
    return $n
}

$failed = $false

foreach ($name in $files) {
    $path = Join-Path $Dir $name
    if (-not (Test-Path -LiteralPath $path)) {
        Write-Host "FAIL $name : file not found ($path)"
        $failed = $true
        continue
    }
    $raw = [IO.File]::ReadAllText((Resolve-Path -LiteralPath $path).Path, [Text.Encoding]::UTF8)
    $lines = $raw -replace "`r`n", "`n" -split "`n"

    # Collect fenced blocks, remembering the last "## " heading seen before each.
    $blocks = @()
    $heading = $null
    $inFence = $false
    $buf = $null
    foreach ($line in $lines) {
        if ($line -match '^\s*```') {
            if ($inFence) {
                $blocks += [pscustomobject]@{ Heading = $heading; Text = ($buf -join "`n") }
                $inFence = $false
            } else {
                $inFence = $true
                $buf = New-Object System.Collections.Generic.List[string]
            }
            continue
        }
        if ($inFence) { $buf.Add($line); continue }
        if ($line -match '^##\s+(.+?)\s*$') { $heading = $Matches[1] }
    }
    if ($inFence) {
        Write-Host "FAIL $name : unterminated fenced block"
        $failed = $true
    }
    if ($blocks.Count -ne 3) {
        Write-Host "FAIL $name : expected exactly 3 fenced blocks, found $($blocks.Count)"
        $failed = $true
    }

    foreach ($f in $fields) {
        $match = @($blocks | Where-Object { $_.Heading -eq $f.Heading })
        if ($match.Count -ne 1) {
            Write-Host "FAIL $name [$($f.Heading)] : expected exactly 1 fenced block under this heading, found $($match.Count)"
            $failed = $true
            continue
        }
        $text = $match[0].Text.Trim().Normalize([Text.NormalizationForm]::FormC)
        $count = Get-CharCount $text
        if ($count -eq 0) {
            Write-Host "FAIL $name [$($f.Heading)] : empty"
            $failed = $true
        } elseif ($count -gt $f.Limit) {
            Write-Host "FAIL $name [$($f.Heading)] : $count characters, limit $($f.Limit)"
            $failed = $true
        } else {
            Write-Host "ok   $name [$($f.Heading)] : $count / $($f.Limit)"
        }
    }
}

if ($failed) { exit 1 }
exit 0
