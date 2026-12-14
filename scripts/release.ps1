# Tests, signs and publishes the version in version.properties. Usage: scripts\release.ps1 [-Notes "..."] [-DryRun] [-PreRelease]
param([string]$Notes = 'Mejoras y correcciones.', [switch]$DryRun, [switch]$PreRelease)
$ErrorActionPreference = 'Stop'
Set-Location (Split-Path $PSScriptRoot)
function Assert-Ok([string]$What) { if ($LASTEXITCODE -ne 0) { throw "Fallo en: $What" } }

if (git status --porcelain) { throw 'Hay cambios sin guardar en git.' }
$version = ConvertFrom-StringData (Get-Content version.properties -Raw)
$tag = "v$($version.name)"
if (git tag --list $tag) { throw "La versión $tag ya existe. Sube code y name en version.properties." }

# Nothing private may be published: keys, data files, workbooks or tokens.
& "$PSScriptRoot\privacy-check.ps1"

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
gh release create $tag "$out\piggybank.apk" "$out\piggybank.json" --draft --target main $(if ($PreRelease) { '--prerelease' }) --title "PiggyBank $($version.name)" --notes $Notes
Assert-Ok 'crear versión'
# A test version never becomes the latest one: only phones with the test channel on will see it.
if ($PreRelease) { gh release edit $tag --draft=false --prerelease } else { gh release edit $tag --draft=false --latest }
Assert-Ok 'publicar versión'
git fetch --tags --quiet
Write-Output ("Publicada $tag" + $(if ($PreRelease) { " como versión de prueba. Para pasarla a estable: gh release edit $tag --prerelease=false --latest" }))
