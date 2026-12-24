# Builds the release and prints the size of the APK, to notice when something makes it grow.
$ErrorActionPreference = 'Stop'
Set-Location (Split-Path $PSScriptRoot)
.\gradlew.bat :app:assembleRelease -q
if ($LASTEXITCODE -ne 0) { throw 'La compilación falló.' }
Get-ChildItem app\build\outputs\apk\release\*.apk | ForEach-Object { '{0}: {1:N2} MB' -f $_.Name, ($_.Length / 1MB) }
