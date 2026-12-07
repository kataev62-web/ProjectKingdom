# Сборка Kingdom Engine под Windows (PowerShell 5.1).
#
# Использование:
#   powershell -NoProfile -ExecutionPolicy Bypass -File engine\scripts\build.ps1
#   powershell -NoProfile -ExecutionPolicy Bypass -File engine\scripts\build.ps1 -Release -Test
#
# Если cargo не найден в PATH, задайте CARGO_HOME или переменную -CargoHome.
# Каталог сборки можно увести на другой диск через CARGO_TARGET_DIR.

param(
    [switch]$Release,
    [switch]$Test,
    [string]$CargoHome = $env:CARGO_HOME,
    [string]$Protoc = $env:PROTOC
)

$ErrorActionPreference = 'Stop'
$engineRoot = Split-Path -Parent (Split-Path -Parent $MyInvocation.MyCommand.Path)
Push-Location $engineRoot
try {
    if ($CargoHome -and (Test-Path (Join-Path $CargoHome 'bin\cargo.exe'))) {
        $env:PATH = "$(Join-Path $CargoHome 'bin');$env:PATH"
    }
    if (-not (Get-Command cargo -ErrorAction SilentlyContinue)) {
        throw 'cargo не найден: установите Rust или задайте -CargoHome'
    }
    if ($Protoc -and (Test-Path $Protoc)) {
        $env:PROTOC = $Protoc
    }
    $arguments = @('--no-daemon')
    if ($Release) { $arguments += '--release' }
    Write-Host "[kingdom-engine] cargo build $($arguments -join ' ')"
    & cargo build @arguments
    if ($LASTEXITCODE -ne 0) { throw "cargo build завершился с кодом $LASTEXITCODE" }
    if ($Test) {
        Write-Host '[kingdom-engine] cargo test'
        & cargo test --no-daemon
        if ($LASTEXITCODE -ne 0) { throw "cargo test завершился с кодом $LASTEXITCODE" }
    }
    Write-Host '[kingdom-engine] готово'
}
finally {
    Pop-Location
}
