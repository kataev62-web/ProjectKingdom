# Игровая приёмка задания №31: складская система и работоспособность профессий.
#
#   powershell -NoProfile -ExecutionPolicy Bypass -File acceptance_task31_warehouse.ps1 `
#     -JarPath <путь к новому jar> -WorldSource <папка мира владельца>
#
# Скрипт поднимает сервер на копии мира владельца и проверяет §6:
#   №1 — назначение склада: NPC распознаёт склад и его содержимое;
#   №2 — получение инструментов: NPC самостоятельно забирает инструмент;
#   №3 — работа шахтёра: непрерывная добыча и доставка ресурсов;
#   №4 — работа лесоруба: рубка деревьев и посадка саженцев;
#   №5 — пополнение склада: NPC самостоятельно возобновляет работу;
#   №6 — личное имущество: еда и личные вещи не сдаются на склад предприятия;
#   №7 — перезапуск мира: работники сохраняют привязки и продолжают работу.
param(
    [Parameter(Mandatory = $true)][string]$JarPath,
    [Parameter(Mandatory = $true)][string]$WorldSource,
    [string]$ServerDir = 'D:\ProjectKingdom\server-test',
    [string]$AcceptName = 'kingdom-v3-task31-accept',
    [int]$WaitSeconds = 900,
    [int]$LiveSeconds = 600,
    [string]$Owner = 'd1f42849-31cb-394d-ac9a-c8812fa92016'
)

$ErrorActionPreference = 'Stop'
$stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
$log = Join-Path $ServerDir "task31-warehouse-$stamp.out.log"
$report = Join-Path $ServerDir "task31-warehouse-$stamp.report.txt"
$rcon = Join-Path $PSScriptRoot 'rcon_client.py'
$properties = Join-Path $ServerDir 'server.properties'
$failures = New-Object System.Collections.Generic.List[string]

function Write-Report([string]$text) {
    Write-Host $text
    for ($attempt = 1; $attempt -le 3; $attempt++) {
        try {
            Add-Content -Path $report -Value $text -Encoding UTF8 -ErrorAction Stop
            return
        } catch {
            Start-Sleep -Milliseconds 200
        }
    }
}

# Проверка приёмки: ошибка попадает в отчёт и в список ошибок.
function Check([string]$name, [bool]$ok, [string]$detail) {
    if ($ok) { Write-Report ("[приёмка] OK   {0}: {1}" -f $name, $detail) }
    else {
        Write-Report ("[приёмка] ОШИБКА {0}: {1}" -f $name, $detail)
        $failures.Add($name)
    }
}

# --- работа с портами и процессами -------------------------------------------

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

$password = ''
foreach ($line in Get-Content $properties -ErrorAction SilentlyContinue) {
    if ($line -like 'rcon.password=*') { $password = $line.Substring(14) }
}

function Rcon([string]$command) {
    $answer = ''
    for ($attempt = 1; $attempt -le 4; $attempt++) {
        try {
            $answer = & py -3 $rcon '127.0.0.1' '25575' $password $command 2>&1 | Out-String
        } catch {
            $answer = "ОШИБКА RCON: $($_.Exception.Message)"
        }
        if ($answer -notmatch 'Traceback|ОШИБКА RCON') { break }
        Start-Sleep -Seconds 2
    }
    $flat = ($answer -replace "`r?`n", ' | ').Trim()
    $flat = $flat -replace '>>>[^\|]*\|', ''
    if ($flat.Length -gt 8000) { $flat = $flat.Substring(0, 8000) + '…' }
    return $flat
}

# --- запуск и остановка сервера ----------------------------------------------

function Start-AcceptServer([string]$logFile) {
    $process = Start-Process -FilePath 'cmd.exe' `
        -ArgumentList '/c', 'run.bat nogui' `
        -WorkingDirectory $ServerDir `
        -RedirectStandardOutput $logFile `
        -RedirectStandardError "$logFile.err" `
        -PassThru -WindowStyle Hidden
    $ready = $false
    $deadline = (Get-Date).AddSeconds($WaitSeconds)
    while ((Get-Date) -lt $deadline) {
        Start-Sleep -Seconds 10
        if (Test-Path $logFile) {
            $tail = Get-Content $logFile -Tail 40 -ErrorAction SilentlyContinue
            if ($tail -match 'Done \(') { $ready = $true; break }
            if ($tail -match 'Failed to start|Exception in server tick loop|FATAL') { break }
        }
        if ($process.HasExited) { break }
    }
    return @{ Process = $process; Ready = $ready }
}

function Stop-AcceptServer([string]$logFile) {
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
    if ($null -ne (Get-PortOwner 25575)) { Stop-PortOwner 25575 'сервер не завершился сам' }
    Start-Sleep -Seconds 5
}

# --- содержимое склада и блоки мира ------------------------------------------

function Chest-Items([int]$x, [int]$y, [int]$z) {
    $out = Rcon "execute in minecraft:overworld positioned $x $y $z run data get block $x $y $z Items"
    if ($out -match 'Items:\s*\[(.*)\]') { return $matches[1] }
    return $out
}

# Общее количество предметов в сундуке: реальная добыча шахтёра, а не только её вид.
function Chest-Count([int]$x, [int]$y, [int]$z) {
    $out = Chest-Items $x $y $z
    $total = 0
    foreach ($hit in [regex]::Matches($out, 'Count:\s*(\d+)b')) { $total += [int]$hit.Groups[1].Value }
    return $total
}

# Кладёт настоящий предмет в настоящий сундук и проверяет, что он там лежит.
function Put-Item([int]$x, [int]$y, [int]$z, [int]$slot, [string]$item, [int]$count) {
    $answer = Rcon "item replace block $x $y $z container.$slot with $item $count"
    $check = Chest-Items $x $y $z
    $ok = $check -match [regex]::Escape($item)
    Write-Report ("  > {0} x{1} в сундук {2},{3},{4} => {5} | в сундуке: {6}" -f $item, $count, $x, $y, $z, $answer, $check)
    return $ok
}

# Опустошает сундук: в нём не остаётся ни одного предмета.
function Clear-Chest([int]$x, [int]$y, [int]$z) {
    $answer = Rcon "data remove block $x $y $z Items"
    Write-Report ("  > очищен сундук {0},{1},{2} => {3}" -f $x, $y, $z, $answer)
}

# Ответ сервера на условие `execute if` не доходит до RCON, поэтому проверка
# блока идёт через таблицу счёта: метка равна 1, условие ставит ей 0.
function Block-Is([int]$x, [int]$y, [int]$z, [string]$block) {
    Rcon 'scoreboard objectives add task31probe dummy' | Out-Null
    Rcon 'scoreboard players set #probe task31probe 1' | Out-Null
    Rcon ("execute if block {0} {1} {2} {3} run scoreboard players set #probe task31probe 0" -f `
            $x, $y, $z, $block) | Out-Null
    $out = Rcon 'scoreboard players get #probe task31probe'
    return ($out -match 'has 0')
}

# Лесной участок лесоруба: границы участка, порода саженца и норма запаса.
function Forest-Area([string]$world) {
    $text = (& py -3 (Join-Path $PSScriptRoot 'forest_area.py') (Join-Path $world 'data\kingdom_forests_v1.dat') 2>&1 | Out-String)
    $text = ($text -replace "`r?`n", ' ').Trim()
    $area = $null
    if ($text -match 'minX=(-?\d+) maxX=(-?\d+) minZ=(-?\d+) maxZ=(-?\d+) y=(-?\d+) sapling=(\S+) min=(\d+) max=(\d+)') {
        $area = @{ minX = [int]$matches[1]; maxX = [int]$matches[2]
                   minZ = [int]$matches[3]; maxZ = [int]$matches[4]
                   y = [int]$matches[5]; sapling = $matches[6]
                   min = [int]$matches[7]; max = [int]$matches[8] }
    }
    return @{ text = $text; area = $area }
}

# Считает саженцы породы на всём участке: место посадки выбирает сам работник,
# поэтому сетка «одна клетка на четыре блока» не видит его саженцы.
function Saplings-Count($area) {
    if ($null -eq $area) { return 0 }
    $out = & py -3 (Join-Path $PSScriptRoot 'count_saplings.py') '127.0.0.1' '25575' `
        $password $area.sapling $area.minX $area.maxX ($area.y + 1) $area.minZ $area.maxZ 2>&1 | Out-String
    $count = 0
    foreach ($line in ($out -split "`r?`n")) {
        if ($line -match '^COUNT (\d+)') { $count = [int]$matches[1] }
    }
    return $count
}

# Ставит мир в рабочее время и держит жителей поселения в зоне симуляции.
function Prepare-World([int]$x, [int]$y, [int]$z) {
    Write-Report ("[приёмка] точка возрождения: " + (Rcon "setworldspawn $x $y $z"))
    Write-Report ("[приёмка] дневной цикл: " + (Rcon 'gamerule doDaylightCycle false'))
    $day = Rcon 'time query daytime'
    Write-Report ("[приёмка] время до: $day")
    $current = 0
    if ($day -match 'day time is (\d+)') { $current = [int]$matches[1] }
    $target = 2000
    $delta = ($target - $current + 24000) % 24000
    if ($delta -gt 0) { Rcon "time add ticks $delta" | Out-Null }
    Write-Report ("[приёмка] время после: " + (Rcon 'time query daytime'))
}

# --- работники ---------------------------------------------------------------

# Список работников: номер, профессия, идентификатор и состояние.
function Workers {
    $rows = @{}
    $out = Rcon 'kingdom admin npc list'
    foreach ($hit in [regex]::Matches($out, 'NPC #(\d+) \| ([a-z]+) \|.*?\| uuid ([0-9a-f\-]{36}) \| ([^|]*)')) {
        $rows[[int]$hit.Groups[1].Value] = @{
            job = $hit.Groups[2].Value
            uuid = $hit.Groups[3].Value
            status = $hit.Groups[4].Value.Trim()
        }
    }
    return ,$rows
}

# Склады работника по его номеру: сырьё и продукция.
function Worker-Storages([int]$id) {
    $out = Rcon "knpc stock $id"
    $place = @{ raw = $null; finished = $null; text = $out }
    if ($out -match 'склад сырья: minecraft:overworld (-?\d+), (-?\d+), (-?\d+)') {
        $place.raw = @{ x = [int]$matches[1]; y = [int]$matches[2]; z = [int]$matches[3] }
    }
    if ($out -match 'склад продукции: minecraft:overworld (-?\d+), (-?\d+), (-?\d+)') {
        $place.finished = @{ x = [int]$matches[1]; y = [int]$matches[2]; z = [int]$matches[3] }
    }
    return ,$place
}

# Состояние работы работника из диагностики мира.
function Worker-Status([int]$id) {
    $out = Rcon "kingdom admin world diagnose $id"
    if ($out -match 'NPC #\d+: (.*?)(?: \(предупреждение\))? \|?$') { return $matches[1].Trim() }
    return $out
}

# Кладёт предмет в личную сумку жителя: его личное имущество.
# Команда item replace не работает с жителем MCA: его сумка пишется в NBT.
function Put-Personal([int]$id, [int]$slot, [string]$item, [int]$count) {
    $place = Rcon "knpc needs $id"
    if ($place -notmatch 'позиция: minecraft:overworld (-?\d+), (-?\d+), (-?\d+)') {
        Write-Report ("  > личное {0} x{1} жителю #{2} => позиция не найдена" -f $item, $count, $id)
        return $false
    }
    $x = [int]$matches[1]; $y = [int]$matches[2]; $z = [int]$matches[3]
    foreach ($kind in @('mca:female_villager', 'mca:male_villager', 'minecraft:villager')) {
        foreach ($try in @($slot) + (0..8 | Where-Object { $_ -ne $slot })) {
            $out = Rcon ("execute in minecraft:overworld positioned {0} {1} {2} run data modify entity @e[type={3},sort=nearest,limit=1,distance=..3] Inventory append value {{Slot:{4}b,id:'{5}',Count:{6}b}}" -f $x, $y, $z, $kind, $try, $item, $count)
            if ($out -notmatch 'No entity was found|Unknown option|Expected|ошибка|Error') {
                $check = Rcon ("execute in minecraft:overworld positioned {0} {1} {2} run data get entity @e[type={3},sort=nearest,limit=1,distance=..3] Inventory" -f $x, $y, $z, $kind)
                $inside = $check -match [regex]::Escape($item)
                Write-Report ("  > личное {0} x{1} жителю #{2} ({3},{4},{5}) слот {6} => {7} | в сумке: {8}" -f $item, $count, $id, $x, $y, $z, $try, $out, $check)
                if ($inside) { return $true }
            }
        }
    }
    Write-Report ("  > личное {0} x{1} жителю #{2} => не удалось положить в сумку" -f $item, $count, $id)
    return $false
}

# Содержимое личной сумки жителя: его личное имущество и его инструменты.
function Personal-Items([int]$id) {
    $place = Rcon "knpc needs $id"
    if ($place -notmatch 'позиция: minecraft:overworld (-?\d+), (-?\d+), (-?\d+)') { return '' }
    $x = [int]$matches[1]; $y = [int]$matches[2]; $z = [int]$matches[3]
    foreach ($kind in @('mca:female_villager', 'mca:male_villager', 'minecraft:villager')) {
        $out = Rcon ("execute in minecraft:overworld positioned {0} {1} {2} run data get entity @e[type={3},sort=nearest,limit=1,distance=..3] Inventory" -f $x, $y, $z, $kind)
        if ($out -notmatch 'No entity was found|Unknown option|Expected|ошибка|Error') { return $out }
    }
    return ''
}

# --- 1. остановка прошлого сервера -------------------------------------------

Stop-PortOwner 25575 'останавливаю прошлый тестовый сервер'

# --- 2. подмена мода ---------------------------------------------------------

$mods = Join-Path $ServerDir 'mods'
Get-ChildItem $mods -Filter 'kingdomnpc*.jar' -ErrorAction SilentlyContinue | ForEach-Object {
    if ($_.Name -notlike '*.bak*') {
        $backup = "$($_.FullName).bak-task31-$stamp"
        Rename-Item $_.FullName $backup
        Write-Report "[приёмка] старый мод отложен: $(Split-Path $backup -Leaf)"
    }
}
Copy-Item $JarPath (Join-Path $mods 'kingdomnpc-task31.jar') -Force
Write-Report "[приёмка] новый мод: $(Split-Path $JarPath -Leaf)"

# --- 3. копия мира владельца -------------------------------------------------

$target = Join-Path $ServerDir $AcceptName
if (Test-Path $target) {
    $stale = Join-Path $ServerDir "_stale-$AcceptName-$stamp"
    Write-Report "[приёмка] старое состояние площадки убираю в $stale"
    Move-Item $target $stale
}
Write-Report "[приёмка] копирую мир: $WorldSource -> $target"
Copy-Item $WorldSource $target -Recurse -Force
Get-ChildItem $target -Filter 'session.lock' -ErrorAction SilentlyContinue |
    ForEach-Object { try { [System.IO.File]::Delete($_.FullName) } catch { } }

    # Счётчики работы копии мира: срубленные деревья и смены шахтёра.
    # Их нужно прочитать до старта сервера: работник начинает работать сразу.
    $lumberDaysStart = 0
    $minerDaysStart = 0
    & py -3 (Join-Path $PSScriptRoot 'worker_workdays.py') (Join-Path $target 'data\kingdom_npc_v1.dat') 2>&1 |
        ForEach-Object {
            if ($_ -match 'job=lumberjack workdays=(\d+)') { $lumberDaysStart = [int]$matches[1] }
            if ($_ -match 'job=miner workdays=(\d+)') { $minerDaysStart = [int]$matches[1] }
        }
    Write-Report ("[приёмка] смены работы в копии мира: лесоруб {0}, шахтёр {1}" -f $lumberDaysStart, $minerDaysStart)

    # Лесной участок лесоруба: границы и порода саженца нужны до начала работы,
    # чтобы посчитать саженцы участка до и после посадки.
    $forestInfo = Forest-Area $target
    $forestArea = $forestInfo.area
    $forestText = $forestInfo.text
    Write-Report ("[приёмка] лесной участок: {0}" -f $forestText)

    # Рабочее время смены: 09:00 по времени Minecraft.
& py -3 (Join-Path $PSScriptRoot 'set_world_time.py') (Join-Path $target 'level.dat') 3000 | ForEach-Object {
    Write-Report "[приёмка] $_"
}

$content = Get-Content $properties -Raw
$content = [regex]::Replace($content, '(?m)^level-name=.*$', "level-name=$AcceptName")
# The residents of the settlement are twelve chunks away from the point of
# spawning: without a wide simulation area they never tick and never work.
$content = [regex]::Replace($content, '(?m)^simulation-distance=.*$', 'simulation-distance=12')
Set-Content -Path $properties -Value $content -Encoding ASCII -NoNewline
Write-Report "[приёмка] level-name=$AcceptName, simulation-distance=12"

# --- 4. запуск сервера -------------------------------------------------------

Write-Report "[приёмка] запускаю сервер, лог: $log"
$server = Start-AcceptServer $log
$ready = $server.Ready
Write-Report "[приёмка] сервер готов: $ready"

if (-not $ready) {
    Check 'сервер' $false 'сервер не поднялся, приёмка невозможна'
    Stop-AcceptServer $log
    Write-Report "[приёмка] отчёт: $report"
    exit 1
}

$lumber = 0
$miner = 0
$lumberStore = $null
$minerStore = $null
$axe = 'tfc:metal/axe/steel'
$beam = 'tfc:wood/support/acacia'
$bread = 'minecraft:bread'

try {
    Write-Report ''
    Write-Report ("[приёмка] время суток => {0}" -f (Rcon 'time set day'))

    # --- 5. работники мира ----------------------------------------------------
    $workers = Workers
    Write-Report ("[приёмка] работников в реестре: {0}" -f $workers.Count)
    foreach ($id in ($workers.Keys | Sort-Object)) {
        Write-Report ("  > NPC #{0} {1}: {2}" -f $id, $workers[$id].job, $workers[$id].status)
        if ($workers[$id].job -eq 'lumberjack') { $lumber = $id }
        if ($workers[$id].job -eq 'miner') { $miner = $id }
    }
    Check 'рабочие профессии в мире' ($lumber -gt 0 -and $miner -gt 0) `
        ("лесоруб #{0}, шахтёр #{1}" -f $lumber, $miner)
    if ($lumber -le 0 -or $miner -le 0) { throw 'в мире нет лесоруба и шахтёра' }

    $lumberStore = Worker-Storages $lumber
    $minerStore = Worker-Storages $miner
    Write-Report ("[приёмка] склады лесоруба: {0}" -f $lumberStore.text)
    Write-Report ("[приёмка] склады шахтёра: {0}" -f $minerStore.text)
    if ($null -eq $lumberStore.raw -or $null -eq $lumberStore.finished) { throw 'у лесоруба нет складов' }
    if ($null -eq $minerStore.raw -or $null -eq $minerStore.finished) { throw 'у шахтёра нет складов' }

    # Чанки складов, леса и шахты должны быть загружены.
    foreach ($point in @(
            @($lumberStore.raw.x, $lumberStore.raw.z),
            @($minerStore.raw.x, $minerStore.raw.z))) {
        Rcon ("forceload add {0} {1}" -f $point[0], $point[1]) | Out-Null
    }
    Prepare-World $lumberStore.raw.x $lumberStore.raw.y $lumberStore.raw.z
    # Поселение целиком: склад, лес и шахта должны тикать.
    $chunkX = [int]($lumberStore.raw.x / 16)
    $chunkZ = [int]($lumberStore.raw.z / 16)
    Rcon ("forceload add {0} {1} {2} {3}" -f ($chunkX - 4), ($chunkZ - 4), ($chunkX + 4), ($chunkZ + 4)) | Out-Null
    Start-Sleep -Seconds 15

    # Саженцы участка до работы лесоруба: посадка должна увеличить их число.
    $saplingsBefore = 0
    if ($null -ne $forestArea) {
        $saplingsBefore = Saplings-Count $forestArea
        Write-Report ("[приёмка] саженцев на участке до работы: {0}" -f $saplingsBefore)
    }

    # --- 6. №1 назначение склада ----------------------------------------------
    $lumberStatus = Worker-Status $lumber
    $minerStatus = Worker-Status $miner
    Write-Report ("[приёмка] лесоруб: {0}" -f $lumberStatus)
    Write-Report ("[приёмка] шахтёр: {0}" -f $minerStatus)
    $blocked = 'Нет доступа к назначенным складам|Склад предприятия не назначен|Нет прав доступа|Склад сырья предприятия не назначен|Нет пути к складу|Склад предприятия не загружен'
    $accessOk = ($lumberStatus -notmatch $blocked) `
        -and ($minerStatus -notmatch $blocked)
    Check '№1 назначение склада' $accessOk `
        ("лесоруб: {0} | шахтёр: {1}" -f $lumberStatus, $minerStatus)

    # --- 6а. §5 склад без материалов: работник называет настоящую причину ---
    Write-Report ''
    # И рабочий инструмент в руках работника снят: иначе работник продолжит
    # работу и не назовёт настоящую причину остановки. Снятый инструмент
    # предприятия возвращается на склад сырья, поэтому склад опустошается после
    # снятия, и операция повторяется: у работника не остаётся топора.
    for ($attempt = 1; $attempt -le 3; $attempt++) {
        Write-Report ("[приёмка] рабочий инструмент лесоруба снят: {0}" -f (Rcon "knpc tool $lumber clear"))
        Write-Report '[приёмка] опустошаю склад сырья лесоруба: топора на складе нет'
        Clear-Chest $lumberStore.raw.x $lumberStore.raw.y $lumberStore.raw.z
        Start-Sleep -Seconds 5
        $leftChest = Chest-Items $lumberStore.raw.x $lumberStore.raw.y $lumberStore.raw.z
        $leftBag = Personal-Items $lumber
        Write-Report ("  > после снятия: склад сырья: {0} | сумка: {1}" -f $leftChest, $leftBag)
        if ($leftChest -notmatch 'tfc:metal/axe' -and $leftBag -notmatch 'tfc:metal/axe') { break }
    }
    $starved = $false
    $lumberStatus = ''
    $starveDeadline = (Get-Date).AddSeconds(300)
    while ((Get-Date) -lt $starveDeadline) {
        Start-Sleep -Seconds 15
        $lumberStatus = Worker-Status $lumber
        Write-Report ("  > лесоруб без топора: {0}" -f $lumberStatus)
        if ($lumberStatus -match 'Нет подходящего топора|нет нужных материалов|нужен топор|Нет прав доступа|Склад предприятия') {
            $starved = $true
            break
        }
    }
    Check '№5a причина остановки названа' $starved ("состояние: {0}" -f $lumberStatus)

    # --- 6б. §6 пополнение склада: работник сам возобновляет работу ---------
    Write-Report ''
    Write-Report '[приёмка] пополняю склад сырья лесоруба настоящим топором'
    Put-Item $lumberStore.raw.x $lumberStore.raw.y $lumberStore.raw.z 0 $axe 1 | Out-Null
    # The beam goes into a free slot: the shovel of the enterprise is a real
    # tool of the miner and the setup of the test must not throw it away.
    Put-Item $minerStore.raw.x $minerStore.raw.y $minerStore.raw.z 20 $beam 32 | Out-Null
    # The tools of TFC wear out: the enterprise keeps a spare of every tool.
    Put-Item $minerStore.raw.x $minerStore.raw.y $minerStore.raw.z 6 'tfc:metal/shovel/bismuth_bronze' 1 | Out-Null
    Put-Item $minerStore.raw.x $minerStore.raw.y $minerStore.raw.z 7 'tfc:metal/pickaxe/bismuth_bronze' 1 | Out-Null
    # Настил, лестницы и ограда шахты: без них шахтёр не может копать дальше.
    # Доска в этой сборке складывается только по 32: настил нужен настоящий.
    Put-Item $minerStore.raw.x $minerStore.raw.y $minerStore.raw.z 23 'minecraft:oak_planks' 32 | Out-Null
    Put-Item $minerStore.raw.x $minerStore.raw.y $minerStore.raw.z 24 'minecraft:oak_planks' 32 | Out-Null
    Put-Item $minerStore.raw.x $minerStore.raw.y $minerStore.raw.z 25 'minecraft:oak_planks' 32 | Out-Null
    Put-Item $minerStore.raw.x $minerStore.raw.y $minerStore.raw.z 21 'minecraft:ladder' 32 | Out-Null
    Put-Item $minerStore.raw.x $minerStore.raw.y $minerStore.raw.z 22 'minecraft:oak_fence' 32 | Out-Null
    # Личное имущество жителя: еда не должна попасть на склад предприятия.
    Put-Personal $lumber 0 $bread 4 | Out-Null
    $resumed = $false
    $axeTaken = $false
    $resumeDeadline = (Get-Date).AddSeconds(300)
    while ((Get-Date) -lt $resumeDeadline) {
        Start-Sleep -Seconds 15
        $lumberStatus = Worker-Status $lumber
        $lumberItems = Chest-Items $lumberStore.raw.x $lumberStore.raw.y $lumberStore.raw.z
        Write-Report ("  > лесоруб после пополнения: {0} | склад сырья: {1}" -f $lumberStatus, $lumberItems)
        if ($lumberItems -notmatch [regex]::Escape($axe)) {
            # Топор ушёл со склада: работник сам взял его и продолжил работу.
            $axeTaken = $true
            $resumed = $true
            break
        }
        if ($lumberStatus -match 'Идёт за топором|Рубит|Идёт к дереву|Несёт древесину') {
            $resumed = $true
            break
        }
    }
    Check '№5b работа возобновилась после пополнения' $resumed ("состояние: {0}" -f $lumberStatus)

    # --- 7. живой прогон ------------------------------------------------------
    Write-Report ''
    Write-Report "[приёмка] даю миру пожить $LiveSeconds с"
    $deadline = (Get-Date).AddSeconds($LiveSeconds)
    $axeTaken = $false
    $lumberWood = $false
    $minerOre = $false
    $personalLeak = $false
    $lumberWork = $false
    $minerWork = $false
    $lumberDays = $lumberDaysStart
    $minerDays = $minerDaysStart
    while ((Get-Date) -lt $deadline) {
        Start-Sleep -Seconds 30
        $lumberStatus = Worker-Status $lumber
        $minerStatus = Worker-Status $miner
        $lumberItems = Chest-Items $lumberStore.raw.x $lumberStore.raw.y $lumberStore.raw.z
        $lumberDone = Chest-Items $lumberStore.finished.x $lumberStore.finished.y $lumberStore.finished.z
        $minerDone = Chest-Items $minerStore.finished.x $minerStore.finished.y $minerStore.finished.z
        $minerCount = Chest-Count $minerStore.finished.x $minerStore.finished.y $minerStore.finished.z
        Write-Report ("  > {0} | лесоруб: {1}" -f (Get-Date -Format 'HH:mm:ss'), $lumberStatus)
        Write-Report ("  > шахтёр: {0}" -f $minerStatus)
        Write-Report ("  > склад сырья лесоруба: {0}" -f $lumberItems)
        Write-Report ("  > склад продукции лесоруба: {0}" -f $lumberDone)
        Write-Report ("  > склад продукции шахтёра: {0}" -f $minerDone)
        $stock = Rcon "knpc stock $lumber"
        if ($stock -match 'workdays=(\d+)') { $lumberDays = [int]$matches[1] }
        $stock = Rcon "knpc stock $miner"
        if ($stock -match 'workdays=(\d+)') { $minerDays = [int]$matches[1] }
        Write-Report ("  > смены работы: лесоруб {0}, шахтёр {1}" -f $lumberDays, $minerDays)
        if ($lumberItems -notmatch [regex]::Escape($axe)) { $axeTaken = $true }
        if ($lumberDone -match 'tfc:wood/log/') { $lumberWood = $true }
        if ($minerDone -match 'tfc:') { $minerOre = $true }
        if ($lumberDone -match 'minecraft:bread') { $personalLeak = $true }
        if ($lumberStatus -match 'Рубит|Срублено|топор|Топор') { $lumberWork = $true }
        if ($minerStatus -match 'Добывает|балк|креплен') { $minerWork = $true }
        $lumberTrees = $lumberDays - $lumberDaysStart
        if ($lumberTrees -ge 1) { $lumberWork = $true }
        Write-Report ("  > срублено деревьев: {0}" -f $lumberTrees)
        if ($axeTaken -and $lumberWood -and $minerOre -and $minerCount -gt 64 `
            -and $lumberTrees -ge 2 -and -not $personalLeak) { break }
    }

    Check '№2 получение инструментов' $axeTaken `
        ("топор {0} взят лесорубом со склада сырья" -f $axe)
    $minerShifts = $minerDays - $minerDaysStart
    $minerCount = Chest-Count $minerStore.finished.x $minerStore.finished.y $minerStore.finished.z
    Check '№3 работа шахтёра' ($minerWork -and $minerOre -and $minerCount -gt 64) `
        ("состояние: {0} | продукция шахтёра: {1} | сдано единиц: {2}" -f $minerStatus, $minerDone, $minerCount)
    $lumberTrees = $lumberDays - $lumberDaysStart
    Check '№4 работа лесоруба' ($lumberWork -and $lumberWood -and $lumberTrees -ge 2) `
        ("состояние: {0} | продукция лесоруба: {1} | срублено деревьев: {2}" -f $lumberStatus, $lumberDone, $lumberTrees)
    Check '№6 личное имущество' (-not $personalLeak) `
        ("хлеб в складе продукции: {0}" -f $personalLeak)

    # --- 8б. §4.5 посадка саженцев -------------------------------------------
    Write-Report ''
    Write-Report "[приёмка] проверяю посадку саженцев лесорубом"
    if ($null -ne $forestArea) {
        $minX = $forestArea.minX; $maxX = $forestArea.maxX
        $minZ = $forestArea.minZ; $maxZ = $forestArea.maxZ
        $areaY = $forestArea.y; $sapling = $forestArea.sapling
        $maxLogs = $forestArea.max
        $kind = $sapling.Substring('tfc:wood/sapling/'.Length)
        $log = 'tfc:wood/log/' + $kind
        # Норма запаса достигнута: лесоруб перестаёт рубить и сажает саженцы.
        # Бревно TFC складывается только по 16: норма запаса набирается по слотам.
        $perSlot = 16
        for ($s = 0; $s -lt 27; $s++) {
            $count = [int][Math]::Min($perSlot, $maxLogs - $s * $perSlot)
            if ($count -le 0) { break }
            Put-Item $lumberStore.finished.x $lumberStore.finished.y $lumberStore.finished.z $s $log $count | Out-Null
        }
        Put-Item $lumberStore.raw.x $lumberStore.raw.y $lumberStore.raw.z 8 $sapling 8 | Out-Null
        # Лесоруб должен быть без древесины в руках, иначе он упрётся в
        # полный склад и никогда не возьмёт саженец.
        $emptyDeadline = (Get-Date).AddSeconds(240)
        while ((Get-Date) -lt $emptyDeadline) {
            $statusText = Worker-Status $lumber
            Write-Report ("  > лесоруб перед нормой запаса: {0}" -f $statusText)
            if ($statusText -match 'Идёт к дереву|Рубит дерево|Идёт за топором') { break }
            Start-Sleep -Seconds 10
        }
        $planted = $false
        $saplingsNow = $saplingsBefore
        $plantDeadline = (Get-Date).AddSeconds(360)
        while ((Get-Date) -lt $plantDeadline) {
            Start-Sleep -Seconds 20
            $statusText = Worker-Status $lumber
            # Саженцы считаются на всём участке: работник сам выбирает место посадки.
            $saplingsNow = Saplings-Count $forestArea
            Write-Report ("  > саженцев на участке: {0} (до работы: {1}) | лесоруб: {2}" -f $saplingsNow, $saplingsBefore, $statusText)
            if ($saplingsNow -gt $saplingsBefore) { $planted = $true; break }
            if ($statusText -match 'Посажен саженец') { $planted = $true; break }
        }
        Check '№4b посадка саженцев' $planted ("саженцев {0} на участке: было {1}, стало {2}" -f $sapling, $saplingsBefore, $saplingsNow)
    } else {
        Check '№4b посадка саженцев' $false ("данные участка не прочитаны")
    }

    # --- 9. №7 перезапуск мира -----------------------------------------------
    Write-Report ''
    Write-Report "[приёмка] перезапускаю мир"
    Stop-AcceptServer $log
    $restartLog = Join-Path $ServerDir "task31-warehouse-$stamp-restart.out.log"
    $server = Start-AcceptServer $restartLog
    $ready = $server.Ready
    Check 'перезапуск сервера' $ready ("сервер поднялся: {0}" -f $ready)
    if ($ready) {
        Start-Sleep -Seconds 30
        $after = Worker-Storages $lumber
        Write-Report ("[приёмка] склады лесоруба после перезапуска: {0}" -f $after.text)
        $kept = ($null -ne $after.raw) -and ($null -ne $after.finished) `
            -and ($after.raw.x -eq $lumberStore.raw.x) -and ($after.raw.z -eq $lumberStore.raw.z) `
            -and ($after.finished.x -eq $lumberStore.finished.x) -and ($after.finished.z -eq $lumberStore.finished.z)
        Check '№7 привязки сохранены после перезапуска' $kept ("склады: {0}" -f $after.text)
        $statusAfter = Worker-Status $lumber
        Write-Report ("[приёмка] лесоруб после перезапуска: {0}" -f $statusAfter)
        $works = $statusAfter -notmatch $blocked
        Check '№7 работа продолжается после перезапуска' $works ("состояние: {0}" -f $statusAfter)
    }
} catch {
    Check 'приёмка без исключений' $false ("{0} | {1}" -f $_.Exception.Message, $_.InvocationInfo.PositionMessage)
} finally {
    Stop-AcceptServer $log
}

Write-Report ''
if ($failures.Count -eq 0) {
    Write-Report "[приёмка] ИТОГ: все проверки пройдены"
} else {
    Write-Report ("[приёмка] ИТОГ: ошибок {0}: {1}" -f $failures.Count, ($failures -join '; '))
}
Write-Report "[приёмка] отчёт: $report"
if ($failures.Count -eq 0) { exit 0 } else { exit 1 }
