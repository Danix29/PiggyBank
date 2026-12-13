# Creates the signing key once, outside the repository. Losing it means the installed app can no longer be updated.
$ErrorActionPreference = 'Stop'
$dir = Join-Path $env:USERPROFILE '.piggybank'
$store = Join-Path $dir 'piggybank.jks'
if (Test-Path $store) { throw "La clave ya existe: $store" }
New-Item -ItemType Directory -Force $dir | Out-Null

$bytes = New-Object byte[] 32
[Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($bytes)
$env:PIGGY_PASS = -join ($bytes | ForEach-Object { $_.ToString('x2') })
try {
    & "$env:JAVA_HOME\bin\keytool.exe" -genkeypair -keystore $store -storetype PKCS12 -alias piggybank -keyalg RSA -keysize 4096 `
        -validity 18250 -dname 'CN=PiggyBank' -storepass:env PIGGY_PASS
    if ($LASTEXITCODE -ne 0) { throw 'keytool ha fallado' }
    $lines = "storeFile=$($store -replace '\\', '/')", "storePassword=$env:PIGGY_PASS", 'keyAlias=piggybank'
    [IO.File]::WriteAllLines((Join-Path $dir 'signing.properties'), $lines)
} finally {
    Remove-Item Env:PIGGY_PASS
}
# Only this Windows user can read the folder.
icacls $dir /inheritance:r /grant:r "$($env:USERNAME):(OI)(CI)F" | Out-Null
Write-Output "Clave creada en $dir"
