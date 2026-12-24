# Installs the desktop tool for this user and runs it every two hours. No administrator rights needed.
# -OnACOnly: it does not run on battery, to spare the laptop. -Uninstall: removes the schedule and the code.
param([switch]$OnACOnly, [switch]$Uninstall)
$ErrorActionPreference = 'Stop'
if ($Uninstall) {
    # Removes the schedule and the copy of the code. The settings, the log and the secret stay in ~/.piggybank.
    Unregister-ScheduledTask -TaskName 'PiggyBank Excel' -Confirm:$false -ErrorAction SilentlyContinue
    Remove-Item (Join-Path $env:USERPROFILE '.piggybank\desktop\piggybank_desktop') -Recurse -Force -ErrorAction SilentlyContinue
    Write-Output 'Desinstalado. Tus ajustes y la clave siguen en ~/.piggybank.'
    exit 0
}
$root = Split-Path $PSScriptRoot
$base = Join-Path $env:USERPROFILE '.piggybank'
$target = Join-Path $base 'desktop'
$venv = Join-Path $base 'venv'

New-Item -ItemType Directory -Force $target | Out-Null
# The folder holds the secret of the sheet, the settings and the signing key: only this user and the system may open it.
$me = [Security.Principal.WindowsIdentity]::GetCurrent().User.Value
icacls $base /inheritance:r /grant:r "*${me}:(OI)(CI)F" '*S-1-5-18:(OI)(CI)F' | Out-Null
if ($LASTEXITCODE -ne 0) { throw 'No se han podido restringir los permisos de la carpeta.' }
if (Test-Path "$target\piggybank_desktop") { Remove-Item "$target\piggybank_desktop" -Recurse -Force -Confirm:$false }
Copy-Item "$PSScriptRoot\piggybank_desktop" $target -Recurse
Copy-Item "$root\bridge\Code.gs" $target -Force
if (-not (Test-Path "$venv\Scripts\pythonw.exe")) { python -m venv $venv }
& "$venv\Scripts\python.exe" -m pip install --quiet --disable-pip-version-check -r "$PSScriptRoot\requirements.txt"
if ($LASTEXITCODE -ne 0) { throw 'No se han podido instalar las dependencias.' }

$action = New-ScheduledTaskAction -Execute "$venv\Scripts\pythonw.exe" -Argument '-m piggybank_desktop sync' -WorkingDirectory $target
$trigger = New-ScheduledTaskTrigger -Once -At (Get-Date).Date -RepetitionInterval (New-TimeSpan -Hours 2)
# StartWhenAvailable: if the computer was off, it runs soon after signing in.
$battery = if ($OnACOnly) { @{} } else { @{ AllowStartIfOnBatteries = $true; DontStopIfGoingOnBatteries = $true } }
$settings = New-ScheduledTaskSettingsSet -StartWhenAvailable -RunOnlyIfNetworkAvailable @battery `
    -ExecutionTimeLimit (New-TimeSpan -Minutes 10) -MultipleInstances IgnoreNew
Register-ScheduledTask -TaskName 'PiggyBank Excel' -Action $action -Trigger $trigger -Settings $settings -Force `
    -Description 'Añade a tu Excel los movimientos de PiggyBank.' | Out-Null
Write-Output "Instalado en $target"
