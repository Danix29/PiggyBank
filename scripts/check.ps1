# Runs every suite of the project and the privacy check. Stops at the first one that fails.
$ErrorActionPreference = 'Stop'
Set-Location (Split-Path $PSScriptRoot)

function Invoke-Step([string]$Name, [scriptblock]$Command) {
    Write-Output "== $Name"
    & $Command
    if ($LASTEXITCODE -ne 0) { throw "Falló: $Name" }
}

Invoke-Step 'core + app' { .\gradlew.bat :core:test :app:testDebugUnitTest }
Invoke-Step 'bridge' { node --test bridge/code.test.mjs }
$python = Join-Path $HOME '.piggybank\venv\Scripts\python.exe'
if (Test-Path $python) { Invoke-Step 'desktop' { & $python -m pytest desktop -q } } else { Write-Warning 'Sin entorno de escritorio: se omiten sus tests (desktop\install.ps1).' }
Invoke-Step 'privacidad' { .\scripts\privacy-check.ps1 }
Write-Output 'Todo en orden.'
