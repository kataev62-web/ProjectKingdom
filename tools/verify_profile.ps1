<#
    Project Kingdom — проверка изолированного игрового профиля волны №2.

    Только чтение: ничего не изменяет и не удаляет. Печатает отчёт о:
      * совпадении JAR Project Kingdom на клиенте и сервере (sha256);
      * отсутствии дублей JAR Project Kingdom (известная причина падения Forge);
      * совместимости Distant Horizons / Chunky и состоянии дальней генерации;
      * различиях набора модов клиента и сервера;
      * наличии миров, ресурс-пака RU и библиотеки проектов.

    Использование:
      powershell -NoProfile -ExecutionPolicy Bypass -File tools\verify_profile.ps1
#>
[CmdletBinding()]
param(
    [string]$ClientGame = "D:\ProjectKingdom\game",
    [string]$ServerRoot = "D:\ProjectKingdom\server-test",
    [string]$World = "kingdom-archipelago-v2-accept"
)

$ErrorActionPreference = 'Stop'

function Section([string]$title) { Write-Host ""; Write-Host "== $title ==" -ForegroundColor Cyan }

Section "JAR Project Kingdom"
$clientJars = @(Get-ChildItem -Path (Join-Path $ClientGame "mods") -Filter "kingdomnpc*.jar" -File -ErrorAction SilentlyContinue)
$serverJars = @(Get-ChildItem -Path (Join-Path $ServerRoot "mods") -Filter "kingdomnpc*.jar" -File -ErrorAction SilentlyContinue)
Write-Host "клиент: $($clientJars.Count) файл(ов): $($clientJars.Name -join ', ')"
Write-Host "сервер: $($serverJars.Count) файл(ов): $($serverJars.Name -join ', ')"
if ($clientJars.Count -ne 1 -or $serverJars.Count -ne 1) {
    Write-Host "ОШИБКА: ожидается ровно один JAR Project Kingdom в каждой папке модов." -ForegroundColor Red
} else {
    $ch = (Get-FileHash -LiteralPath $clientJars[0].FullName -Algorithm SHA256).Hash
    $sh = (Get-FileHash -LiteralPath $serverJars[0].FullName -Algorithm SHA256).Hash
    Write-Host "sha256 клиента: $ch"
    Write-Host "sha256 сервера: $sh"
    if ($ch -eq $sh) { Write-Host "СОВПАДЕНИЕ: клиент и сервер на одном JAR." -ForegroundColor Green }
    else { Write-Host "ОШИБКА: клиент и сервер на разных JAR." -ForegroundColor Red }
    Write-Host "размер: $($clientJars[0].Length) байт"
}

Section "Distant Horizons / Chunky"
foreach ($pair in @(@("клиент", (Join-Path $ClientGame "mods")), @("сервер", (Join-Path $ServerRoot "mods")))) {
    $label = $pair[0]; $folder = $pair[1]
    $dh = @(Get-ChildItem -Path $folder -Filter "*DistantHorizons*" -File -ErrorAction SilentlyContinue)
    $chunky = @(Get-ChildItem -Path $folder -Filter "*Chunky*" -File -ErrorAction SilentlyContinue)
    Write-Host "${label}: Distant Horizons=$($dh.Count) ($($dh.Name -join ', ')), Chunky=$($chunky.Count) ($($chunky.Name -join ', '))"
    if ($dh.Count -gt 0 -and $chunky.Count -gt 0) {
        Write-Host "  ОШИБКА: Distant Horizons и Chunky в одной папке — конфликт генерации." -ForegroundColor Red
    }
}
$dhConfig = Join-Path $ClientGame "config\DistantHorizons.toml"
if (Test-Path $dhConfig) {
    $text = Get-Content -LiteralPath $dhConfig -Raw
    $enabled = $text -match '(?m)^enableRendering\s*=\s*true'
    Write-Host "дальняя генерация Distant Horizons (enableRendering): $(if($enabled){'ВКЛЮЧЕНА'}else{'выключена'})"
    if ($enabled) { Write-Host "  ВНИМАНИЕ: дальнюю генерацию нужно отключить до подтверждения совместимости." -ForegroundColor Yellow }
} else { Write-Host "Distant Horizons в клиентском профиле отсутствует." }

Section "Набор модов: только клиент / только сервер"
$clientMods = @(Get-ChildItem -Path (Join-Path $ClientGame "mods") -Filter "*.jar" -File | Select-Object -ExpandProperty Name)
$serverMods = @(Get-ChildItem -Path (Join-Path $ServerRoot "mods") -Filter "*.jar" -File | Select-Object -ExpandProperty Name)
$onlyClient = $clientMods | Where-Object { $serverMods -notcontains $_ }
$onlyServer = $serverMods | Where-Object { $clientMods -notcontains $_ }
Write-Host "только клиент ($($onlyClient.Count)): $($onlyClient -join ', ')"
Write-Host "только сервер ($($onlyServer.Count)): $($onlyServer -join ', ')"
Write-Host "общих: $($clientMods.Count - $onlyClient.Count)"

Section "Мир, ресурс-пак и библиотека"
$worldPath = Join-Path $ServerRoot $World
Write-Host "мир '$World': $(if (Test-Path $worldPath) { 'найден' } else { 'НЕ НАЙДЕН' })"
$packs = @(Get-ChildItem -Path (Join-Path $ClientGame "resourcepacks") -Filter "*Kingdom*.zip" -File -ErrorAction SilentlyContinue)
Write-Host "ресурс-пак RU в клиенте: $(if($packs.Count -gt 0){$packs.Name -join ', '}else{'НЕ НАЙДЕН'})"
$schematics = @(Get-ChildItem -Path (Join-Path $ClientGame "schematics") -Recurse -Filter "*.nbt" -File -ErrorAction SilentlyContinue)
Write-Host "библиотека проектов (клиент): $($schematics.Count) схем"
$ops = Join-Path $ServerRoot "ops.json"
if (Test-Path $ops) {
    $raw = Get-Content -LiteralPath $ops -Raw
    Write-Host "ops.json: $raw"
}
$serverLog = Join-Path $ServerRoot "logs\latest.log"
if (Test-Path $serverLog) { Write-Host "лог сервера: $serverLog" }
