# Запуск сервера Kingdom Engine под Windows (PowerShell 5.1).
#
#   powershell -NoProfile -ExecutionPolicy Bypass -File engine\scripts\run.ps1
#   powershell -NoProfile -ExecutionPolicy Bypass -File engine\scripts\run.ps1 -Config .\engine.toml
#
# Собранный бинарник: engine\target\release\kingdom-engine.exe (или debug).

param(
    [string]$Config = 'config/engine.toml',
    [string]$CargoHome = $env:CARGO_HOME,
    [switch]$Debug
)

$ErrorActionPreference = 'Stop'
$engineRoot = Split-Path -Parent (Split-Path -Parent $MyInvocation.MyCommand.Path)
Push-Location $engineRoot
try {
    if ($CargoHome -and (Test-Path (Join-Path $CargoHome 'bin\cargo.exe'))) {
        $env:PATH = "$(Join-Path $CargoHome 'bin');$env:PATH"
    }
    $profile = if ($Debug) { 'debug' } else { 'release' }
    $binary = Join-Path $engineRoot "target\$profile\kingdom-engine.exe"
    if (-not (Test-Path $binary)) {
        throw "Бинарник не найден: $binary. Сначала соберите движок (scripts\build.ps1)."
    }
    Write-Host "[kingdom-engine] запуск $binary --config $Config serve"
    & $binary --config $Config serve
    if ($LASTEXITCODE -ne 0) { throw "Движок завершился с кодом $LASTEXITCODE" }
}
finally {
    Pop-Location
}
