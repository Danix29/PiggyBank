# Fails if anything private is tracked by git: keys, data files, workbooks, tokens or personal data.
$ErrorActionPreference = 'Stop'
Set-Location (Split-Path $PSScriptRoot)
$files = git ls-files
$private = $files | Where-Object { $_ -match '\.(jks|keystore|p12|pfx|pem|xlsx?|csv|db|bak)$|(^|/)private/|signing\.properties|local\.properties|(^|/)\.env$|desktop\.json$|excel-state\.json$|pairing\.png$' }
if ($private) { throw "Archivos privados en git: $($private -join ', ')" }
$secrets = git grep -nIE 'gh[pousr]_[A-Za-z0-9]{30,}|github_pat_|AKIA[0-9A-Z]{16}|-----BEGIN [A-Z ]*PRIVATE KEY|storePassword=[0-9a-f]{10,}|[A-Za-z0-9._%+-]+@gmail\.com|ES[0-9]{22}|ES[0-9]{2}( ?[0-9]{4}){5}|script\.google\.com/macros/s/[A-Za-z0-9_-]{25,}/exec|piggybank://pair\?u=[^ ]*k=[0-9a-f]{64}' -- . ':!scripts/privacy-check.ps1' ':!scripts/release.ps1'
# The IBAN of the examples in the standard is public and the tests use it on purpose.
$secrets = @($secrets | Where-Object { $_ -notmatch 'ES91 2100 0418 4502 0005 1332' })
if ($secrets) { throw "Posibles datos privados:`n$($secrets -join "`n")" }
Write-Output 'Sin datos privados en git.'
exit 0
