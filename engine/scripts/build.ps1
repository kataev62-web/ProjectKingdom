# Сборка Kingdom Engine под Windows (PowerShell 5.1).
#
# Использование:
#   powershell -NoProfile -ExecutionPolicy Bypass -File engine\scripts\build.ps1
#   powershell -NoProfile -ExecutionPolicy Bypass -File engine\scripts\build.ps1 -Release -Test
#   powershell -NoProfile -ExecutionPolicy Bypass -File engine\scripts\build.ps1 -Release -Target x86_64-unknown-linux-gnu
#   powershell -NoProfile -ExecutionPolicy Bypass -File engine\scripts\build.ps1 -Release -All
#
# Если cargo не найден в PATH, задайте CARGO_HOME или переменную -CargoHome.
# Каталог сборки можно увести на другой диск через CARGO_TARGET_DIR.

param(
    [switch]$Release,
    [switch]$Test,
    [switch]$All,
    [string]$Target = '',
    [string]$CargoHome = $env:CARGO_HOME,
    [string]$Protoc = $env:PROTOC,
    [string]$TargetDir = $env:CARGO_TARGET_DIR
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
    if ($TargetDir) {
        $env:CARGO_TARGET_DIR = $TargetDir
    }

    $targets = @()
    if ($All) {
        $targets = @('x86_64-pc-windows-msvc', 'x86_64-unknown-linux-gnu')
    } elseif ($Target) {
        $targets = @($Target)
    }

    $arguments = @('build')
    if ($Release) { $arguments += '--release' }
    if ($Test) { $arguments += '--tests' }

    foreach ($current in $targets) {
        Write-Host "[kingdom-engine] cargo $($arguments -join ' ') --target $current"
        & cargo @arguments --target $current
        if ($LASTEXITCODE -ne 0) { throw "cargo build завершился с кодом $LASTEXITCODE" }
        $profile = if ($Release) { 'release' } else { 'debug' }
        $built = Join-Path $engineRoot "target\$current\$profile"
        if (Test-Path $built) {
            $dist = Join-Path $engineRoot "dist\$current\$profile"
            New-Item -ItemType Directory -Force -Path $dist | Out-Null
            Get-ChildItem $built -File -ErrorAction SilentlyContinue |
                Where-Object { $_.Name -like 'kingdom-engine-*' -and $_.Extension -ne '.d' -and $_.Extension -ne '.pdb' } |
                Copy-Item -Destination $dist -Force
            Write-Host "[kingdom-engine] готово: $dist"
        }
    }

    if (-not $targets) {
        Write-Host "[kingdom-engine] cargo $($arguments -join ' ')"
        & cargo @arguments
        if ($LASTEXITCODE -ne 0) { throw "cargo build завершился с кодом $LASTEXITCODE" }
    }

    if ($Test) {
        Write-Host '[kingdom-engine] cargo test'
        & cargo test
        if ($LASTEXITCODE -ne 0) { throw "cargo test завершился с кодом $LASTEXITCODE" }
    }
    Write-Host '[kingdom-engine] готово'
}
finally {
    Pop-Location
}
