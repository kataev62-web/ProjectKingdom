# Игровая приёмка задания №28: единая сборка Kingdom v3.
#
#   powershell -NoProfile -ExecutionPolicy Bypass -File acceptance_task28_unified.ps1 `
#     -JarPath <путь к новому jar> -WorldSource <папка мира> -EngineExe <путь к движку>
#
# Скрипт поднимает мост Kingdom Engine и сервер на копии мира владельца,
# проверяет объединённые системы (медицина, религия, государство, правосудие,
# порты, Авалон), настоящий цикл жизни NPC с реальными монетами и товарами
# TFC, работу моста движка и сохранение состояния после перезапуска сервера.
param(
    [Parameter(Mandatory = $true)][string]$JarPath,
    [Parameter(Mandatory = $true)][string]$WorldSource,
    [string]$ServerDir = 'D:\ProjectKingdom\server-test',
    [string]$AcceptName = 'kingdom-v3-unified-accept',
    [int]$WaitSeconds = 900,
    [int]$LiveSeconds = 420,
    [string]$EngineExe = 'D:\RustToolchain\target-release\kingdom-engine.exe',
    [string]$Owner = 'd1f42849-31cb-394d-ac9a-c8812fa92016'
)

$ErrorActionPreference = 'Stop'
$stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
$log = Join-Path $ServerDir "task28-unified-$stamp.out.log"
$report = Join-Path $ServerDir "task28-unified-$stamp.report.txt"
$engineLog = Join-Path $ServerDir "task28-unified-engine-$stamp.out.log"
$rcon = Join-Path $PSScriptRoot 'rcon_client.py'
$engineToml = Join-Path $ServerDir 'kingdom-engine.toml'
$engineProps = Join-Path $ServerDir 'config\kingdom-engine.properties'
$properties = Join-Path $ServerDir 'server.properties'

function Write-Report([string]$text) {
    Write-Host $text
    # The report must never stop the acceptance: another process may hold the
    # file for a moment.
    for ($attempt = 1; $attempt -le 3; $attempt++) {
        try {
            Add-Content -Path $report -Value $text -Encoding UTF8 -ErrorAction Stop
            return
        } catch {
            Start-Sleep -Milliseconds 200
        }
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

$password = 'kingdom-local-test'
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
    if ($null -eq (Get-PortOwner 25575)) {
        Write-Report '[приёмка] сервер остановился штатно, порт 25575 освобождён'
        $graceful = Select-String -Path $logFile -Pattern 'Stopping server|Saving chunks|Stopping!' -ErrorAction SilentlyContinue | Select-Object -First 1
        if ($null -ne $graceful) { Write-Report ("[приёмка] сервер сохранил мир: " + $graceful.Line.Trim()) }
        else { Write-Report '[приёмка] в логе сервера нет штатного сохранения' }
    } else {
        Stop-PortOwner 25575 'сервер не завершился сам'
    }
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
        $backup = "$($_.FullName).bak-unified-$stamp"
        Rename-Item $_.FullName $backup
        Write-Report "[приёмка] старый мод отложен: $(Split-Path $backup -Leaf)"
    }
}
Copy-Item $JarPath (Join-Path $mods 'kingdomnpc-task28.jar') -Force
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

$content = Get-Content $properties -Raw
$content = [regex]::Replace($content, '(?m)^level-name=.*$', "level-name=$AcceptName")
Set-Content -Path $properties -Value $content -Encoding ASCII -NoNewline
Write-Report "[приёмка] level-name=$AcceptName"

# --- 4. мост Kingdom Engine ---------------------------------------------------

function Start-EngineProcess([string]$engineLogFile) {
    $process = Start-Process -FilePath $EngineExe `
        -ArgumentList '--config', $engineToml, 'serve' `
        -WorkingDirectory $ServerDir `
        -RedirectStandardOutput $engineLogFile `
        -RedirectStandardError "$engineLogFile.err" `
        -PassThru -WindowStyle Hidden
    Write-Report "[приёмка] движок запущен, pid $($process.Id), лог: $engineLogFile"
    $deadline = (Get-Date).AddSeconds(30)
    while ((Get-Date) -lt $deadline -and $null -eq (Get-PortOwner 50051)) { Start-Sleep -Seconds 1 }
    Write-Report "[приёмка] движок слушает 50051: $($null -ne (Get-PortOwner 50051))"
    return $process
}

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
    $engine = Start-EngineProcess $engineLog
} else {
    Write-Report "[приёмка] движок не найден: $EngineExe — мост останется выключенным"
}

# --- 5. запуск сервера --------------------------------------------------------

Write-Report "[приёмка] запускаю сервер, лог: $log"
$server = Start-AcceptServer $log
$ready = $server.Ready
Write-Report "[приёмка] сервер готов: $ready"

# --- 6. помощники приёмки -----------------------------------------------------

function Chest-Items([int]$x, [int]$y, [int]$z) {
    $out = Rcon "execute in minecraft:overworld positioned $x $y $z run data get block $x $y $z Items"
    if ($out -match 'Items:\s*\[(.*)\]') { return $matches[1] }
    return $out
}

function Block-Field([int]$x, [int]$y, [int]$z, [string]$path) {
    $out = Rcon "execute in minecraft:overworld positioned $x $y $z run data get block $x $y $z $path"
    return ($out -replace '.*block data: ', '' -replace 'has no element', 'нет элемента')
}

function Put-Item([int]$x, [int]$y, [int]$z, [int]$slot, [string]$item, [int]$count) {
    $answer = Rcon "item replace block $x $y $z container.$slot with $item $count"
    $check = Chest-Items $x $y $z
    $ok = $check -match [regex]::Escape($item)
    Write-Report ("  > {0} x{1} в сундук {2},{3},{4} => {5}" -f $item, $count, $x, $y, $z, $answer)
    return $ok
}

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

function Resident-Sleep([int]$id, [int]$bx, [int]$by, [int]$bz, [int]$cx, [int]$cy, [int]$cz) {
    $occupied = Rcon "execute if block $bx $by $bz minecraft:red_bed[occupied=true] run data get block $cx $cy $cz Items"
    $state = if ($occupied -notmatch '^\s*$') { 'кровать занята' } else { 'кровать свободна' }
    $needs = Rcon "knpc needs $id"
    return "#$id => $state | $needs"
}

# The coins of the resident: the number of the wallet, not the whole report.
function Purse([string]$text) {
    if ($text -match 'кошелёк (\d+) мед') { return $matches[1] }
    return $text
}

if ($ready) {

    Write-Report ""
    Write-Report ("[приёмка] время суток => {0}" -f (Rcon 'time set day'))

    # --- объединённые системы: команды и блоки -------------------------------
    Write-Report ""
    Write-Report '[приёмка] объединённые системы:'
    foreach ($probe in @(
            'kingdom life status',
            'kingdom avalon status',
            'kstate info',
            'kingdom admin city list',
            'kingdom admin bank stats',
            'kingdom admin enterprise list',
            'kingdom admin world diagnose 1',
            'engine status')) {
        Write-Report ("  > {0} => {1}" -f $probe, (Rcon $probe))
    }

    Write-Report ""
    Write-Report '[приёмка] блоки объединённых систем:'
    $probeX = 3512; $probeY = 96; $probeZ = -1978
    foreach ($block in @('kingdomnpc:port', 'kingdomnpc:clinic', 'kingdomnpc:temple',
            'kingdomnpc:military_hospital', 'kingdomnpc:managed_storage',
            'kingdomnpc:market', 'kingdomnpc:house', 'kingdomnpc:courier_core',
            'kingdomnpc:town_hall_core', 'kingdomnpc:bank_core', 'kingdomnpc:treasury_core',
            'kingdomnpc:court_core', 'kingdomnpc:prison_core', 'kingdomnpc:avalon_mint')) {
        $answer = Rcon "setblock $probeX $probeY $probeZ $block"
        Write-Report ("  > {0} => {1}" -f $block, $answer)
    }
    Rcon "setblock $probeX $probeY $probeZ minecraft:air" | Out-Null

    # --- состояние до приёмки -------------------------------------------------
    $before = Rcon 'kingdom admin npc list'
    Write-Report ""
    Write-Report '[приёмка] жители до приёмки:'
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

    # --- шахтёр и лесоруб: диагностика реальной работы -------------------------
    Write-Report ""
    Write-Report '[приёмка] профессии объединённой сборки:'
    foreach ($id in 1..12) {
        $line = ($before -split '\|') | Where-Object { $_ -match ("NPC #$id \|") } | Select-Object -First 1
        if ($null -eq $line) { continue }
        $job = ($line -split '\|')[1].Trim()
        if ($job -in @('miner', 'lumberjack', 'smith', 'baker', 'farmer')) {
            Write-Report ("  > NPC #{0} ({1}) => {2}" -f $id, $job, (Rcon "kingdom admin world diagnose $id"))
        }
    }

    # --- выбор героя приёмки ---------------------------------------------------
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
        Write-Report ("  > подножие кровати => {0}" -f (Rcon "setblock $bedX $ground $bedZ minecraft:red_bed[facing=north,part=foot]"))
        Write-Report ("  > изголовье кровати => {0}" -f (Rcon "setblock $bedX $ground $bedHeadZ minecraft:red_bed[facing=north,part=head]"))

        Write-Report ""
        Write-Report '[приёмка] создаю предприятие:'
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
                    Write-Report '[приёмка] кровать не найдена: ставлю обе части заново'
                    Rcon "setblock $bedX $ground $bedZ minecraft:red_bed[facing=north,part=foot]" | Out-Null
                    Rcon "setblock $bedX $ground $bedHeadZ minecraft:red_bed[facing=north,part=head]" | Out-Null
                    $house = Rcon ("kingdom admin housing found {0} {1} {2} {3} {4} 1 20 7" -f $houseX, $ground, $houseZ, $Owner, $heroTown)
                    Write-Report ("  > дом после починки => {0}" -f $house)
                }
                Write-Report ("  > список домов => {0}" -f (Rcon 'kingdom admin housing list'))

                Write-Report ''
                Write-Report '[приёмка] кладу настоящие товары TFC:'
                foreach ($oreSlot in 0..3) { Put-Item $rawX $ground $rawZ $oreSlot 'tfc:ore/normal_hematite' 16 | Out-Null }
                Put-Item $stallX $ground $stallZ 0 'tfc:food/maize_bread' 4 | Out-Null

                $heroId = $uuids[$hero]
                if ([string]::IsNullOrEmpty($heroId)) { $heroId = Resident-Id $hero }
                Write-Report ("  > имущество героя => {0}" -f (Rcon ("kingdom admin npc property {0}" -f $heroId)))

                Write-Report ("[приёмка] герой на работу => {0}" -f (Move-Resident $hero $rawX $ground $rawZ))
                Write-Report ("[приёмка] время суток => {0}" -f (Rcon 'time set noon'))

                Write-Report ("  > жильё героя до => {0}" -f (Rcon ("kingdom admin npc property {0}" -f $heroId)))
                Write-Report ("  > выселение героя => {0}" -f (Rcon ("kingdom admin npc home {0} clear" -f $hero)))
                Write-Report ("  > голод героя => {0}" -f (Rcon ("kingdom admin npc hunger {0} 40" -f $hero)))
                Write-Report ("  > еда из сумки героя => {0}" -f (Clear-Resident-Food $hero 'tfc:food/maize_bread'))
                Write-Report ("  > опыт до смены => {0}" -f (Rcon "knpc stock $hero"))

                Write-Report ''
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
                    Write-Report ("  > склад сырья => {0}" -f (Chest-Items $rawX $ground $rawZ))
                    Write-Report ("  > склад продукции => {0}" -f (Chest-Items $doneX $ground $doneZ))
                    Write-Report ("  > торговая точка => {0}" -f (Chest-Items $stallX $ground $stallZ))
                    Write-Report ("  > общий сундук дома => {0}" -f (Chest-Items $rentX $ground $rentZ))
                    Write-Report ("  > личный сундук => {0}" -f (Chest-Items $bagX $ground $bagZ))
                    Write-Report ("  > сумка => {0}" -f (Resident-Bag $hero))
                    Write-Report ("  > сон => {0}" -f (Resident-Sleep $hero $bedX $ground $bedHeadZ $rentX $ground $rentZ))
                    Write-Report ("  > голод героя => {0}" -f (Rcon ("kingdom admin npc hunger {0} 40" -f $hero)))
                    if ($phase -eq 4) { Write-Report ("[приёмка] ночь => {0}" -f (Rcon 'time set night')) }
                    if ($phase -eq 9) { Write-Report ("[приёмка] следующая смена => {0}" -f (Rcon 'time set noon')) }
                }

                Write-Report ''
                Write-Report "[приёмка] ИТОГ полного цикла жизни NPC #${hero}:"
                Write-Report ("  > имущество => {0}" -f (Rcon ("kingdom admin npc property {0}" -f $heroId)))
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
                Write-Report ("  > предприятия => {0}" -f (Rcon 'kingdom admin enterprise list'))
                Write-Report ("  > мост движка => {0}" -f (Rcon 'engine status'))

                $cargoBefore = Rcon ("kingdom admin npc property {0}" -f $heroId)
                $enterpriseBefore = Rcon 'kingdom admin enterprise list'
                $housingBefore = Rcon 'kingdom admin housing list'
                $wageBefore = Rcon ("kingdom admin npc wage {0}" -f $heroId)

                # --- перезапуск сервера: сохранение состояния -------------------
                Write-Report ''
                Write-Report '[приёмка] ПЕРЕЗАПУСК сервера: состояние должно пережить'
                Stop-AcceptServer $log

                $saved = Join-Path $target 'data\kingdom_npc_v1.dat'
                if (Test-Path $saved) {
                    $bytes = [System.IO.File]::ReadAllBytes($saved)
                    $text = [System.Text.Encoding]::UTF8.GetString($bytes)
                    if ($bytes.Length -gt 2 -and $bytes[0] -eq 0x1f -and $bytes[1] -eq 0x8b) {
                        # The world keeps the data of the residents compressed.
                        $memory = New-Object System.IO.MemoryStream(,$bytes)
                        $gzip = New-Object System.IO.Compression.GZipStream($memory, [System.IO.Compression.CompressionMode]::Decompress)
                        $reader = New-Object System.IO.StreamReader($gzip, [System.Text.Encoding]::UTF8)
                        $text = $reader.ReadToEnd()
                        $reader.Dispose()
                    }
                    $hasCargo = $text -match 'EnterpriseCargo'
                    Write-Report ("  > реестр груза в файле сохранения: {0} ({1} байт)" -f $hasCargo, $bytes.Length)
                } else {
                    Write-Report "  > файл сохранения жителей не найден: $saved"
                }

                # --- перезапуск движка: состояние движка тоже должно пережить ---
                if ($null -ne $engine -and -not $engine.HasExited) {
                    Write-Report '[приёмка] останавливаю движок: его состояние должно пережить перезапуск'
                    Stop-Process -Id $engine.Id -Force -ErrorAction SilentlyContinue
                    Start-Sleep -Seconds 3
                }
                $engineRestartLog = Join-Path $ServerDir "task28-unified-engine-restart-$stamp.out.log"
                $engine = Start-EngineProcess $engineRestartLog
                $engineSnapshot = Join-Path $ServerDir 'kingdom-engine-data\snapshot.json'
                if (Test-Path $engineSnapshot) {
                    $engineBytes = [System.IO.File]::ReadAllBytes($engineSnapshot)
                    $engineText = [System.Text.Encoding]::UTF8.GetString($engineBytes)
                    Write-Report ("  > снимок движка: {0} байт, разделов с активностью: {1}" -f $engineBytes.Length, ([regex]::Matches($engineText, 'chunk_activity').Count))
                }
                if (Test-Path $engineRestartLog) {
                    $engineErrors = Select-String -Path $engineRestartLog -Pattern 'corrupt|ERROR|panic' -ErrorAction SilentlyContinue
                    Write-Report ("  > ошибок в логе движка после перезапуска: {0}" -f ($engineErrors | Measure-Object).Count)
                }

                $restartLog = Join-Path $ServerDir "task28-unified-restart-$stamp.out.log"
                Write-Report ("[приёмка] запускаю сервер после перезапуска, лог: $restartLog")
                $second = Start-AcceptServer $restartLog
                Write-Report ("[приёмка] сервер после перезапуска готов: {0}" -f $second.Ready)
                if ($second.Ready) {
                    Write-Report ("  > имущество => {0}" -f (Rcon ("kingdom admin npc property {0}" -f $heroId)))
                    Write-Report ("  > зарплата => {0}" -f (Rcon ("kingdom admin npc wage {0}" -f $heroId)))
                    Write-Report ("  > предприятия => {0}" -f (Rcon 'kingdom admin enterprise list'))
                    Write-Report ("  > дома => {0}" -f (Rcon 'kingdom admin housing list'))
                    Write-Report ("  > мост движка => {0}" -f (Rcon 'engine status'))
                    Write-Report ("  > жители => {0}" -f (Rcon 'kingdom admin npc list'))
                    Write-Report ''
                    Write-Report '[приёмка] СРАВНЕНИЕ до и после перезапуска:'
                    Write-Report ("  > имущество совпало: {0}" -f ($cargoBefore -eq (Rcon ("kingdom admin npc property {0}" -f $heroId))))
                    Write-Report ("  > кошелёк совпал: {0}" -f ((Purse $wageBefore) -eq (Purse (Rcon ("kingdom admin npc wage {0}" -f $heroId)))))
                    Write-Report ("  > предприятия совпали: {0}" -f ($enterpriseBefore -eq (Rcon 'kingdom admin enterprise list')))
                    Write-Report ("  > дома совпали: {0}" -f ($housingBefore -eq (Rcon 'kingdom admin housing list')))

                    Write-Report ''
                    Write-Report '[приёмка] возвращаю прежние профессии жителей:'
                    if ($oldWork.ContainsKey($hero)) {
                        Write-Report ("  > житель #{0} => {1} => {2}" -f $hero, $oldWork[$hero].job,
                            (Rcon ("kingdom admin npc work {0} {1} {2}" -f $hero, $oldWork[$hero].firm, $oldWork[$hero].job)))
                    }
                    Write-Report ("  > итог: {0}" -f (Rcon 'kingdom admin npc list'))
                    Stop-AcceptServer $restartLog
                }
            }
        }
    }
}

# --- 7. остановка сервера и движка -------------------------------------------

Stop-AcceptServer $log
if ($null -ne $engine -and -not $engine.HasExited) {
    Stop-Process -Id $engine.Id -Force -ErrorAction SilentlyContinue
    Write-Report '[приёмка] движок остановлен'
}

# --- 8. итог по логу ----------------------------------------------------------

Write-Report ''
Write-Report '[приёмка] ключевые строки лога сервера:'
if (Test-Path $log) {
    Select-String -Path $log -Pattern 'Done \(|Stopping server|ERROR|Exception|Duplicate' -ErrorAction SilentlyContinue |
        Select-Object -Last 10 | ForEach-Object { Write-Report ("  " + $_.Line.Trim()) }
}
Write-Report "[приёмка] лог: $log"
Write-Report "[приёмка] лог движка: $engineLog"
Write-Report "[приёмка] отчёт: $report"
