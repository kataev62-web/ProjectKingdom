# Игровая приёмка задания №27: полный цикл жизни одного NPC.
#
#   powershell -NoProfile -ExecutionPolicy Bypass -File acceptance_task27_life.ps1 `
#     -JarPath <путь к новому jar> -WorldSource <папка мира>
#
# Скрипт поднимает мост Kingdom Engine и сервер на копии мира владельца,
# строит настоящее предприятие с двумя складами и настоящей кассой, рядом
# ставит настоящий торговый сундук с едой и настоящий дом с кроватью,
# личным сундуком и арендой. После этого один MCA-житель живёт сам:
# находит дом, платит аренду реальными монетами, работает на смене,
# получает реальную зарплату, покупает настоящую еду на рынке, ест её,
# возвращается домой, спит и выходит на следующую смену.
param(
    [Parameter(Mandatory = $true)][string]$JarPath,
    [Parameter(Mandatory = $true)][string]$WorldSource,
    [string]$ServerDir = 'D:\ProjectKingdom\server-test',
    [string]$AcceptName = 'kingdom-npc-27-accept',
    [int]$WaitSeconds = 900,
    [int]$LiveSeconds = 780,
    [string]$EngineExe = 'D:\RustToolchain\target-npc\debug\kingdom-engine.exe',
    [string]$Owner = 'd1f42849-31cb-394d-ac9a-c8812fa92016'
)

$ErrorActionPreference = 'Stop'
$stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
$log = Join-Path $ServerDir "task27-life-$stamp.out.log"
$report = Join-Path $ServerDir "task27-life-$stamp.report.txt"
$engineLog = Join-Path $ServerDir "task27-life-engine-$stamp.out.log"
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
Stop-PortOwner 50051 'останавливаю прошлый мост движка'
foreach ($item in (Get-Process kingdom-engine -ErrorAction SilentlyContinue)) {
    Write-Report "[приёмка] останавливаю движок, pid $($item.Id)"
    Stop-Process -Id $item.Id -Force -ErrorAction SilentlyContinue
}

# --- 2. подмена мода ---------------------------------------------------------

$mods = Join-Path $ServerDir 'mods'
Get-ChildItem $mods -Filter 'kingdomnpc*.jar' -ErrorAction SilentlyContinue | ForEach-Object {
    if ($_.Name -notlike '*.bak*') {
        $backup = "$($_.FullName).bak-life-$stamp"
        Rename-Item $_.FullName $backup
        Write-Report "[приёмка] старый мод отложен: $(Split-Path $backup -Leaf)"
    }
}
Copy-Item $JarPath (Join-Path $mods 'kingdomnpc-task27.jar') -Force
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

function Block-Field([int]$x, [int]$y, [int]$z, [string]$path) {
    $out = Rcon "execute in minecraft:overworld positioned $x $y $z run data get block $x $y $z $path"
    return ($out -replace '.*block data: ', '' -replace 'has no element', 'нет элемента')
}

# Кладёт настоящий предмет в настоящий сундук.
function Put-Item([int]$x, [int]$y, [int]$z, [int]$slot, [string]$item, [int]$count) {
    $answer = Rcon "item replace block $x $y $z container.$slot with $item $count"
    $check = Chest-Items $x $y $z
    $ok = $check -match [regex]::Escape($item)
    Write-Report ("  > {0} x{1} в сундук {2},{3},{4} => {5}" -f $item, $count, $x, $y, $z, $answer)
    return $ok
}

# Переносит именно нужного MCA-жителя, а не ближайшего случайного.
function Move-Resident([int]$id, [int]$tx, [int]$ty, [int]$tz) {
    $needs = Rcon "knpc needs $id"
    if ($needs -notmatch 'позиция:\s*(\S+)\s+(-?\d+),\s*(-?\d+),\s*(-?\d+)') { return "#$id позиция неизвестна" }
    $gx = [int]$matches[2]; $gy = [int]$matches[3]; $gz = [int]$matches[4]
    foreach ($kind in @('mca:male_villager', 'mca:female_villager')) {
        $answer = Rcon ("execute in minecraft:overworld positioned {0} {1} {2} run tp @e[type={3},sort=nearest,limit=1,distance=..3] {4} {5} {6}" -f $gx, $gy, $gz, $kind, $tx, $ty, $tz)
        if ($answer -match 'Teleported') { return "#$id => $answer" }
    }
    return "#$id не перенесён: $needs"
}

# Настоящая сумка жителя.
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

# Настоящий сон жителя: занятость его кровати и его позиция.
function Resident-Sleep([int]$id, [int]$bx, [int]$by, [int]$bz, [int]$cx, [int]$cy, [int]$cz) {
    $occupied = Rcon "execute if block $bx $by $bz minecraft:red_bed[occupied=true] run data get block $cx $cy $cz Items"
    $state = if ($occupied -notmatch '^\s*$') { 'кровать занята' } else { 'кровать свободна' }
    $needs = Rcon "knpc needs $id"
    return "#$id => $state | $needs"
}

function Resident-Id([int]$id) {
    $needs = Rcon "knpc needs $id"
    if ($needs -notmatch 'позиция:\s*(\S+)\s+(-?\d+),\s*(-?\d+),\s*(-?\d+)') { return $null }
    $gx = [int]$matches[2]; $gy = [int]$matches[3]; $gz = [int]$matches[4]
    foreach ($kind in @('mca:male_villager', 'mca:female_villager')) {
        $out = Rcon ("execute in minecraft:overworld positioned {0} {1} {2} run data get entity @e[type={3},sort=nearest,limit=1,distance=..3] UUID" -f $gx, $gy, $gz, $kind)
        if ($out -match 'UUID:\s*([0-9a-f\-]{36})') { return $matches[1] }
    }
    return $null
}

# Убирает настоящую еду из личной сумки жителя: иначе он съест её сам
# и не придёт за едой на рынок. Остальные личные вещи остаются на месте.
function Clear-Resident-Food([int]$id, [string]$foodId) {
    $needs = Rcon "knpc needs $id"
    if ($needs -notmatch 'позиция:\s*(\S+)\s+(-?\d+),\s*(-?\d+),\s*(-?\d+)') { return 'позиция неизвестна' }
    $gx = [int]$matches[2]; $gy = [int]$matches[3]; $gz = [int]$matches[4]
    foreach ($kind in @('mca:male_villager', 'mca:female_villager')) {
        $bag = Rcon ("execute in minecraft:overworld positioned {0} {1} {2} run data get entity @e[type={3},sort=nearest,limit=1,distance=..3] Inventory" -f $gx, $gy, $gz, $kind)
        if ($bag -match 'No entity found') { continue }
        $slot = -1; $index = 0
        foreach ($hit in [regex]::Matches($bag, 'id: "([^"]+)"')) {
            if ($hit.Groups[1].Value -eq $foodId) { $slot = $index; break }
            $index++
        }
        if ($slot -lt 0) { return "еды $foodId в сумке нет" }
        $answer = Rcon ("execute in minecraft:overworld positioned {0} {1} {2} run item replace entity @e[type={3},sort=nearest,limit=1,distance=..3] {4} with minecraft:air" -f $gx, $gy, $gz, $kind, $slot)
        $after = Rcon ("execute in minecraft:overworld positioned {0} {1} {2} run data get entity @e[type={3},sort=nearest,limit=1,distance=..3] Inventory" -f $gx, $gy, $gz, $kind)
        $left = if ($after -match [regex]::Escape($foodId)) { 'еда осталась' } else { 'еды больше нет' }
        return "слот {0}: {1}; {2}" -f $slot, $answer, $left
    }
    return 'житель не найден'
}

if ($ready) {

    Write-Report ""
    Write-Report ("[приёмка] время суток => {0}" -f (Rcon 'time set day'))
    Write-Report ("[приёмка] состояние времени => {0}" -f (Rcon 'time query daytime'))

    # --- состояние до приёмки ---
    $before = Rcon 'kingdom admin npc list'
    Write-Report ""
    Write-Report "[приёмка] жители до приёмки:"
    Write-Report ("  > {0}" -f $before)
    $oldWork = @{}
    $uuids = @{}
    foreach ($hit in [regex]::Matches($before, 'NPC #(\d+) \| (\S+) \|.*?предприятие ([0-9a-f\-]{36})')) {
        $oldWork[[int]$hit.Groups[1].Value] = @{
            job = $hit.Groups[2].Value
            firm = $hit.Groups[3].Value
        }
    }
    foreach ($hit in [regex]::Matches($before, 'NPC #(\d+) \|.*?uuid ([0-9a-f\-]{36})')) {
        $uuids[[int]$hit.Groups[1].Value] = $hit.Groups[2].Value
    }
    Write-Report ("[приёмка] прежние места работы: {0} жителей" -f $oldWork.Count)

    # --- выбор героя приёмки ---
    $candidates = @()
    foreach ($candidate in 1..12) {
        $needs = Rcon "knpc needs $candidate"
        if ($needs -notmatch 'settlement=([0-9a-f\-]{36})') { continue }
        $town = $matches[1]
        if ($needs -notmatch 'позиция:\s*(\S+)\s+(-?\d+),\s*(-?\d+),\s*(-?\d+)') { continue }
        $candidates += @{ id = $candidate; town = $town; needs = $needs }
        Write-Report ("[приёмка] кандидат героя: NPC #{0}, поселение {1} => {2}" -f $candidate, $town, $needs)
    }
    if ($candidates.Count -eq 0) {
        Write-Report '[приёмка] ОШИБКА: не найден ни один житель с поселением и загруженной позицией'
    } else {

        # --- площадка предприятия, торговой точки и дома ---
        # Площадка ставится рядом с первым кандидатом, чтобы герой сам дошёл пешком.
        $heroNeeds = $candidates[0].needs
        $heroNeeds -match 'позиция:\s*(\S+)\s+(-?\d+),\s*(-?\d+),\s*(-?\d+)' | Out-Null
        $hx = [int]$matches[2]; $hy = [int]$matches[3]; $hz = [int]$matches[4]
        $ox = $hx + 6; $oz = $hz + 6
        $ground = 95

        Write-Report ""
        Write-Report "[приёмка] площадка: $ox, $ground, $oz"
        Write-Report ("  > пол => {0}" -f (Rcon "fill $ox $($ground - 1) $oz $($ox + 12) $($ground - 1) $($oz + 8) minecraft:stone replace minecraft:air"))
        Write-Report ("  > расчистка объёма => {0}" -f (Rcon "fill $ox $ground $oz $($ox + 12) $($ground + 3) $($oz + 8) minecraft:air"))
        Write-Report ("  > чанки под нагрузкой => {0}" -f (Rcon "forceload add $($ox - 16) $($oz - 16) $($ox + 32) $($oz + 32)"))

        # Раскладка площадки:
        #   ядро предприятия (0,0) | сырьё (2,0) | торговая точка (4,0) | продукция (0,3)
        #   дом (10,0) | общий сундук (9,0) | кровать (10,-2) | личный сундук (11,-2)
        $coreX = $ox; $coreZ = $oz
        $rawX = $ox + 2; $rawZ = $oz
        $stallX = $ox + 4; $stallZ = $oz
        $doneX = $ox; $doneZ = $oz + 3
        $houseX = $ox + 10; $houseZ = $oz
        $rentX = $ox + 9; $rentZ = $oz
        $bedX = $ox + 10; $bedZ = $oz - 2
        $bagX = $ox + 11; $bagZ = $oz - 2
        $bedHeadZ = $bedZ - 1

        Write-Report ("  > ядро предприятия => {0}" -f (Rcon "setblock $coreX $ground $coreZ minecraft:stone"))
        Write-Report ("  > склад сырья => {0}" -f (Rcon "setblock $rawX $ground $rawZ minecraft:chest"))
        Write-Report ("  > склад продукции => {0}" -f (Rcon "setblock $doneX $ground $doneZ minecraft:chest"))
        Write-Report ("  > торговая точка => {0}" -f (Rcon "setblock $stallX $ground $stallZ minecraft:chest"))
        Write-Report ("  > общий сундук дома => {0}" -f (Rcon "setblock $rentX $ground $rentZ minecraft:chest"))
        Write-Report ("  > личный сундук жителя => {0}" -f (Rcon "setblock $bagX $ground $bagZ minecraft:chest"))
        Write-Report ("  > блок дома => {0}" -f (Rcon "setblock $houseX $ground $houseZ kingdomnpc:house"))
        # Кровать ставится обеими частями: без подножия изголовье выпадает из мира.
        Write-Report ("  > подножие кровати => {0}" -f (Rcon "setblock $bedX $ground $bedZ minecraft:red_bed[facing=north,part=foot]"))
        Write-Report ("  > изголовье кровати => {0}" -f (Rcon "setblock $bedX $ground $bedHeadZ minecraft:red_bed[facing=north,part=head]"))

        # --- предприятие ---
        Write-Report ""
        Write-Report "[приёмка] создаю предприятие:"
        $firmAnswer = Rcon ("kingdom admin enterprise found courier {0} {1} {2} {3}" -f $coreX, $ground, $coreZ, $Owner)
        Write-Report ("  > {0}" -f $firmAnswer)
        $firmId = $null
        if ($firmAnswer -match '\(([a-z]+)\): ([0-9a-f\-]{36})') { $firmId = $matches[2] }

        if ($null -eq $firmId) {
            Write-Report '[приёмка] ОШИБКА: предприятие не создано — приёмка невозможна'
        } else {

            Write-Report ("  > склад сырья => {0}" -f (Rcon ("kingdom admin enterprise storage {0} raw {1} {2} {3}" -f $firmId, $rawX, $ground, $rawZ)))
            Write-Report ("  > склад продукции => {0}" -f (Rcon ("kingdom admin enterprise storage {0} finished {1} {2} {3}" -f $firmId, $doneX, $ground, $doneZ)))
            Write-Report ("  > касса предприятия => {0}" -f (Rcon ("kingdom admin enterprise fund {0} 500" -f $firmId)))
            Write-Report ("  > торговая точка => {0}" -f (Rcon ("kingdom admin market stall {0} {1} {2} {3} 5" -f $stallX, $ground, $stallZ, $Owner)))

            # --- герой приёмки: свободный взрослый житель с реальной ставкой ---
            Write-Report ""
            $hero = 0
            $heroTown = ''
            foreach ($candidate in $candidates) {
                $id = $candidate.id
                Write-Report ("[приёмка] освобождаю NPC #{0} => {1}" -f $id, (Rcon "knpc fire $id"))
                Write-Report ("[приёмка] ставка NPC #{0} => {1}" -f $id, (Rcon "knpc wage $id 240"))
                $hire = Rcon ("kingdom admin npc work {0} {1} warehouse" -f $id, $firmId)
                Write-Report ("[приёмка] наём NPC #{0} => {1}" -f $id, $hire)
                if ($hire -match 'Житель #') {
                    $hero = $id
                    $heroTown = $candidate.town
                    break
                }
            }
            if ($hero -eq 0) {
                Write-Report '[приёмка] ОШИБКА: ни один житель не принял договор — приёмка невозможна'
            } else {
                Write-Report ("[приёмка] герой приёмки: NPC #{0}, поселение {1}" -f $hero, $heroTown)

                $house = Rcon ("kingdom admin housing found {0} {1} {2} {3} {4} 1 20 7" -f $houseX, $ground, $houseZ, $Owner, $heroTown)
                Write-Report ("  > дом => {0}" -f $house)
                if ($house -match 'кроватей 0') {
                    Write-Report "[приёмка] кровать не найдена: ставлю обе части заново"
                    Rcon "setblock $bedX $ground $bedZ minecraft:red_bed[facing=north,part=foot]" | Out-Null
                    Rcon "setblock $bedX $ground $bedHeadZ minecraft:red_bed[facing=north,part=head]" | Out-Null
                    $house = Rcon ("kingdom admin housing found {0} {1} {2} {3} {4} 1 20 7" -f $houseX, $ground, $houseZ, $Owner, $heroTown)
                    Write-Report ("  > дом после починки => {0}" -f $house)
                }
                Write-Report ("  > список домов => {0}" -f (Rcon 'kingdom admin housing list'))

                # --- настоящие товары ---
                Write-Report ""
                Write-Report "[приёмка] кладу настоящие товары:"
                # Руда предприятия не съедобна: работа кладовщика видна отдельно от еды.
                foreach ($oreSlot in 0..3) { Put-Item $rawX $ground $rawZ $oreSlot 'tfc:ore/normal_hematite' 16 | Out-Null }
                Put-Item $stallX $ground $stallZ 0 'tfc:food/maize_bread' 4 | Out-Null

                Write-Report ("  > имущество героя => {0}" -f (Rcon ("kingdom admin npc property {0}" -f $uuids[$hero])))

                # --- герой выходит на рабочее место ---
                Write-Report ("[приёмка] герой на работу => {0}" -f (Move-Resident $hero $rawX $ground $rawZ))
                Write-Report ("[приёмка] время суток => {0}" -f (Rcon 'time set noon'))

                $heroId = $uuids[$hero]
                if ([string]::IsNullOrEmpty($heroId)) { $heroId = Resident-Id $hero }
                # Герой приёмки живёт без дома: он сам ищет жильё.
                Write-Report ("  > жильё героя до => {0}" -f (Rcon ("kingdom admin npc property {0}" -f $heroId)))
                Write-Report ("  > выселение героя => {0}" -f (Rcon ("kingdom admin npc home {0} clear" -f $hero)))
                # Голодный житель: настоящая потребность Townstead и никакой еды
                # в личной сумке — иначе он съест своё и не придёт на рынок.
                Write-Report ("  > голод героя => {0}" -f (Rcon ("kingdom admin npc hunger {0} 40" -f $hero)))
                Write-Report ("  > еда из сумки героя => {0}" -f (Clear-Resident-Food $hero 'tfc:food/maize_bread'))
                $workBefore = (Rcon "knpc stock $hero")
                Write-Report ("  > опыт до смены => {0}" -f $workBefore)

                # --- живая часть: сутки проходят сами ---
                Write-Report ""
                Write-Report "[приёмка] даю миру пожить $LiveSeconds с"
                $deadline = (Get-Date).AddSeconds($LiveSeconds)
                $phase = 0
                while ((Get-Date) -lt $deadline) {
                    Start-Sleep -Seconds 30
                    $phase++
                    Write-Report ("  > {0} | фаза {1}" -f (Get-Date -Format 'HH:mm:ss'), $phase)
                    Write-Report ("  > герой => {0}" -f (Rcon "knpc needs $hero"))
                    Write-Report ("  > диагноз => {0}" -f (Rcon "kingdom admin world diagnose $hero"))
                    Write-Report ("  > имущество => {0}" -f (Rcon ("kingdom admin npc property {0}" -f $heroId)))
                    Write-Report ("  > зарплата => {0}" -f (Rcon ("kingdom admin npc wage {0}" -f $heroId)))
                    Write-Report ("  > смена => {0}" -f (Rcon "knpc stock $hero"))
                    Write-Report ("  > сумка => {0}" -f (Resident-Bag $hero))
                    Write-Report ("  > склад сырья => {0}" -f (Chest-Items $rawX $ground $rawZ))
                    Write-Report ("  > склад продукции => {0}" -f (Chest-Items $doneX $ground $doneZ))
                    Write-Report ("  > торговая точка => {0}" -f (Chest-Items $stallX $ground $stallZ))
                    Write-Report ("  > общий сундук дома => {0}" -f (Chest-Items $rentX $ground $rentZ))
                    Write-Report ("  > личный сундук => {0}" -f (Chest-Items $bagX $ground $bagZ))
                    Write-Report ("  > сон => {0}" -f (Resident-Sleep $hero $bedX $ground $bedHeadZ $rentX $ground $rentZ))

                    # Оператор двигает часы: ночь со сном и естественная смена суток.
                    # Оператор также голодает жителя настоящей потребностью Townstead:
                    # так проверяется путь «голод → покупка еды → питание».
                    Write-Report ("  > голод героя => {0}" -f (Rcon ("kingdom admin npc hunger {0} 40" -f $hero)))
                    if ($phase -eq 4) {
                        Write-Report ("[приёмка] ночь => {0}" -f (Rcon 'time set night'))
                    }
                    if ($phase -eq 23) {
                        Write-Report ("[приёмка] следующая смена => {0}" -f (Rcon 'time set noon'))
                    }
                }

                # --- итоговые доказательства полного цикла ---
                Write-Report ""
                Write-Report "[приёмка] ИТОГ полного цикла жизни NPC #${hero}:"
                Write-Report ("  > жильё => {0}" -f (Rcon ("kingdom admin npc property {0}" -f $heroId)))
                Write-Report ("  > дом => {0}" -f (Rcon 'kingdom admin housing list'))
                Write-Report ("  > склад сырья => {0}" -f (Chest-Items $rawX $ground $rawZ))
                Write-Report ("  > склад продукции => {0}" -f (Chest-Items $doneX $ground $doneZ))
                Write-Report ("  > торговая точка => {0}" -f (Chest-Items $stallX $ground $stallZ))
                Write-Report ("  > общий сундук дома (аренда) => {0}" -f (Chest-Items $rentX $ground $rentZ))
                Write-Report ("  > личный сундук => {0}" -f (Chest-Items $bagX $ground $bagZ))
                Write-Report ("  > сумка => {0}" -f (Resident-Bag $hero))
                Write-Report ("  > касса предприятия => {0}" -f (Block-Field $coreX $ground $coreZ 'inventory'))
                Write-Report ("  > реальные монеты кассы => {0}" -f (Block-Field $coreX $ground $coreZ 'PhysicalCash'))
                Write-Report ("  > зарплата героя => {0}" -f (Rcon ("kingdom admin npc wage {0}" -f $heroId)))
                Write-Report ("  > смена => {0}" -f (Rcon "knpc stock $hero"))
                Write-Report ("  > сон => {0}" -f (Resident-Sleep $hero $bedX $ground $bedHeadZ $rentX $ground $rentZ))
                Write-Report ("  > предприятия => {0}" -f (Rcon 'kingdom admin enterprise list'))
                Write-Report ("  > мост движка => {0}" -f (Rcon 'engine status'))

                # --- возвращение прежней профессии героя ---
                Write-Report ""
                Write-Report "[приёмка] возвращаю прежние профессии жителей:"
                if ($oldWork.ContainsKey($hero)) {
                    Write-Report ("  > житель #{0} => {1} => {2}" -f $hero, $oldWork[$hero].job,
                        (Rcon ("kingdom admin npc work {0} {1} {2}" -f $hero, $oldWork[$hero].firm, $oldWork[$hero].job)))
                }
                Write-Report ("  > итог: {0}" -f (Rcon 'kingdom admin npc list'))
            }
        }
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
