# Tests, signs and publishes the version in version.properties. Usage: scripts\release.ps1 [-Notes "..."] [-DryRun] [-PreRelease]
param([string]$Notes = 'Mejoras y correcciones.', [switch]$DryRun, [switch]$PreRelease)
$ErrorActionPreference = 'Stop'
Set-Location (Split-Path $PSScriptRoot)
function Assert-Ok([string]$What) { if ($LASTEXITCODE -ne 0) { throw "Fallo en: $What" } }
# git and gh write progress to stderr even on success; Windows PowerShell 5.1 turns that into a
# terminating error under 'Stop'. Run them with 'Continue' and judge only by the exit code.
function Invoke-Native([string]$What, [scriptblock]$Command) {
    $previous = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try { & $Command 2>&1 | ForEach-Object { Write-Host "$_" } } finally { $ErrorActionPreference = $previous }
    Assert-Ok $What
}

if (git status --porcelain) { throw 'Hay cambios sin guardar en git.' }
if (-not $DryRun) {
    # Publishing from another branch, or from one that is behind, would leave out what was done elsewhere.
    if ((git rev-parse --abbrev-ref HEAD) -ne 'main') { throw 'Publica desde la rama main.' }
    Invoke-Native 'git fetch' { git fetch origin main --quiet }
    if ([int](git rev-list --count 'HEAD..origin/main') -gt 0) { throw 'origin/main tiene cambios que no tienes: haz git pull antes.' }
    gh auth status *> $null
    if ($LASTEXITCODE -ne 0) { throw 'gh no tiene la sesión iniciada: ejecuta gh auth login.' }
}
$version = ConvertFrom-StringData (Get-Content version.properties -Raw)
$tag = "v$($version.name)"
# Without -Notes, the notes are the section of this version in CHANGELOG.md, or else the unreleased one.
if (-not $PSBoundParameters.ContainsKey('Notes') -and (Test-Path CHANGELOG.md)) {
    $log = Get-Content CHANGELOG.md -Raw
    foreach ($title in @($version.name, 'Unreleased')) {
        if ($log -match "(?ms)^## $([regex]::Escape($title))\s*\r?\n(.*?)(?=^## |\z)") { $Notes = $Matches[1].Trim(); break }
    }
}
if (git tag --list $tag) { throw "La versión $tag ya existe. Sube code y name en version.properties." }

# Nothing private may be published: keys, data files, workbooks or tokens.
& "$PSScriptRoot\privacy-check.ps1"

& .\gradlew.bat :core:test :app:testDebugUnitTest :app:assembleRelease :tools:classes -q
Assert-Ok 'tests o compilación'

$apk = 'app\build\outputs\apk\release\app-release.apk'
if (-not (Test-Path $apk)) { throw 'No hay APK firmado. Ejecuta scripts\new-signing-key.ps1.' }
$tools = Get-ChildItem "$env:ANDROID_HOME\build-tools" | Sort-Object { [version]($_.Name -replace '-.*') } | Select-Object -Last 1
& "$($tools.FullName)\apksigner.bat" verify $apk
Assert-Ok 'firma'

$out = New-Item -ItemType Directory -Force 'build\release'
Copy-Item $apk "$out\piggybank.apk" -Force
$hash = (Get-FileHash "$out\piggybank.apk" -Algorithm SHA256).Hash.ToLower()
# The app only installs a release signed with ML-DSA-65. The tool refuses a seed whose public key the app does not carry.
$seed = (Join-Path $env:USERPROFILE '.piggybank\ota-mldsa65.seed') -replace '\\', '/'
$signature = (Join-Path $out 'piggybank.sig') -replace '\\', '/'
if (Test-Path $signature) { Remove-Item $signature }
& .\gradlew.bat -q :tools:run "--args=sign '$seed' io.github.danix29.piggybank $($version.code) $($version.name) $hash '$signature'"
Assert-Ok 'firma ML-DSA-65'
$info = [ordered]@{
    versionCode = [int]$version.code; versionName = $version.name; sha256 = $hash
    sigAlg = 'ML-DSA-65'; sig = [IO.File]::ReadAllText($signature)
} | ConvertTo-Json -Compress
[IO.File]::WriteAllText("$out\piggybank.json", $info)
if ($DryRun) { Write-Output "Preparada $tag sin publicar: $out"; exit 0 }

Invoke-Native 'git push' { git push origin main }
# Draft first, so phones never see a release with a missing file.
$extra = if ($PreRelease) { @('--prerelease') } else { @() }
# Notes go through a file: multi-line text as a native argument gets mangled by Windows PowerShell 5.1.
$notesFile = Join-Path $out 'notes.md'
[IO.File]::WriteAllText($notesFile, $Notes, (New-Object Text.UTF8Encoding $false))
Invoke-Native 'crear versión' { gh release create $tag "$out\piggybank.apk" "$out\piggybank.json" --draft --target main @extra --title "PiggyBank $($version.name)" --notes-file $notesFile }
# A test version never becomes the latest one: only phones with the test channel on will see it.
$flag = if ($PreRelease) { '--prerelease' } else { '--latest' }
Invoke-Native 'publicar versión' { gh release edit $tag --draft=false $flag }
Invoke-Native 'git fetch' { git fetch --tags --quiet }
Write-Output ("Publicada $tag" + $(if ($PreRelease) { " como versión de prueba. Para pasarla a estable: gh release edit $tag --prerelease=false --latest" }))
