# Игровая приёмка задания №20, часть вторая: четыре предприятия и пять профессий.
#
#   powershell -NoProfile -ExecutionPolicy Bypass -File acceptance_task20_professions.ps1 `
#     -JarPath <путь к новому jar> -WorldSource <папка мира>
#
# Скрипт поднимает мост Kingdom Engine и сервер на копии мира владельца,
# строит четыре настоящих предприятия (кузница, курьерская служба, таверна,
# гостиница) с настоящими складами, нанимает в них жителей и проверяет
# физическую работу пяти профессий: плавильщика, купца, кладовщика,
# трактирщика и стражника. Прежние профессии жителей возвращаются владельцу.
param(
    [Parameter(Mandatory = $true)][string]$JarPath,
    [Parameter(Mandatory = $true)][string]$WorldSource,
    [string]$ServerDir = 'D:\ProjectKingdom\server-test',
    [string]$AcceptName = 'kingdom-npc-20-accept',
    [int]$WaitSeconds = 900,
    [int]$LiveSeconds = 600,
    [string]$EngineExe = 'D:\RustToolchain\target-npc\debug\kingdom-engine.exe',
    [string]$Owner = 'd1f42849-31cb-394d-ac9a-c8812fa92016'
)

$ErrorActionPreference = 'Stop'
$stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
$log = Join-Path $ServerDir "task20-prof-$stamp.out.log"
$report = Join-Path $ServerDir "task20-prof-$stamp.report.txt"
$engineLog = Join-Path $ServerDir "task20-prof-engine-$stamp.out.log"
$rcon = 'C:\Users\USER\ProjectKingdom-MiniMax\build-worktrees\kingdom-npc-complete\validation\rcon_client.py'
$engineToml = Join-Path $ServerDir 'kingdom-engine.toml'
$engineProps = Join-Path $ServerDir 'config\kingdom-engine.properties'

function Write-Report([string]$text) {
    Write-Host $text
    Add-Content -Path $report -Value $text -Encoding UTF8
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

function Rcon([string]$command) {
    $answer = ''
    for ($attempt = 1; $attempt -le 4; $attempt++) {
        try {
            $answer = & py -3 $rcon '127.0.0.1' '25575' 'kingdom-local-test' $command 2>&1 | Out-String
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

# --- 1. остановка прошлого сервера -------------------------------------------

Stop-PortOwner 25575 'останавливаю прошлый тестовый сервер'
foreach ($item in (Get-Process kingdom-engine -ErrorAction SilentlyContinue)) {
    Write-Report "[приёмка] останавливаю движок, pid $($item.Id)"
    Stop-Process -Id $item.Id -Force -ErrorAction SilentlyContinue
}

# --- 2. подмена мода ---------------------------------------------------------

$mods = Join-Path $ServerDir 'mods'
Get-ChildItem $mods -Filter 'kingdomnpc*.jar' -ErrorAction SilentlyContinue | ForEach-Object {
    if ($_.Name -notlike '*.bak*') {
        $backup = "$($_.FullName).bak-prof-$stamp"
        Rename-Item $_.FullName $backup
        Write-Report "[приёмка] старый мод отложен: $(Split-Path $backup -Leaf)"
    }
}
Copy-Item $JarPath (Join-Path $mods 'kingdomnpc-task20.jar') -Force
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

# --- 7. помощники приёмки ----------------------------------------------------

function Chest-Items([int]$x, [int]$y, [int]$z) {
    $out = Rcon "execute in minecraft:overworld positioned $x $y $z run data get block $x $y $z Items"
    if ($out -match 'Items:\s*\[(.*)\]') { return $matches[1] }
    return $out
}

function Block-Data([int]$x, [int]$y, [int]$z) {
    $out = Rcon "execute in minecraft:overworld positioned $x $y $z run data get block $x $y $z"
    return ($out -replace '.*block data: ', '')
}

function Block-Field([int]$x, [int]$y, [int]$z, [string]$path) {
    $out = Rcon "execute in minecraft:overworld positioned $x $y $z run data get block $x $y $z $path"
    return ($out -replace '.*block data: ', '' -replace 'has no element', 'нет элемента')
}

# Кладёт настоящий предмет в настоящий сундук и проверяет, что он там лежит.
function Put-Item([int]$x, [int]$y, [int]$z, [int]$slot, [string]$item, [int]$count) {
    $answer = Rcon "item replace block $x $y $z container.$slot with $item $count"
    $check = Chest-Items $x $y $z
    $ok = $check -match [regex]::Escape($item)
    Write-Report ("  > {0} x{1} в сундук {2},{3},{4} => {5} | в сундуке: {6}" -f $item, $count, $x, $y, $z, $answer, $check)
    return $ok
}

# Переносит жителя к двери таверны: ищется тот самый житель, а не ближайший
# случайный MCA-житель (иначе под дверь попадает стражник).
function Move-Resident([int]$id, [int]$tx, [int]$tz) {
    $needs = Rcon "knpc needs $id"
    if ($needs -notmatch 'позиция:\s*(\S+)\s+(-?\d+),\s*(-?\d+),\s*(-?\d+)') { return "#$id позиция неизвестна: $needs" }
    $gx = [int]$matches[2]; $gy = [int]$matches[3]; $gz = [int]$matches[4]
    foreach ($kind in @('mca:male_villager', 'mca:female_villager')) {
        $answer = Rcon ("execute in minecraft:overworld positioned {0} {1} {2} run tp @e[type={3},sort=nearest,limit=1,distance=..3] {4} 95 {5}" -f $gx, $gy, $gz, $kind, $tx, $tz)
        if ($answer -match 'Teleported') { return "#$id => $answer" }
    }
    return "#$id не перенесён: $needs"
}

# Настоящая сумка жителя: личный инвентарь его сущности MCA.
function Resident-Bag([int]$id) {
    $needs = Rcon "knpc needs $id"
    if ($needs -notmatch 'позиция:\s*(\S+)\s+(-?\d+),\s*(-?\d+),\s*(-?\d+)') { return "#$id позиция неизвестна" }
    $gx = [int]$matches[2]; $gy = [int]$matches[3]; $gz = [int]$matches[4]
    foreach ($kind in @('mca:male_villager', 'mca:female_villager')) {
        $out = Rcon ("execute in minecraft:overworld positioned {0} {1} {2} run data get entity @e[type={3},sort=nearest,limit=1,distance=..3] Inventory" -f $gx, $gy, $gz, $kind)
        if ($out -notmatch 'No entity found') { return "#$id => $out" }
    }
    return "#$id сумка не прочитана"
}

if ($ready) {

    # --- день: без игроков мир замирает в ночи, жители спят ---------------
    Write-Report ""
    Write-Report ("[приёмка] время суток => {0}" -f (Rcon 'time set day'))
    Write-Report ("[приёмка] время суток => {0}" -f (Rcon 'time query daytime'))

    # --- состояние до приёмки ---
    $before = Rcon 'kingdom admin npc list'
    Write-Report ""
    Write-Report "[приёмка] жители до приёмки:"
    Write-Report ("  > {0}" -f $before)
    $oldWork = @{}
    foreach ($hit in [regex]::Matches($before, 'NPC #(\d+) \| (\S+) \|.*?предприятие ([0-9a-f\-]{36})')) {
        $oldWork[[int]$hit.Groups[1].Value] = @{
            job = $hit.Groups[2].Value
            firm = $hit.Groups[3].Value
        }
    }
    Write-Report ("[приёмка] запомнены прежние места работы: {0} жителей" -f $oldWork.Count)

    # --- гость таверны ---
    Write-Report ""
    Write-Report ("  > освобождаю жителя #6 как гостя таверны => {0}" -f (Rcon 'knpc fire 6'))
    $guestDimension = 'minecraft:overworld'
    $gx = 3490; $gy = 95; $gz = -1980
    $needs = Rcon 'knpc needs 6'
    Write-Report ("  > положение гостя => {0}" -f $needs)
    if ($needs -match 'позиция:\s*(\S+)\s+(-?\d+),\s*(-?\d+),\s*(-?\d+)') {
        $guestDimension = $matches[1]
        $gx = [int]$matches[2]; $gy = [int]$matches[3]; $gz = [int]$matches[4]
    }
    Write-Report "[приёмка] гость таверны: $guestDimension $gx $gy $gz"

    # --- площадка предприятий ---
    $ox = $gx - 13; $oz = $gz - 8
    Write-Report ""
    Write-Report "[приёмка] площадка предприятий: $ox, 95, $oz"
    Write-Report ("  > пол площадки => {0}" -f (Rcon "fill $ox 94 $oz $($ox + 9) 94 $($oz + 5) minecraft:stone replace minecraft:air"))
    Write-Report ("  > расчистка объёма => {0}" -f (Rcon "fill $ox 95 $oz $($ox + 9) 97 $($oz + 5) minecraft:air"))
    Write-Report ("  > чанки площадки под нагрузкой => {0}" -f (Rcon "forceload add $($ox - 16) $($oz - 16) $($ox + 32) $($oz + 32)"))

    # --- четыре предприятия ---
    Write-Report ""
    Write-Report "[приёмка] создаю четыре настоящих предприятия:"
    $firms = @{}
    foreach ($core in @(
            @{ kind = 'smithy'; x = $ox + 0; z = $oz + 0 },
            @{ kind = 'courier'; x = $ox + 5; z = $oz + 0 },
            @{ kind = 'tavern'; x = $ox + 0; z = $oz + 4 },
            @{ kind = 'hotel'; x = $ox + 5; z = $oz + 4 })) {
        $answer = Rcon ("kingdom admin enterprise found {0} {1} 95 {2} {3}" -f $core.kind, $core.x, $core.z, $Owner)
        Write-Report ("  > {0} => {1}" -f $core.kind, $answer)
        if ($answer -match '\(([a-z]+)\): ([0-9a-f\-]{36})') {
            $firms[$core.kind] = @{ id = $matches[2]; x = $core.x; z = $core.z }
        }
    }
    if ($firms.Count -lt 4) {
        Write-Report "[приёмка] ОШИБКА: создано предприятий: $($firms.Count) — приёмка невозможна"
    } else {

        # --- склады ---
        Write-Report ""
        Write-Report "[приёмка] ставлю настоящие склады:"
        $chests = @{}
        foreach ($kind in @('smithy', 'courier', 'tavern', 'hotel')) {
            $firm = $firms[$kind]
            $rawX = $firm.x + 2; $rawZ = $firm.z
            $doneX = $firm.x + 3; $doneZ = $firm.z
            Rcon "setblock $rawX 95 $rawZ minecraft:chest" | Out-Null
            Rcon "setblock $doneX 95 $doneZ minecraft:chest" | Out-Null
            Write-Report ("  > склад сырья {0} => {1}" -f $kind, (Rcon ("kingdom admin enterprise storage {0} raw {1} 95 {2}" -f $firm.id, $rawX, $rawZ)))
            Write-Report ("  > склад продукции {0} => {1}" -f $kind, (Rcon ("kingdom admin enterprise storage {0} finished {1} 95 {2}" -f $firm.id, $doneX, $doneZ)))
            $chests[$kind] = @{ raw = @($rawX, $rawZ); done = @($doneX, $doneZ) }
        }

        # --- настоящая домна TFC для плавильщика ---
        $furnaceX = $firms['smithy'].x + 1; $furnaceZ = $firms['smithy'].z + 2
        Write-Report ""
        Write-Report ("[приёмка] ставлю настоящую домну TFC => {0}" -f (Rcon "setblock $furnaceX 95 $furnaceZ tfc:blast_furnace"))

        # --- рынок рядом со стойкой курьерской службы ---
        $marketX = $firms['courier'].x; $marketZ = $firms['courier'].z + 1
        $goodsX = $marketX - 2; $cashX = $marketX - 1
        $marketAnswer = Rcon ("kingdom admin market found {0} 95 {1} {2} 1" -f $marketX, $marketZ, $Owner)
        Write-Report ""
        Write-Report ("[приёмка] рынок => {0}" -f $marketAnswer)
        $marketId = $null
        if ($marketAnswer -match '([0-9a-f\-]{36})') { $marketId = $matches[1] }
        if ($null -ne $marketId) {
            Rcon "setblock $goodsX 95 $marketZ minecraft:chest" | Out-Null
            Rcon "setblock $cashX 95 $marketZ minecraft:chest" | Out-Null
            Write-Report ("  > склад товаров рынка => {0}" -f (Rcon ("kingdom admin market bind {0} goods {1} 95 {2}" -f $marketId, $goodsX, $marketZ)))
            Write-Report ("  > касса рынка => {0}" -f (Rcon ("kingdom admin market bind {0} cashbox {1} 95 {2}" -f $marketId, $cashX, $marketZ)))
            Put-Item $goodsX 95 $marketZ 0 'minecraft:apple' 8 | Out-Null
            Write-Report ("  > выставление товара => {0}" -f (Rcon ("kingdom admin market list {0} minecraft:apple 8" -f $marketId)))
        }

        # --- настоящие товары и сырьё ---
        Write-Report ""
        Write-Report "[приёмка] кладу настоящие товары в склады:"
        $smithyRaw = $chests['smithy'].raw
        Put-Item $smithyRaw[0] 95 $smithyRaw[1] 0 'tfc:metal/tuyere/wrought_iron' 1 | Out-Null
        Put-Item $smithyRaw[0] 95 $smithyRaw[1] 1 'tfc:ore/normal_hematite' 2 | Out-Null
        Put-Item $smithyRaw[0] 95 $smithyRaw[1] 2 'tfc:powder/flux' 2 | Out-Null
        Put-Item $smithyRaw[0] 95 $smithyRaw[1] 3 'minecraft:charcoal' 8 | Out-Null
        Put-Item $smithyRaw[0] 95 $smithyRaw[1] 4 'tfc:ceramic/ingot_mold' 1 | Out-Null
        $courierRaw = $chests['courier'].raw
        Put-Item $courierRaw[0] 95 $courierRaw[1] 0 'minecraft:bread' 8 | Out-Null
        $tavernRaw = $chests['tavern'].raw
        Put-Item $tavernRaw[0] 95 $tavernRaw[1] 0 'minecraft:bread' 8 | Out-Null

        # --- касса и ставки ---
        Write-Report ""
        Write-Report "[приёмка] кладу настоящие монеты в кассы предприятий и ставлю ставки:"
        foreach ($kind in @('smithy', 'courier', 'tavern', 'hotel')) {
            Write-Report ("  > касса {0} => {1}" -f $kind, (Rcon ("kingdom admin enterprise fund {0} 500" -f $firms[$kind].id)))
        }

        # --- найм пяти жителей ---
        $roles = @(
            @{ id = 1; job = 'smelter';   kind = 'smithy' },
            @{ id = 2; job = 'merchant';  kind = 'courier' },
            @{ id = 3; job = 'warehouse'; kind = 'courier' },
            @{ id = 4; job = 'innkeeper'; kind = 'tavern' },
            @{ id = 5; job = 'guard';     kind = 'hotel' }
        )
        Write-Report ""
        Write-Report "[приёмка] нанимаю пятерых жителей на новые профессии:"
        foreach ($role in $roles) {
            Write-Report ("  > ставка #{0} => {1}" -f $role.id, (Rcon ("knpc wage {0} 240" -f $role.id)))
            Write-Report ("  > житель #{0} => {1} => {2}" -f $role.id, $role.job,
                (Rcon ("kingdom admin npc work {0} {1} {2}" -f $role.id, $firms[$role.kind].id, $role.job)))
        }
        Write-Report ("  > домна плавильщика => {0}" -f (Block-Data $furnaceX 95 $furnaceZ))

        # --- рабочее окно: MCA-жители работают по своему расписанию ---
        Write-Report ""
        Write-Report "[приёмка] подбираю рабочее окно дня:"
        foreach ($slot in @('day', 'noon')) {
            Rcon "time set $slot" | Out-Null
            Start-Sleep -Seconds 8
            $ready = 0
            foreach ($role in $roles) {
                $answer = Rcon ("kingdom admin world diagnose {0}" -f $role.id)
                if ($answer -match 'готова к работе') { $ready++ }
                else { Write-Report ("  > #{0} ({1}) => {2}" -f $role.id, $role.job, $answer) }
            }
            Write-Report ("[приёмка] окно «{0}»: готовы {1} из {2}" -f $slot, $ready, $roles.Count)
            if ($ready -eq $roles.Count) { break }
        }

        # --- настоящий нападавший у гостиницы ---
        Write-Report ""
        Write-Report "[приёмка] подставляю настоящего нападавшего стражнику:"
        $hotel = $firms['hotel']
        # Паук живучий, без своего ИИ и без исчезновения: он стоит на
        # расчищенной площадке рядом с гостиницей, и видно настоящий урон
        # стражника по его здоровью.
        $spiderX = $hotel.x + 2; $spiderZ = $hotel.z
        Write-Report ("  > паук у гостиницы => {0}" -f (Rcon ("execute in minecraft:overworld positioned {0} 95 {1} run summon minecraft:spider {2} 95 {3} {{Tags:['kingdom_guard_test'],PersistenceRequired:1b,NoAI:1b,Health:100000.0f,Attributes:[{{id:'minecraft:generic.max_health',amount:100000.0,operation:0}}]}}" -f $hotel.x, $hotel.z, $spiderX, $spiderZ)))
        Start-Sleep -Seconds 15
        Write-Report ("  > паук после подстановки => {0}" -f (Rcon ("execute in minecraft:overworld positioned {0} 95 {1} run data get entity @e[type=minecraft:spider,tag=kingdom_guard_test,limit=1] Health" -f $hotel.x, $hotel.z)))
        foreach ($role in $roles) {
            Write-Report ("  > опыт до: #{0} ({1}) => {2}" -f $role.id, $role.job, (Rcon ("knpc stock {0}" -f $role.id)))
        }

        # --- гость у двери таверны ---
        # Кандидаты в постояльцы: свободные жители без договора.
        $guestX = $firms['tavern'].x + 1; $guestZ = $firms['tavern'].z - 1
        foreach ($candidate in @(6, 7, 8)) {
            Write-Report ("  > гость #{0} у таверны => {1}" -f $candidate, (Move-Resident $candidate $guestX $guestZ))
        }
        # Гость сегодня ещё не ел: иначе его накормит муниципальная столовая
        # раньше, чем трактирщик подаст ему настоящую порцию из кладовой.
        Write-Report ("  > сброс учёта трапезы гостя => {0}" -f (Rcon 'kingdom admin npc meal 6 reset'))

        # --- наблюдение ---
        Write-Report ""
        Write-Report "[приёмка] даю миру пожить $LiveSeconds с"
        $deadline = (Get-Date).AddSeconds($LiveSeconds)
        while ((Get-Date) -lt $deadline) {
            Start-Sleep -Seconds 60
            # Гость ждёт у двери таверны: он должен оставаться гостем таверны.
            foreach ($candidate in @(6, 7, 8)) {
                Move-Resident $candidate $guestX $guestZ | Out-Null
            }
            Write-Report ("  > {0} | домна => {1}" -f (Get-Date -Format 'HH:mm:ss'), (Block-Data $furnaceX 95 $furnaceZ))
            Write-Report ("  > склад сырья кузницы => {0}" -f (Chest-Items $chests['smithy'].raw[0] 95 $chests['smithy'].raw[1]))
            Write-Report ("  > склад продукции кузницы => {0}" -f (Chest-Items $chests['smithy'].done[0] 95 $chests['smithy'].done[1]))
            Write-Report ("  > склад сырья курьерской => {0}" -f (Chest-Items $chests['courier'].raw[0] 95 $chests['courier'].raw[1]))
            Write-Report ("  > склад продукции курьерской => {0}" -f (Chest-Items $chests['courier'].done[0] 95 $chests['courier'].done[1]))
            $pantry = Chest-Items $chests['tavern'].raw[0] 95 $chests['tavern'].raw[1]
            Write-Report ("  > кладовая таверны => {0}" -f $pantry)
            # Пока порция не выдана, гостю возвращают право на трапезу:
            # трактирщик подаёт гостю порцию только раз в день.
            if ($pantry -match 'minecraft:bread", Count: 8b') {
                Rcon 'kingdom admin npc meal 6 reset' | Out-Null
            }
            if ($null -ne $marketId) {
                Write-Report ("  > склад товаров рынка => {0}" -f (Chest-Items $goodsX 95 $marketZ))
                Write-Report ("  > касса рынка => {0}" -f (Chest-Items $cashX 95 $marketZ))
            }
            Write-Report ("  > гость таверны => {0}" -f (Rcon 'knpc needs 6'))
            foreach ($candidate in @(6, 7, 8)) {
                Write-Report ("  > сумка #{0} => {1}" -f $candidate, (Resident-Bag $candidate))
            }
            Write-Report ("  > паук => {0}" -f (Rcon ("execute in minecraft:overworld positioned {0} 95 {1} run data get entity @e[type=minecraft:spider,tag=kingdom_guard_test,limit=1] Health" -f $hotel.x, $hotel.z)))
            Write-Report ("  > вещи у домны => {0}" -f (Rcon ("execute in minecraft:overworld positioned {0} 95 {1} run execute as @e[type=minecraft:item,distance=..6] run data get entity @s Item" -f $furnaceX, $furnaceZ)))
            foreach ($role in $roles) {
                Write-Report ("  > #{0} ({1}) => {2}" -f $role.id, $role.job, (Rcon ("kingdom admin world diagnose {0}" -f $role.id)))
            }
        }

        # --- итоговые доказательства ---
        Write-Report ""
        Write-Report "[приёмка] доказательства работы пяти профессий:"
        Write-Report ("  > домна плавильщика => {0}" -f (Block-Data $furnaceX 95 $furnaceZ))
        Write-Report ("  > домна: воздуховод => {0}" -f (Block-Field $furnaceX 95 $furnaceZ 'inventory'))
        Write-Report ("  > домна: руда => {0}" -f (Block-Field $furnaceX 95 $furnaceZ 'inputStacks'))
        Write-Report ("  > домна: флюс => {0}" -f (Block-Field $furnaceX 95 $furnaceZ 'catalystStacks'))
        Write-Report ("  > домна: уголь => {0}" -f (Block-Field $furnaceX 95 $furnaceZ 'fuelStacks'))
        Write-Report ("  > домна: температура => {0}" -f (Block-Field $furnaceX 95 $furnaceZ 'temperature'))
        Write-Report ("  > домна: воздух => {0}" -f (Block-Field $furnaceX 95 $furnaceZ 'airTicks'))
        Write-Report ("  > домна горит => {0}" -f (Rcon "execute if block $furnaceX 95 $furnaceZ tfc:blast_furnace[lit=true] run say DOMNA_GORIT"))
        Write-Report ("  > склад сырья кузницы => {0}" -f (Chest-Items $chests['smithy'].raw[0] 95 $chests['smithy'].raw[1]))
        Write-Report ("  > склад продукции кузницы => {0}" -f (Chest-Items $chests['smithy'].done[0] 95 $chests['smithy'].done[1]))
        Write-Report ("  > склад сырья курьерской => {0}" -f (Chest-Items $chests['courier'].raw[0] 95 $chests['courier'].raw[1]))
        Write-Report ("  > склад продукции курьерской => {0}" -f (Chest-Items $chests['courier'].done[0] 95 $chests['courier'].done[1]))
        Write-Report ("  > кладовая таверны => {0}" -f (Chest-Items $chests['tavern'].raw[0] 95 $chests['tavern'].raw[1]))
        if ($null -ne $marketId) {
            Write-Report ("  > склад товаров рынка => {0}" -f (Chest-Items $goodsX 95 $marketZ))
            Write-Report ("  > касса рынка => {0}" -f (Chest-Items $cashX 95 $marketZ))
        }
        foreach ($role in $roles) {
            Write-Report ("  > #{0} ({1}) => {2}" -f $role.id, $role.job, (Rcon ("kingdom admin world diagnose {0}" -f $role.id)))
            Write-Report ("  > #{0} кошелёк => {1}" -f $role.id, (Rcon ("knpc stock {0}" -f $role.id)))
        }
        Write-Report ("  > гость таверны => {0}" -f (Rcon 'knpc needs 6'))
        foreach ($candidate in @(6, 7, 8)) {
            Write-Report ("  > сумка #{0} => {1}" -f $candidate, (Resident-Bag $candidate))
        }
        Write-Report ("  > паук => {0}" -f (Rcon ("execute in minecraft:overworld positioned {0} 95 {1} run data get entity @e[type=minecraft:spider,tag=kingdom_guard_test,limit=1] Health" -f $hotel.x, $hotel.z)))
        foreach ($role in $roles) {
            Write-Report ("  > опыт после: #{0} ({1}) => {2}" -f $role.id, $role.job, (Rcon ("knpc stock {0}" -f $role.id)))
        }
        Write-Report ("  > вещи у домны => {0}" -f (Rcon ("execute in minecraft:overworld positioned {0} 95 {1} run execute as @e[type=minecraft:item,distance=..6] run data get entity @s Item" -f $furnaceX, $furnaceZ)))
        Write-Report ("  > предприятия => {0}" -f (Rcon 'kingdom admin enterprise list'))
        Write-Report ("  > мост => {0}" -f (Rcon 'engine status'))

        # --- возвращение прежних профессий ---
        Write-Report ""
        Write-Report "[приёмка] возвращаю прежние профессии жителей:"
        foreach ($role in $roles) {
            if ($oldWork.ContainsKey($role.id)) {
                Write-Report ("  > житель #{0} => {1} => {2}" -f $role.id, $oldWork[$role.id].job,
                    (Rcon ("kingdom admin npc work {0} {1} {2}" -f $role.id, $oldWork[$role.id].firm, $oldWork[$role.id].job)))
            }
        }
        if ($oldWork.ContainsKey(6)) {
            Write-Report ("  > житель #6 => {0} => {1}" -f $oldWork[6].job,
                (Rcon ("kingdom admin npc work 6 {0} {1}" -f $oldWork[6].firm, $oldWork[6].job)))
        }
        Write-Report ("  > итог: {0}" -f (Rcon 'kingdom admin npc list'))
    }
}

# --- 8. остановка сервера и движка -------------------------------------------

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

# --- 9. итог по логу ---------------------------------------------------------

Write-Report ""
Write-Report "[приёмка] ключевые строки лога сервера:"
if (Test-Path $log) {
    Select-String -Path $log -Pattern 'Done \(|Stopping server|ERROR|Exception' -ErrorAction SilentlyContinue |
        Select-Object -Last 8 | ForEach-Object { Write-Report ("  " + $_.Line.Trim()) }
}
Write-Report "[приёмка] лог: $log"
Write-Report "[приёмка] лог движка: $engineLog"
Write-Report "[приёмка] отчёт: $report"
