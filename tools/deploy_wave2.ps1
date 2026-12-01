<#
    Project Kingdom — установка игровой сборки волны №2 в изолированный профиль.

    Скрипт выполняет только безопасные операции в тестовом профиле:
      * корректно останавливает тестовый сервер (save-all + stop через RCON);
      * удаляет ПРЕДЫДУЩИЕ копии JAR Project Kingdom, чтобы Forge не увидел
        два одинаковых мода (известная причина падения при обновлении);
      * ставит ровно один новый JAR в клиент и в сервер;
      * отключает дальнюю генерацию Distant Horizons до подтверждения
        совместимости с Chunky и генерацией биомов TFC;
      * проверяет, что клиент и сервер получили одинаковый файл (sha256).

    Основной мир, рабочий сервер NKOHosting и main-ветка не затрагиваются.

    Использование:
      powershell -NoProfile -ExecutionPolicy Bypass -File tools\deploy_wave2.ps1 `
        -Jar "D:\ProjectKingdom\release\kingdomnpc-wave2.jar" `
        -ClientGame "D:\ProjectKingdom\game" `
        -ServerRoot "D:\ProjectKingdom\server-test"
#>
[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)][string]$Jar,
    [string]$ClientGame = "D:\ProjectKingdom\game",
    [string]$ServerRoot = "D:\ProjectKingdom\server-test",
    [string]$RconHost = "127.0.0.1",
    [int]$RconPort = 25575,
    [string]$RconPassword = "kingdom-local-test",
    [string]$RconScript = "validation\rcon_client.py"
)

$ErrorActionPreference = 'Stop'

function Write-Step([string]$text) { Write-Host "[deploy] $text" -ForegroundColor Cyan }

function Stop-TestServer {
    $script = Join-Path (Get-Location) $RconScript
    if (-not (Test-Path $script)) { Write-Step "RCON-скрипт не найден: сервер не останавливаем."; return }
    Write-Step "Мягкая остановка тестового сервера (save-all + stop)..."
    & py -3.12 $script $RconHost $RconPort $RconPassword 'save-all' 'stop' | Out-Null
    Start-Sleep -Seconds 12
}

function Install-KingdomJar([string]$modsFolder, [string]$label) {
    if (-not (Test-Path $modsFolder)) { throw "Папка модов не найдена: $modsFolder" }
    Write-Step "$label: чистка прежних копий Project Kingdom..."
    Get-ChildItem -Path $modsFolder -Filter "kingdomnpc*.jar" -File -ErrorAction SilentlyContinue |
        ForEach-Object {
            Write-Step "  удалён устаревший $($_.Name)"
            Remove-Item -LiteralPath $_.FullName -Force
        }
    Get-ChildItem -Path $modsFolder -Filter "kingdom-pack-integration*.jar" -File -ErrorAction SilentlyContinue |
        ForEach-Object { Write-Step "  удалён дубль пакета $($_.Name)"; Remove-Item -LiteralPath $_.FullName -Force }
    $target = Join-Path $modsFolder (Split-Path -Leaf $Jar)
    Copy-Item -LiteralPath $Jar -Destination $target -Force
    Write-Step "$label: установлен $(Split-Path -Leaf $Jar)"
    return $target
}

function Disable-DistantHorizons([string]$gameRoot) {
    $config = Join-Path $gameRoot "config\DistantHorizons.toml"
    if (-not (Test-Path $config)) { Write-Step "Distant Horizons не установлен в профиле."; return }
    $text = Get-Content -LiteralPath $config -Raw
    if ($text -match '(?m)^enableRendering\s*=\s*false') {
        Write-Step "Distant Horizons: дальний рендеринг уже выключен."
    } else {
        $text = [regex]::Replace($text, '(?m)^enableRendering\s*=\s*\w+', 'enableRendering = false')
        Set-Content -LiteralPath $config -Value $text -Encoding UTF8
        Write-Step "Distant Horizons: дальний рендеринг выключен (дальняя генерация отключена)."
    }
}

function Assert-NoModPair([string]$modsFolder, [string]$first, [string]$second) {
    $a = Get-ChildItem -Path $modsFolder -Filter "*$first*" -File -ErrorAction SilentlyContinue
    $b = Get-ChildItem -Path $modsFolder -Filter "*$second*" -File -ErrorAction SilentlyContinue
    if ($a -and $b) {
        throw "В одной папке модов стоят $first и $second: $($a.Name -join ', ') / $($b.Name -join ', ')"
    }
}

if (-not (Test-Path $Jar)) { throw "JAR не найден: $Jar" }

Stop-TestServer

$clientMods = Join-Path $ClientGame "mods"
$serverMods = Join-Path $ServerRoot "mods"

Assert-NoModPair $clientMods "DistantHorizons" "Chunky"
Assert-NoModPair $serverMods "DistantHorizons" "Chunky"

$clientJar = Install-KingdomJar $clientMods "Клиент"
$serverJar = Install-KingdomJar $serverMods "Сервер"

Disable-DistantHorizons $ClientGame

$clientHash = (Get-FileHash -LiteralPath $clientJar -Algorithm SHA256).Hash
$serverHash = (Get-FileHash -LiteralPath $serverJar -Algorithm SHA256).Hash
Write-Step "SHA256 клиента: $clientHash"
Write-Step "SHA256 сервера: $serverHash"
if ($clientHash -ne $serverHash) { throw "Клиент и сервер получили разные файлы!" }

Write-Step "Готово. Запуск сервера: $ServerRoot\run.bat, клиент: $ServerRoot\start_client.bat" -ForegroundColor Green
