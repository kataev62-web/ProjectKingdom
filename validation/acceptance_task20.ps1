# Игровая приёмка задания №20 на копии мира владельца.
#
#   powershell -NoProfile -ExecutionPolicy Bypass -File acceptance_task20.ps1 `
#     -JarPath <путь к новому jar> -WorldSource <папка мира>
#
# Скрипт останавливает тестовый сервер, подменяет мод, копирует мир владельца,
# поднимает мост Kingdom Engine и сервер, снимает снимок состояния, назначает
# восемь новых профессий жителям, даёт миру пожить, снимает второй снимок,
# возвращает профессии и гасит сервер. Отчёт и логи остаются рядом с сервером.
param(
    [Parameter(Mandatory = $true)][string]$JarPath,
    [Parameter(Mandatory = $true)][string]$WorldSource,
    [string]$ServerDir = 'D:\ProjectKingdom\server-test',
    [string]$AcceptName = 'kingdom-npc-20-accept',
    [int]$WaitSeconds = 900,
    [int]$LiveSeconds = 300,
    [string]$EngineExe = 'D:\RustToolchain\target-npc\debug\kingdom-engine.exe'
)

$ErrorActionPreference = 'Stop'
$stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
$log = Join-Path $ServerDir "task20-accept-$stamp.out.log"
$report = Join-Path $ServerDir "task20-accept-$stamp.report.txt"
$engineLog = Join-Path $ServerDir "task20-engine-$stamp.out.log"
$rcon = Join-Path $PSScriptRoot 'rcon_client.py'
$engineToml = Join-Path $ServerDir 'kingdom-engine.toml'
$engineProps = Join-Path $ServerDir 'config\kingdom-engine.properties'

function Write-Report([string]$text) {
    Write-Host $text
    Add-Content -Path $report -Value $text -Encoding UTF8
}

# --- работа с портами и процессами -----------------------------------------

function Get-PortOwner([int]$port) {
    $connection = Get-NetTCPConnection -LocalPort $port -State Listen -ErrorAction SilentlyContinue |
        Select-Object -First 1
    if ($null -eq $connection) { return $null }
    return $connection.OwningProcess
}

function Stop-PortOwner([int]$port, [string]$why) {
    $pid_ = Get-PortOwner $port
    if ($null -eq $pid_) { return }
    Write-Report "[приёмка] $why : процесс $pid_ (порт $port)"
    Stop-Process -Id $pid_ -Force -ErrorAction SilentlyContinue
    Start-Sleep -Seconds 3
}

# --- RCON -------------------------------------------------------------------

function Rcon([string]$command) {
    $answer = ''
    try {
        $answer = & py -3 $rcon '127.0.0.1' '25575' 'kingdom-local-test' $command 2>&1 | Out-String
    } catch {
        $answer = "ОШИБКА RCON: $($_.Exception.Message)"
    }
    $flat = ($answer -replace "`r?`n", ' | ').Trim()
    $flat = $flat -replace '>>>[^\|]*\|', ''
    if ($flat.Length -gt 8000) { $flat = $flat.Substring(0, 8000) + '…' }
    return $flat
}

# --- 1. остановка прошлого сервера ------------------------------------------

Stop-PortOwner 25575 'останавливаю прошлый тестовый сервер'
if (Test-Path $engineLog) { }
$engineProcess = Get-Process kingdom-engine -ErrorAction SilentlyContinue
foreach ($item in $engineProcess) {
    Write-Report "[приёмка] останавливаю движок, pid $($item.Id)"
    Stop-Process -Id $item.Id -Force -ErrorAction SilentlyContinue
}

# --- 2. подмена мода ---------------------------------------------------------

$mods = Join-Path $ServerDir 'mods'
Get-ChildItem $mods -Filter 'kingdomnpc*.jar' -ErrorAction SilentlyContinue | ForEach-Object {
    if ($_.Name -notlike '*.bak*') {
        $backup = "$($_.FullName).bak-task20-$stamp"
        Rename-Item $_.FullName $backup
        Write-Report "[приёмка] старый мод отложен: $(Split-Path $backup -Leaf)"
    }
}
Copy-Item $JarPath (Join-Path $mods 'kingdomnpc-task20.jar') -Force
Write-Report "[приёмка] новый мод: $(Split-Path $JarPath -Leaf)"

# --- 3. копия мира владельца -------------------------------------------------

$target = Join-Path $ServerDir $AcceptName
if (Test-Path $target) {
    Write-Report "[приёмка] копия мира уже есть: $target"
} else {
    Write-Report "[приёмка] копирую мир: $WorldSource -> $target"
    Copy-Item $WorldSource $target -Recurse -Force
}
Get-ChildItem $target -Filter 'session.lock' -ErrorAction SilentlyContinue |
    ForEach-Object { try { [System.IO.File]::Delete($_.FullName) } catch { } }

# --- 4. уровень сервера ------------------------------------------------------

$properties = Join-Path $ServerDir 'server.properties'
$content = Get-Content $properties -Raw
$content = [regex]::Replace($content, '(?m)^level-name=.*$', "level-name=$AcceptName")
Set-Content -Path $properties -Value $content -Encoding ASCII -NoNewline
Write-Report "[приёмка] level-name=$AcceptName"

# --- 5. мост Kingdom Engine --------------------------------------------------

New-Item -ItemType Directory -Path (Split-Path $engineProps) -Force | Out-Null
Set-Content -Path $engineProps -Encoding ASCII -Value @(
    'engine.enabled=true'
    'engine.host=127.0.0.1'
    'engine.port=50051'
    'engine.observeIntervalTicks=100'
    'engine.planIntervalTicks=50'
    'engine.requestTimeoutMillis=5000'
)
Write-Report "[приёмка] мост движка включён: $engineProps"

Set-Content -Path $engineToml -Encoding UTF8 -Value @(
    '[server]'
    'host = "127.0.0.1"'
    'port = 50051'
    'workers = 2'
    'autosave_ticks = 20000'
    ''
    '[engine]'
    "data_dir = `"$($ServerDir -replace '\\','/')/kingdom-engine-data`""
    'plan_ttl_ticks = 1000'
    'seed = 6840652361967308801'
    'ephemeral = false'
)

$engine = $null
if (Test-Path $EngineExe) {
    $engine = Start-Process -FilePath $EngineExe `
        -ArgumentList '--config', $engineToml, 'serve' `
        -WorkingDirectory $ServerDir `
        -RedirectStandardOutput $engineLog `
        -RedirectStandardError "$engineLog.err" `
        -PassThru -WindowStyle Hidden
    Write-Report "[приёмка] движок запущен, pid $($engine.Id), лог: $engineLog"
    $deadline = (Get-Date).AddSeconds(30)
    while ((Get-Date) -lt $deadline -and $null -eq (Get-PortOwner 50051)) { Start-Sleep -Seconds 1 }
    Write-Report "[приёмка] движок слушает 50051: $($null -ne (Get-PortOwner 50051))"
} else {
    Write-Report "[приёмка] движок не найден: $EngineExe — мост останется выключенным"
}

# --- 6. запуск сервера -------------------------------------------------------

Write-Report "[приёмка] запускаю сервер, лог: $log"
$process = Start-Process -FilePath 'cmd.exe' `
    -ArgumentList '/c', 'run.bat nogui' `
    -WorkingDirectory $ServerDir `
    -RedirectStandardOutput $log `
    -RedirectStandardError "$log.err" `
    -PassThru -WindowStyle Hidden

$ready = $false
$deadline = (Get-Date).AddSeconds($WaitSeconds)
while ((Get-Date) -lt $deadline) {
    Start-Sleep -Seconds 10
    if (Test-Path $log) {
        $tail = Get-Content $log -Tail 40 -ErrorAction SilentlyContinue
        if ($tail -match 'Done \(') { $ready = $true; break }
        if ($tail -match 'Failed to start|Exception in server tick loop|FATAL') { break }
    }
    if ($process.HasExited) { break }
}
Write-Report "[приёмка] сервер готов: $ready"

# --- 7. снимки состояния -----------------------------------------------------

$summary = @(
    'kingdom admin npc list',
    'kingdom admin enterprise list',
    'kingdom admin bank stats',
    'engine status',
    'knpc integrations',
    'knpc schedule'
)
$ids = @(1, 2, 3, 4, 5, 6, 7, 8, 12)

function Run-Snapshot([string]$phase) {
    Write-Report ""
    Write-Report "[приёмка] снимок состояния: $phase"
    foreach ($command in $summary) {
        Write-Report ("  > {0} => {1}" -f $command, (Rcon $command))
    }
    foreach ($id in $ids) {
        Write-Report ("  > knpc stock {0} => {1}" -f $id, (Rcon "knpc stock $id"))
        Write-Report ("  > knpc needs {0} => {1}" -f $id, (Rcon "knpc needs $id"))
        Write-Report ("  > kingdom admin world diagnose {0} => {1}" -f $id, (Rcon "kingdom admin world diagnose $id"))
    }
}

# --- 8. назначение восьми новых профессий -----------------------------------

$assignments = @(
    @{ id = 12; job = 'hunter';        back = 'lumberjack' },
    @{ id = 4;  job = 'warehouse';     back = 'miner' },
    @{ id = 6;  job = 'fisher';        back = 'farmer' },
    @{ id = 3;  job = 'charcoal_burner'; back = 'breeder' },
    @{ id = 5;  job = 'merchant';      back = 'lumberjack' },
    @{ id = 1;  job = 'smelter';       back = 'miner' },
    @{ id = 2;  job = 'innkeeper';     back = 'miner' },
    @{ id = 8;  job = 'guard';         back = 'free' }
)

if ($ready) {
    Run-Snapshot 'сразу после старта'

    Write-Report ""
    Write-Report "[приёмка] назначаю восемь новых профессий:"
    foreach ($item in $assignments) {
        Write-Report ("  > житель #{0} => {1} => {2}" -f $item.id, $item.job, (Rcon ("kingdom admin npc job {0} {1}" -f $item.id, $item.job)))
    }

    # The work of the residents happens in the daytime: the night is a break.
    Write-Report ""
    Write-Report ("  > время суток => {0}" -f (Rcon 'time set day'))
    Write-Report ("  > погода => {0}" -f (Rcon 'weather clear'))

    # A real animal is put next to the hunter: the hunt must be a real fight
    # with a real animal and a real drop, not a simulated one.
    $needs = Rcon 'knpc needs 12'
    if ($needs -match 'позиция:\s*(\S+)\s+(-?\d+),\s*(-?\d+),\s*(-?\d+)') {
        $dimension = $matches[1]; $x = $matches[2]; $y = $matches[3]; $z = $matches[4]
        Write-Report "[приёмка] позиция охотника: $dimension $x $y $z"
        Write-Report ("  > зверь рядом с охотником => {0}" -f (Rcon ("execute in $dimension positioned $x $y $z run summon tfc:deer ~1 ~ ~1")))
    } else {
        Write-Report "[приёмка] позиция охотника не прочитана, зверь не создан"
    }

    # The resident of the owner was starving: a starving resident does not work.
    # Real TFC food is put into the real warehouses of the enterprise.
    $stock = Rcon 'knpc stock 12'
    Write-Report "[приёмка] склады охотника: $stock"
    if ($stock -match 'склад сырья:\s*(\S+)\s+(-?\d+),\s*(-?\d+),\s*(-?\d+)') {
        $storeDimension = $matches[1]; $sx = $matches[2]; $sy = $matches[3]; $sz = $matches[4]
        Write-Report ("  > еда в склад сырья => {0}" -f (Rcon ("execute in $storeDimension positioned $sx $sy $sz run item replace block $sx $sy $sz 5 with tfc:food/baked_potato 8")))
    }
    if ($stock -match 'склад продукции:\s*(\S+)\s+(-?\d+),\s*(-?\d+),\s*(-?\d+)') {
        $storeDimension = $matches[1]; $sx = $matches[2]; $sy = $matches[3]; $sz = $matches[4]
        Write-Report ("  > еда в склад продукции => {0}" -f (Rcon ("execute in $storeDimension positioned $sx $sy $sz run item replace block $sx $sy $sz 6 with tfc:food/baked_potato 8")))
    }

    Write-Report ""
    Write-Report "[приёмка] даю миру пожить $LiveSeconds с"
    Start-Sleep -Seconds $LiveSeconds

    Run-Snapshot 'после жизни мира с новыми профессиями'

    Write-Report ""
    Write-Report "[приёмка] возвращаю прежние профессии:"
    foreach ($item in $assignments) {
        Write-Report ("  > житель #{0} => {1} => {2}" -f $item.id, $item.back, (Rcon ("kingdom admin npc job {0} {1}" -f $item.id, $item.back)))
    }
    Write-Report ("  > итог: {0}" -f (Rcon 'kingdom admin npc list'))
}

# --- 9. остановка сервера и движка -------------------------------------------

try {
    $answer = Rcon 'stop'
    Write-Report "[приёмка] команда stop: $answer"
} catch {
    Write-Report "[приёмка] RCON недоступен: $($_.Exception.Message)"
}
$stopDeadline = (Get-Date).AddSeconds(120)
while ((Get-Date) -lt $stopDeadline) {
    if ($null -eq (Get-PortOwner 25575)) { break }
    Start-Sleep -Seconds 3
}
if ($null -eq (Get-PortOwner 25575)) {
    Write-Report '[приёмка] сервер остановился штатно, порт 25575 освобождён'
    $graceful = Select-String -Path $log -Pattern 'Stopping server|Saving chunks|Stopping!' -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($null -ne $graceful) { Write-Report ("[приёмка] сервер сохранил мир: " + $graceful.Line.Trim()) }
    else { Write-Report '[приёмка] в логе сервера нет штатного сохранения' }
} else {
    Stop-PortOwner 25575 'сервер не завершился сам'
}
if ($null -ne $engine -and -not $engine.HasExited) {
    Stop-Process -Id $engine.Id -Force -ErrorAction SilentlyContinue
    Write-Report '[приёмка] движок остановлен'
}

# --- 10. итог по логу --------------------------------------------------------

Write-Report ""
Write-Report "[приёмка] ключевые строки лога сервера:"
Select-String -Path $log -Pattern 'Kingdom Engine|kingdomnpc|Exception in server tick|Caused by|Preparing level|Done \(' -ErrorAction SilentlyContinue |
    Select-Object -First 60 | ForEach-Object { $_.Line } | ForEach-Object { Write-Report "  $_" }

if (Test-Path $engineLog) {
    Write-Report ""
    Write-Report "[приёмка] ключевые строки лога движка:"
    Select-String -Path $engineLog -Pattern 'observation|plan|error|warn|listen|started' -ErrorAction SilentlyContinue |
        Select-Object -First 40 | ForEach-Object { $_.Line } | ForEach-Object { Write-Report "  $_" }
}

Write-Report "[приёмка] лог: $log"
Write-Report "[приёмка] лог движка: $engineLog"
Write-Report "[приёмка] отчёт: $report"
