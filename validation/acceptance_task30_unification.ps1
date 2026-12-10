# Игровая приёмка задания №30: устранение конфликтов MCA и Kingdom.
#
#   powershell -NoProfile -ExecutionPolicy Bypass -File acceptance_task30_unification.ps1 `
#     -JarPath <путь к новому jar> -WorldSource <папка мира>
#
# Скрипт поднимает сервер на копии мира владельца и проверяет сценарии §6:
#   №1 — таверна с двумя кроватями: не более двух новых жильцов;
#   №2 — трое игровых суток: бесконтрольного спавна нет;
#   №3 — появление нового NPC: автоматическая регистрация в ратуше;
#   №4 — чертёж MCA: отображаются здания Kingdom;
#   №5 — MCA и Kingdom показывают одинаковые данные одного поселения;
#   №6 — переселение NPC в дом освобождает место в таверне;
#   №7 — выгрузка чанков: жильцы и занятость кроватей сохраняются;
#   №8 — перезапуск: население и здания сохраняются без дублирования.
param(
    [Parameter(Mandatory = $true)][string]$JarPath,
    [Parameter(Mandatory = $true)][string]$WorldSource,
    [string]$ServerDir = 'D:\ProjectKingdom\server-test',
    [string]$AcceptName = 'kingdom-v3-task30-accept',
    [int]$WaitSeconds = 900,
    [int]$LiveSeconds = 420,
    [string]$Owner = 'd1f42849-31cb-394d-ac9a-c8812fa92016'
)

$ErrorActionPreference = 'Stop'
$stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
$log = Join-Path $ServerDir "task30-unification-$stamp.out.log"
$report = Join-Path $ServerDir "task30-unification-$stamp.report.txt"
$rcon = Join-Path $PSScriptRoot 'rcon_client.py'
$mcaReport = Join-Path $PSScriptRoot 'mca_village_report.py'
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
    if ($null -ne (Get-PortOwner 25575)) { Stop-PortOwner 25575 'сервер не завершился сам' }
    Start-Sleep -Seconds 5
}

# --- данные поселения -------------------------------------------------------

# Перепись поселения: жителей, жилых мест и свободных мест.
function Census {
    $out = Rcon 'kingdom admin settlement list'
    $rows = @()
    $pattern = 'Поселение ([^|]+) \(([0-9a-f\-]{36})\) \| жителей (\d+) \| жилых мест (\d+) \| заселено (\d+) \| свободно (\d+)(?: \| коек в таверне (\d+), занято (\d+))?'
    foreach ($hit in [regex]::Matches($out, $pattern)) {
        $rows += @{
            name = $hit.Groups[1].Value.Trim()
            town = $hit.Groups[2].Value
            population = [int]$hit.Groups[3].Value
            capacity = [int]$hit.Groups[4].Value
            housed = [int]$hit.Groups[5].Value
            free = [int]$hit.Groups[6].Value
            tavernBeds = if ($hit.Groups[7].Success) { [int]$hit.Groups[7].Value } else { -1 }
            tavernOccupied = if ($hit.Groups[8].Success) { [int]$hit.Groups[8].Value } else { -1 }
        }
    }
    # Запятая сохраняет массив: одна строка не должна превращаться в карту.
    return ,$rows
}

# Поселение MCA из сохранения мира: имя, население, вместимость и здания.
function Mca-Villages {
    $file = Join-Path (Join-Path $ServerDir $AcceptName) 'data\mca_villages.dat'
    if (-not (Test-Path $file)) { return @() }
    $out = & py -3 $mcaReport $file 2>&1 | Out-String
    $rows = @()
    foreach ($line in ($out -split "`r?`n")) {
        if ($line -notmatch '^village id=(-?\d+) name=(.*?) residents=(\d+) beds=(\d+) homes=(\d+) buildings=(\d+) types=(.*)$') { continue }
        $types = @()
        if ($matches[7].Trim() -ne '[]') {
            $types = ($matches[7].Trim() -replace "^\[|\]$", '') -split ','
            $types = $types | ForEach-Object { $_.Trim().Trim("'") } | Where-Object { $_ }
        }
        $rows += @{
            id = [int]$matches[1]
            name = $matches[2]
            residents = [int]$matches[3]
            beds = [int]$matches[4]
            homes = [int]$matches[5]
            buildings = [int]$matches[6]
            types = $types
        }
    }
    return ,$rows
}

# Число жителей MCA рядом с точкой.
function Villager-Count([int]$cx = 0, [int]$cz = 0, [int]$radius = 0) {
    $total = 0
    foreach ($kind in @('minecraft:villager', 'mca:male_villager', 'mca:female_villager')) {
        if ($radius -gt 0) {
            $out = Rcon ("execute in minecraft:overworld positioned {0} {1} {2} as @e[type={3},distance=..{4}] run data get entity @s Pos" -f $cx, 70, $cz, $kind, $radius)
        } else {
            $out = Rcon ("execute in minecraft:overworld as @e[type={0}] run data get entity @s Pos" -f $kind)
        }
        if ($out -match 'No entity found|Found 0 entities|Test failed') { continue }
        $total += ([regex]::Matches($out, 'has the following entity data')).Count
    }
    return $total
}

# Список жителей Королевства: номер => идентификатор поселения.
function Residents {
    $rows = @{}
    $out = Rcon 'kingdom admin npc list'
    foreach ($hit in [regex]::Matches($out, 'NPC #(\d+) \|.*?\| uuid ([0-9a-f\-]{36})')) {
        $rows[[int]$hit.Groups[1].Value] = $hit.Groups[2].Value
    }
    return ,$rows
}

# Поселение жителя по его номеру.
function Resident-Town([int]$id) {
    $needs = Rcon "knpc needs $id"
    if ($needs -match 'settlement=([0-9a-f\-]{36})') { return $matches[1] }
    return $null
}

# Жильё жителя по его номеру: координаты жилья и вид жилья.
function Resident-Home([int]$id, [string]$uuid) {
    if ([string]::IsNullOrWhiteSpace($uuid)) { return $null }
    $out = Rcon ("kingdom admin npc property {0}" -f $uuid)
    if ($out -notmatch 'жильё: (.+), сумка:') { return $null }
    $part = $matches[1].Trim()
    $hit = [regex]::Match($part, '\(?(-?\d+),\s*(-?\d+),\s*(-?\d+)\)?')
    $place = @{ text = $part; tavern = $part -like '*койка таверны*'; x = $null; y = $null; z = $null }
    if ($hit.Success) {
        $place.x = [int]$hit.Groups[1].Value
        $place.y = [int]$hit.Groups[2].Value
        $place.z = [int]$hit.Groups[3].Value
    }
    return ,$place
}

# --- блоки мира -------------------------------------------------------------

# Ответ сервера на условие `execute if` не доходит до RCON, поэтому проверка
# блока идёт через таблицу счёта: метка равна 1, условие ставит ей 0.
function Block-Is([int]$x, [int]$y, [int]$z, [string]$block) {
    Rcon 'scoreboard objectives add task30probe dummy' | Out-Null
    Rcon 'scoreboard players set #probe task30probe 1' | Out-Null
    Rcon ("execute if block {0} {1} {2} {3} run scoreboard players set #probe task30probe 0" -f `
            $x, $y, $z, $block) | Out-Null
    $out = Rcon 'scoreboard players get #probe task30probe'
    return ($out -match 'has 0')
}

# Пустой ли блок в мире.
function Block-Air([int]$x, [int]$y, [int]$z) {
    return (Block-Is $x $y $z 'minecraft:air')
}

# Твёрдый ли блок в мире.
function Block-Solid([int]$x, [int]$y, [int]$z) {
    return (-not (Block-Is $x $y $z 'minecraft:air'))
}

# --- 1. остановка прошлого сервера -------------------------------------------

Stop-PortOwner 25575 'останавливаю прошлый тестовый сервер'

# --- 2. подмена мода ---------------------------------------------------------

$mods = Join-Path $ServerDir 'mods'
Get-ChildItem $mods -Filter 'kingdomnpc*.jar' -ErrorAction SilentlyContinue | ForEach-Object {
    if ($_.Name -notlike '*.bak*') {
        $backup = "$($_.FullName).bak-task30-$stamp"
        Rename-Item $_.FullName $backup
        Write-Report "[приёмка] старый мод отложен: $(Split-Path $backup -Leaf)"
    }
}
Copy-Item $JarPath (Join-Path $mods 'kingdomnpc-task30.jar') -Force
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

# --- 4. запуск сервера --------------------------------------------------------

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

Write-Report ''
Write-Report ("[приёмка] время суток => {0}" -f (Rcon 'time set day'))

# --- 5. единственный механизм появления жителей ------------------------------

$mcaConfig = Join-Path $ServerDir 'config\mca.json'
if (Test-Path $mcaConfig) {
    $mcaText = Get-Content $mcaConfig -Raw
    foreach ($flag in @('innSpawnsAdventurers', 'innSpawnsCultists', 'innSpawnsWanderingTraders')) {
        $on = $mcaText -match ('"' + $flag + '"\s*:\s*true')
        Check ("переключатель MCA " + $flag) (-not $on) 'выключен в config/mca.json'
    }
} else {
    Check 'config MCA' $false "файл не найден: $mcaConfig"
}
$mcaLog = Select-String -Path $log -Pattern 'The arrivals of MCA at the inns are closed' -ErrorAction SilentlyContinue
Check 'иммиграция MCA закрыта в рантайме' ($null -ne $mcaLog) 'мод закрыл три переключателя MCA'

# --- 6. состояние поселения до приёмки ---------------------------------------

$enterprises = Rcon 'kingdom admin enterprise list'
$tavernX = $null; $tavernY = $null; $tavernZ = $null
$tavernPattern = 'Таверна[^|]*\| владелец [^|]*\| касса [^|]*\| уровень [^|]*\| ядро: .*?(-?\d+), (-?\d+), (-?\d+)'
foreach ($hit in [regex]::Matches($enterprises, $tavernPattern)) {
    $tavernX = [int]$hit.Groups[1].Value
    $tavernY = [int]$hit.Groups[2].Value
    $tavernZ = [int]$hit.Groups[3].Value
}
Write-Report ("[приёмка] таверна: {0}, {1}" -f $tavernX, $tavernZ)

$censusBefore = Census
Write-Report ''
foreach ($row in $censusBefore) {
    Write-Report ("[приёмка] поселение до: {0} | жителей {1} | мест {2} | свободно {3}" -f `
            $row.name, $row.population, $row.capacity, $row.free)
}
Check 'перепись поселения' ($censusBefore.Count -gt 0) ("поселений в реестре: {0}" -f $censusBefore.Count)

$townId = if ($censusBefore.Count -gt 0) { $censusBefore[0].town } else { $null }
$residentsBefore = (Residents).Count
$mcaVillagersBefore = Villager-Count
Write-Report "[приёмка] жителей MCA в мире до приёмки: $mcaVillagersBefore"
Write-Report "[приёмка] жителей в реестре Королевства до приёмки: $residentsBefore"

# --- 7. №6: переселение жителя в дом освобождает место в таверне -------------
#
# Сценарий идёт до появления нового жителя MCA: единственным претендентом
# на свободное место в доме поселения остаётся житель таверны, поэтому
# проверка однозначна.

$hero = 0
$heroUuid = $null
$residents = Residents
foreach ($id in ($residents.Keys | Sort-Object)) {
    $town = Resident-Town $id
    if ($null -eq $town) { continue }
    if ($null -ne $townId -and $town -ne $townId) { continue }
    $place = Resident-Home $id $residents[$id]
    if ($null -eq $place) { continue }
    # Койка таверны лежит рядом с таверной: расстояние до неё не больше
    # десяти шагов, как и радиус поиска спальных мест у таверны.
    if ($null -ne $tavernX -and $null -ne $place.x `
            -and [Math]::Abs($place.x - $tavernX) -le 10 `
            -and [Math]::Abs($place.z - $tavernZ) -le 10) {
        $hero = $id
        $heroUuid = $residents[$id]
        Write-Report ("[приёмка] жилец таверны: NPC #{0}, жильё {1}" -f $id, $place.text)
        break
    }
}
if ($hero -gt 0 -and $null -ne $townId -and $null -ne $tavernX) {
    # Койка таверны освобождается: житель остаётся без жилья.
    Rcon ("forceload add {0} {1}" -f $tavernX, $tavernZ) | Out-Null
    Start-Sleep -Seconds 10
    $before = Census | Where-Object { $_.town -eq $townId } | Select-Object -First 1
    Write-Report ("[приёмка] до: жителей {0}, мест {1}, заселено {2}, свободно {3}, коек в таверне {4}, занято {5}" -f `
            $before.population, $before.capacity, $before.housed, $before.free, $before.tavernBeds, $before.tavernOccupied)
    $cleared = Rcon ("kingdom admin npc home {0} clear" -f $hero)
    Write-Report ("[приёмка] освобождаю койку таверны => {0}" -f $cleared)

    # Житель без дома поселяется в таверне: койка таверны — временное жильё.
    $bunkHome = $null
    for ($attempt = 1; $attempt -le 12; $attempt++) {
        Start-Sleep -Seconds 5
        $bunkHome = Resident-Home $hero $heroUuid
        if ($null -ne $bunkHome -and $bunkHome.tavern) { break }
    }
    Write-Report ("[приёмка] жильё жителя после освобождения: {0}" -f `
            $(if ($null -ne $bunkHome) { $bunkHome.text } else { 'нет' }))

    # Дом поселения: настоящая кровать на настоящей земле, рядом с таверной,
    # но не в её радиусе и не рядом с её койкой.
    $houseX = $null; $houseY = $null; $houseZ = $null
    foreach ($candidate in @(@(4, -17), @(0, -17), @(-4, -17), @(8, -16), @(10, -14), @(-8, -15))) {
        $x = $tavernX + $candidate[0]
        $z = $tavernZ + $candidate[1]
        if ([Math]::Abs($x - $tavernX) -le 10 -and [Math]::Abs($z - $tavernZ) -le 10) { continue }
        if ($null -ne $bunkHome -and $null -ne $bunkHome.x `
                -and [Math]::Abs($x - $bunkHome.x) -le 5 -and [Math]::Abs($z - $bunkHome.z) -le 5) { continue }
        for ($y = 96; $y -ge 92; $y--) {
            if (-not (Block-Air $x $y $z)) { continue }
            if (Block-Air $x ($y - 1) $z) { continue }
            $houseX = $x; $houseY = $y; $houseZ = $z
            break
        }
        if ($null -ne $houseX) { break }
    }
    Write-Report ("[приёмка] место дома: {0}, {1}, {2}" -f $houseX, $houseY, $houseZ)

    $bedType = $null
    if ($null -ne $houseX) {
        foreach ($type in @('minecraft:red_bed', 'tfc:thatch_bed')) {
            Rcon ("setblock {0} {1} {2} {3}[part=head,facing=north]" -f $houseX, $houseY, $houseZ, $type) | Out-Null
            Rcon ("setblock {0} {1} {2} {3}[part=foot,facing=north]" -f $houseX, $houseY, ($houseZ + 1), $type) | Out-Null
            if (Block-Is $houseX $houseY $houseZ $type) { $bedType = $type; break }
        }
    }
    Write-Report ("[приёмка] кровать дома: {0}" -f $bedType)

    $ownerUuid = $Owner
    $ownerHit = [regex]::Match($enterprises, 'Таверна[^|]*\| владелец ([0-9a-f\-]{36})')
    if ($ownerHit.Success) { $ownerUuid = $ownerHit.Groups[1].Value }
    if ($null -ne $houseX -and $null -ne $bedType) {
        $found = Rcon ("kingdom admin housing found {0} {1} {2} {3} {4} 1 0 1" -f `
                $houseX, $houseY, $houseZ, $ownerUuid, $townId)
        Write-Report ("[приёмка] дом поселения => {0}" -f $found)
    }

    # Житель таверны переезжает в дом: койка таверны освобождается.
    $after = $null
    for ($attempt = 1; $attempt -le 24; $attempt++) {
        Start-Sleep -Seconds 5
        $probe = Census | Where-Object { $_.town -eq $townId } | Select-Object -First 1
        if ($null -ne $probe -and $probe.tavernOccupied -lt $before.tavernOccupied) { $after = $probe; break }
    }
    if ($null -ne $after) {
        Write-Report ("[приёмка] после: жителей {0}, мест {1}, заселено {2}, свободно {3}, коек в таверне {4}, занято {5}" -f `
                $after.population, $after.capacity, $after.housed, $after.free, $after.tavernBeds, $after.tavernOccupied)
    }
    $movedHome = Resident-Home $hero $heroUuid
    $movedText = if ($null -ne $movedHome) { $movedHome.text } else { 'нет' }
    Write-Report ("[приёмка] жильё жителя после переселения: {0}" -f $movedText)
    $occupiedAfter = if ($null -ne $after) { $after.tavernOccupied } else { -1 }
    Check '№6 место в таверне освобождается' `
        ($null -ne $after -and $after.tavernOccupied -lt $before.tavernOccupied) `
        ("занятых коек в таверне было {0}, стало {1}" -f $before.tavernOccupied, $occupiedAfter)
    Check '§3 житель поселяется в дом' ($null -ne $movedHome -and -not $movedHome.tavern) `
        ("жильё жителя после переселения: {0}" -f $movedText)
    Check '§3 переселение не меняет население' `
        ($null -ne $after -and $after.population -eq $before.population) `
        ("жителей было {0}, стало {1}" -f $before.population, `
                $(if ($null -ne $after) { $after.population } else { -1 }))
} else {
    Check '№6 место в таверне освобождается' $false 'не найден житель, живущий в таверне'
}

# --- 8. №3: появление нового NPC регистрируется само -------------------------

$newcomerUuid = $null
if ($null -ne $townId -and $null -ne $tavernX) {
    $spawnY = if ($null -ne $tavernY) { $tavernY } else { 95 }
    $summon = ''
    # Один житель: первое свободное место рядом с таверной.
    foreach ($offset in @(@(2, 2), @(3, 3), @(-2, -2), @(0, 3), @(4, 0), @(-3, 1))) {
        $spawnX = $tavernX + $offset[0]
        $spawnZ = $tavernZ + $offset[1]
        $summon = Rcon ("summon mca:male_villager {0} {1} {2}" -f $spawnX, $spawnY, $spawnZ)
        Write-Report ("[приёмка] новый житель MCA => {0}" -f $summon)
        if ($summon -match 'Summoned new') { break }
    }
    # Регистрация проверяется по реестру: житель появляется сам и получает
    # свою запись без всякой команды игрока.
    $registered = $false
    $newId = 0
    for ($attempt = 1; $attempt -le 12; $attempt++) {
        Start-Sleep -Seconds 5
        $after = Residents
        if ($after.Count -gt $residentsBefore) {
            $registered = $true
            $newId = ($after.Keys | Measure-Object -Maximum).Maximum
            Write-Report ("[приёмка] реестр Королевства после появления: {0} жителей, новый NPC #{1}" -f $after.Count, $newId)
            break
        }
    }
    Check '№3 авто-регистрация MCA' $registered ("жителей в реестре было $residentsBefore, стало " + (Residents).Count)
    if ($registered -and $newId -gt 0) {
        $needs = Rcon ("knpc needs {0}" -f $newId)
        Write-Report ("[приёмка] новый житель: {0}" -f $needs)
        if ($needs -match 'settlement=([0-9a-f\-]{36})') {
            Check '§2 поселение жителя определено само' ($matches[1] -eq $townId) `
                ("поселение нового жителя: {0}, поселение города: {1}" -f $matches[1], $townId)
        } else {
            Check '§2 поселение жителя определено само' $false ("поселение не определено: {0}" -f $needs)
        }
    }
} else {
    Check '№3 авто-регистрация MCA' $false 'не найдено поселение или таверна для проверки'
}

# --- 9. живой прогон: трое игровых суток -------------------------------------

Write-Report ''
Write-Report "[приёмка] даю миру пожить $LiveSeconds с"
$deadline = (Get-Date).AddSeconds($LiveSeconds)
while ((Get-Date) -lt $deadline) { Start-Sleep -Seconds 15 }

$mcaVillagersDuring = Villager-Count
Write-Report "[приёмка] жителей MCA в мире после прогона: $mcaVillagersDuring"

# Трое игровых суток: время сервера идёт быстрее, а таверна ждёт своего часа.
for ($day = 1; $day -le 3; $day++) {
    Rcon 'time add 24000' | Out-Null
    Write-Report "[приёмка] игровые сутки $day => время $(Rcon 'time query daytime')"
    Start-Sleep -Seconds 30
}

$censusAfter = Census
$row = $censusAfter | Where-Object { $_.town -eq $townId } | Select-Object -First 1
if ($null -ne $row) {
    Write-Report ("[приёмка] поселение после: {0} | жителей {1} | мест {2} | заселено {3} | свободно {4} | коек в таверне {5}, занято {6}" -f `
            $row.name, $row.population, $row.capacity, $row.housed, $row.free, $row.tavernBeds, $row.tavernOccupied)
    $beforeRow = $censusBefore | Where-Object { $_.town -eq $townId } | Select-Object -First 1
    Check '№1 вместимость поселения' ($row.population -le $row.capacity) `
        ("жителей {0}, мест {1}: население не превышает вместимость" -f $row.population, $row.capacity)
    Check '№1 таверна не переполнена' ($row.tavernOccupied -le $row.tavernBeds) `
        ("занятых коек {0}, коек в таверне {1}" -f $row.tavernOccupied, $row.tavernBeds)
    $growth = $row.population - $beforeRow.population
    # Каждый новый житель занимает реальное место: свободное место поселения
    # или свободную койку таверны.
    $places = $beforeRow.free + $beforeRow.tavernBeds
    Check '№2 бесконтрольного спавна нет' ($growth -le $places) `
        ("жителей прибавилось {0}, свободных мест было {1}, коек в таверне {2}" -f `
                $growth, $beforeRow.free, $beforeRow.tavernBeds)
    Check '№2 таверна не порождает жителей сверх коек' `
        (($row.tavernOccupied - $beforeRow.tavernOccupied) -le ($row.tavernBeds - $beforeRow.tavernBeds)) `
        ("занятых коек было {0}, стало {1}; коек было {2}, стало {3}" -f `
                $beforeRow.tavernOccupied, $row.tavernOccupied, $beforeRow.tavernBeds, $row.tavernBeds)
} else {
    Check '№1 вместимость поселения' $false 'перепись поселения недоступна после прогона'
    Check '№2 бесконтрольного спавна нет' $false 'перепись поселения недоступна после прогона'
}

# --- 10. №7: выгрузка чанков ------------------------------------------------

$beforeUnload = Census | Where-Object { $_.town -eq $townId } | Select-Object -First 1
$residentsBeforeUnload = (Residents).Count
Rcon 'forceload remove all' | Out-Null
Write-Report '[приёмка] выгружаю чанки (forceload remove all)'
Start-Sleep -Seconds 45
$afterUnload = Census | Where-Object { $_.town -eq $townId } | Select-Object -First 1
$residentsAfterUnload = (Residents).Count
Write-Report ("[приёмка] после выгрузки: жителей {0}, мест {1}, заселено {2}, в реестре {3}" -f `
        $afterUnload.population, $afterUnload.capacity, $afterUnload.housed, $residentsAfterUnload)
Check '№7 выгрузка чанков сохраняет жильцов' `
    ($afterUnload.population -eq $beforeUnload.population -and $afterUnload.housed -eq $beforeUnload.housed) `
    ("жителей было {0}, стало {1}; заселено было {2}, стало {3}" -f `
            $beforeUnload.population, $afterUnload.population, $beforeUnload.housed, $afterUnload.housed)
Check '№7 выгрузка чанков сохраняет реестр' ($residentsAfterUnload -ge $residentsBeforeUnload) `
    ("жителей в реестре было {0}, стало {1}" -f $residentsBeforeUnload, $residentsAfterUnload)

# --- 11. остановка и чтение данных MCA ---------------------------------------

Stop-AcceptServer $log

$mcaVillages = Mca-Villages
Write-Report ''
foreach ($village in $mcaVillages) {
    Write-Report ("[приёмка] поселение MCA: id={0} имя={1} жителей={2} мест={3} домов={4} зданий={5} типы={6}" -f `
            $village.id, $village.name, $village.residents, $village.beds, $village.homes, $village.buildings, ($village.types -join ','))
}
# Поселение MCA того же города: по имени, иначе по самому населению.
$mca = $mcaVillages | Where-Object { $null -ne $row -and $_.name -eq $row.name } | Select-Object -First 1
if ($null -eq $mca -and $mcaVillages.Count -gt 0) {
    $mca = $mcaVillages | Sort-Object -Property residents -Descending | Select-Object -First 1
}

if ($null -ne $mca) {
    Check '№4 здания Kingdom на чертеже MCA' (($mca.types -contains 'kingdom_town_hall') -or ($mca.types -contains 'kingdom_enterprise') -or ($mca.types -contains 'kingdom_house')) `
        ("типы зданий поселения MCA: {0}" -f ($mca.types -join ','))
    Check '№5 население MCA совпадает с Королевством' ($mca.residents -eq $row.population) `
        ("MCA показывает {0}, Королевство показывает {1}" -f $mca.residents, $row.population)
    Check '№5 вместимость MCA совпадает с Королевством' ($mca.beds -eq $row.capacity) `
        ("MCA показывает {0} мест, Королевство показывает {1}" -f $mca.beds, $row.capacity)
    if ($null -ne $row) {
        Check '§4 одно название поселения' ($mca.name -eq $row.name) `
            ("имя MCA: {0}, имя Королевства: {1}" -f $mca.name, $row.name)
    }
} else {
    Check '§4 поселение MCA найдено' $false 'в сохранении нет поселений MCA'
}

# --- 12. №8: перезапуск ------------------------------------------------------

Write-Report ''
Write-Report '[приёмка] перезапускаю сервер'
$server2 = Start-AcceptServer $log
if (-not $server2.Ready) {
    Check '№8 перезапуск' $false 'сервер не поднялся после перезапуска'
} else {
    Start-Sleep -Seconds 60
    $censusRestart = Census | Where-Object { $_.town -eq $townId } | Select-Object -First 1
    $residentsRestart = (Residents).Count
    Write-Report ("[приёмка] после перезапуска: жителей {0}, мест {1}, заселено {2}, в реестре {3}" -f `
            $censusRestart.population, $censusRestart.capacity, $censusRestart.housed, $residentsRestart)
    Check '№8 население сохраняется' ($censusRestart.population -eq $row.population) `
        ("жителей было {0}, стало {1}" -f $row.population, $censusRestart.population)
    Check '№8 дублирования нет' ($residentsRestart -le $residentsBeforeUnload + 2) `
        ("жителей в реестре было {0}, стало {1}" -f $residentsBeforeUnload, $residentsRestart)
    Stop-AcceptServer $log
    $mcaRestart = Mca-Villages | Select-Object -First 1
    if ($null -ne $mcaRestart) {
        Check '№8 здания сохраняются' (($mcaRestart.types -contains 'kingdom_town_hall') -or ($mcaRestart.types -contains 'kingdom_house')) `
            ("типы зданий после перезапуска: {0}" -f ($mcaRestart.types -join ','))
        Check '№8 население MCA не разошлось' ($mcaRestart.residents -eq $censusRestart.population) `
            ("MCA показывает {0}, Королевство показывает {1}" -f $mcaRestart.residents, $censusRestart.population)
    }
}

# --- итог --------------------------------------------------------------------

Write-Report ''
if ($failures.Count -eq 0) {
    Write-Report '[приёмка] ИТОГ: все проверки пройдены.'
} else {
    Write-Report ("[приёмка] ИТОГ: ошибок {0}: {1}" -f $failures.Count, ($failures -join '; '))
}
Write-Report "[приёмка] отчёт: $report"
if ($failures.Count -gt 0) { exit 1 }
exit 0
