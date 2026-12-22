# Fails if anything private is tracked by git: keys, data files, workbooks, tokens or personal data.
$ErrorActionPreference = 'Stop'
Set-Location (Split-Path $PSScriptRoot)
$files = git ls-files
$private = $files | Where-Object { $_ -match '\.(jks|keystore|xlsx?|csv|db|bak)$|(^|/)private/|signing\.properties|local\.properties' }
if ($private) { throw "Archivos privados en git: $($private -join ', ')" }
$secrets = git grep -nIE 'gh[pousr]_[A-Za-z0-9]{30,}|github_pat_|AKIA[0-9A-Z]{16}|-----BEGIN [A-Z ]*PRIVATE KEY|storePassword=[0-9a-f]{10,}|[A-Za-z0-9._%+-]+@gmail\.com|ES[0-9]{22}' -- . ':!scripts/privacy-check.ps1' ':!scripts/release.ps1'
if ($secrets) { throw "Posibles datos privados:`n$($secrets -join "`n")" }
Write-Output 'Sin datos privados en git.'
exit 0
