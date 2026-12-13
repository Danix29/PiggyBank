# Tests, signs and publishes the version in version.properties. Usage: scripts\release.ps1 [-Notes "..."] [-DryRun]
param([string]$Notes = 'Mejoras y correcciones.', [switch]$DryRun)
$ErrorActionPreference = 'Stop'
Set-Location (Split-Path $PSScriptRoot)
function Assert-Ok([string]$What) { if ($LASTEXITCODE -ne 0) { throw "Fallo en: $What" } }

if (git status --porcelain) { throw 'Hay cambios sin guardar en git.' }
$version = ConvertFrom-StringData (Get-Content version.properties -Raw)
$tag = "v$($version.name)"
if (git tag --list $tag) { throw "La versión $tag ya existe. Sube code y name en version.properties." }

# Nothing private may be published: keys, data files, workbooks or tokens.
$files = git ls-files
$private = $files | Where-Object { $_ -match '\.(jks|keystore|xlsx?|csv|db|bak)$|(^|/)private/|signing\.properties|local\.properties' }
if ($private) { throw "Archivos privados en git: $($private -join ', ')" }
$secrets = git grep -nIE 'gh[pousr]_[A-Za-z0-9]{30,}|github_pat_|AKIA[0-9A-Z]{16}|-----BEGIN [A-Z ]*PRIVATE KEY|storePassword=[0-9a-f]{10,}|[A-Za-z0-9._%+-]+@gmail\.com|ES[0-9]{22}' -- . ':!scripts/release.ps1'
if ($secrets) { throw "Posibles datos privados:`n$($secrets -join "`n")" }

& .\gradlew.bat :core:test :app:testDebugUnitTest :app:assembleRelease -q
Assert-Ok 'tests o compilación'

$apk = 'app\build\outputs\apk\release\app-release.apk'
if (-not (Test-Path $apk)) { throw 'No hay APK firmado. Ejecuta scripts\new-signing-key.ps1.' }
$tools = Get-ChildItem "$env:ANDROID_HOME\build-tools" | Sort-Object { [version]($_.Name -replace '-.*') } | Select-Object -Last 1
& "$($tools.FullName)\apksigner.bat" verify $apk
Assert-Ok 'firma'

$out = New-Item -ItemType Directory -Force 'build\release'
Copy-Item $apk "$out\piggybank.apk" -Force
$hash = (Get-FileHash "$out\piggybank.apk" -Algorithm SHA256).Hash.ToLower()
$info = [ordered]@{ versionCode = [int]$version.code; versionName = $version.name; sha256 = $hash } | ConvertTo-Json -Compress
[IO.File]::WriteAllText("$out\piggybank.json", $info)
if ($DryRun) { Write-Output "Preparada $tag sin publicar: $out"; exit 0 }

git push origin main
Assert-Ok 'git push'
# Draft first, so phones never see a release with a missing file.
gh release create $tag "$out\piggybank.apk" "$out\piggybank.json" --draft --target main --title "PiggyBank $($version.name)" --notes $Notes
Assert-Ok 'crear versión'
gh release edit $tag --draft=false --latest
Assert-Ok 'publicar versión'
git fetch --tags --quiet
Write-Output "Publicada $tag"
