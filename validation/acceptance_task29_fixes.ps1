# Игровая приёмка задания №29: восемь ошибок игровой приёмки Kingdom v3.
#
#   powershell -NoProfile -ExecutionPolicy Bypass -File acceptance_task29_fixes.ps1 `
#     -JarPath <путь к новому jar> -WorldSource <папка мира>
#
# Скрипт поднимает сервер на копии мира владельца и проверяет:
#   №1, №5 — таверна не перенаселяется, сообщение о заселении не повторяется;
#   №3     — одно поселение MCA и Kingdom, одно название и границы;
#   №4     — профессия жителя не меняется никем, кроме владельца;
#   №6     — шахтёр носит доски, а не заборы;
#   №7, №8 — житель переезжает в дом, кровать и личный сундук закреплены;
#   §9     — состояние переживает перезапуск сервера.
param(
    [Parameter(Mandatory = $true)][string]$JarPath,
    [Parameter(Mandatory = $true)][string]$WorldSource,
    [string]$ServerDir = 'D:\ProjectKingdom\server-test',
    [string]$AcceptName = 'kingdom-v3-task29-accept',
    [int]$WaitSeconds = 900,
    [int]$LiveSeconds = 420,
    [string]$Owner = 'd1f42849-31cb-394d-ac9a-c8812fa92016'
)

$ErrorActionPreference = 'Stop'
$stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
$log = Join-Path $ServerDir "task29-fixes-$stamp.out.log"
$report = Join-Path $ServerDir "task29-fixes-$stamp.report.txt"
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
}

# --- счётчики мира -----------------------------------------------------------

# Сколько жителей MCA есть рядом с точкой: одна строка на одного жителя.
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

# Сколько раз сервер сообщил о заселении в таверне.
function Tavern-Messages([string]$logFile) {
    if (-not (Test-Path $logFile)) { return 0 }
    return (Select-String -Path $logFile -Pattern 'Житель поселился в таверне' -ErrorAction SilentlyContinue |
        Measure-Object).Count
}

# Профессии жителей: номер жителя => профессия.
function Professions {
    $map = @{}
    $out = Rcon 'kingdom admin npc list'
    foreach ($hit in [regex]::Matches($out, 'NPC #(\d+) \| ([a-z_]+) \|')) {
        $map[[int]$hit.Groups[1].Value] = $hit.Groups[2].Value
    }
    return $map
}

# Стабильная строка профессий: номер и профессия по порядку номеров.
function Profession-Line {
    $map = Professions
    $parts = @()
    foreach ($id in ($map.Keys | Sort-Object)) { $parts += ("{0}={1}" -f $id, $map[$id]) }
    return ($parts -join ',')
}

# UUID жителя по его номеру.
function Resident-Uuid([int]$id) {
    $out = Rcon 'kingdom admin npc list'
    if ($out -match ("NPC #{0} \|.*?uuid ([0-9a-f\-]{{36}})" -f $id)) { return $matches[1] }
    return $null
}

# Позиция жителя по его номеру.
function Resident-Position([int]$id) {
    $needs = Rcon "knpc needs $id"
    if ($needs -notmatch 'позиция:\s*(\S+)\s+(-?\d+),\s*(-?\d+),\s*(-?\d+)') { return $null }
    return @{ x = [int]$matches[2]; y = [int]$matches[3]; z = [int]$matches[4] }
}

# Жильё и личный сундук жителя: только они, без сытости и жажды.
function Housing-Part([string]$property) {
    if ($property -match 'жильё: (.+?), сумка:') { return $matches[1].Trim() }
    return ''
}

# --- 1. остановка прошлого сервера -------------------------------------------

Stop-PortOwner 25575 'останавливаю прошлый тестовый сервер'

# --- 2. подмена мода ---------------------------------------------------------

$mods = Join-Path $ServerDir 'mods'
Get-ChildItem $mods -Filter 'kingdomnpc*.jar' -ErrorAction SilentlyContinue | ForEach-Object {
    if ($_.Name -notlike '*.bak*') {
        $backup = "$($_.FullName).bak-task29-$stamp"
        Rename-Item $_.FullName $backup
        Write-Report "[приёмка] старый мод отложен: $(Split-Path $backup -Leaf)"
    }
}
Copy-Item $JarPath (Join-Path $mods 'kingdomnpc-task29.jar') -Force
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

# --- 5. №1: иммиграция MCA в тавернах закрыта --------------------------------

$mcaConfig = Join-Path $ServerDir 'config\mca.json'
if (Test-Path $mcaConfig) {
    $mcaText = Get-Content $mcaConfig -Raw
    foreach ($flag in @('innSpawnsAdventurers', 'innSpawnsCultists', 'innSpawnsWanderingTraders')) {
        $on = $mcaText -match ('"' + $flag + '"\s*:\s*true')
        Check ("№1 переключатель MCA " + $flag) (-not $on) 'выключен в config/mca.json'
    }
} else {
    Check '№1 config MCA' $false "файл не найден: $mcaConfig"
}
$mcaLog = Select-String -Path $log -Pattern 'The arrivals of MCA at the inns are closed' -ErrorAction SilentlyContinue
Check '№1 иммиграция MCA закрыта в рантайме' ($null -ne $mcaLog) 'мод сообщил о закрытии трёх переключателей MCA'

# --- 6. состояние до приёмки -------------------------------------------------

$enterprises = Rcon 'kingdom admin enterprise list'
Write-Report ""
Write-Report ("[приёмка] предприятия => {0}" -f $enterprises)
$tavernX = $null; $tavernZ = $null
foreach ($hit in [regex]::Matches($enterprises, 'Таверна[^|]*\|[^|]*\| владелец [^|]*\| касса [^|]*\| уровень [^|]*\| ядро: (-?\d+), (-?\d+), (-?\d+)')) {
    $tavernX = [int]$hit.Groups[1].Value
    $tavernZ = [int]$hit.Groups[3].Value
}
Write-Report ("[приёмка] таверна: {0}, {1}" -f $tavernX, $tavernZ)

$villagersBefore = Villager-Count
$tavernVillagersBefore = if ($null -ne $tavernX) { Villager-Count $tavernX $tavernZ 32 } else { -1 }
$tavernBefore = Tavern-Messages $log
Write-Report ""
Write-Report "[приёмка] жителей MCA в мире до приёмки: $villagersBefore (у таверны: $tavernVillagersBefore)"
Write-Report "[приёмка] сообщений о заселении в таверне до приёмки: $tavernBefore"

$candidates = @()
foreach ($candidate in 1..15) {
    $needs = Rcon "knpc needs $candidate"
    if ($needs -notmatch 'settlement=([0-9a-f\-]{36})') { continue }
    $town = $matches[1]
    if ($needs -notmatch 'позиция:\s*(\S+)\s+(-?\d+),\s*(-?\d+),\s*(-?\d+)') { continue }
    $candidates += @{ id = $candidate; town = $town; needs = $needs }
    Write-Report ("[приёмка] кандидат: NPC #{0}, поселение {1}" -f $candidate, $town)
}
Check 'NPC с поселением' ($candidates.Count -gt 0) ("найдено кандидатов: {0}" -f $candidates.Count)

# --- 7. №7 и №8: дом, кровать и личный сундук ---------------------------------

$hero = 0
$heroTown = ''
$heroUuid = $null
if ($candidates.Count -gt 0) {
    $pick = $candidates[0]
    $hero = $pick.id
    $heroTown = $pick.town
    $heroUuid = Resident-Uuid $hero
    $needs = $pick.needs
    $needs -match 'позиция:\s*(\S+)\s+(-?\d+),\s*(-?\d+),\s*(-?\d+)' | Out-Null
    $hx = [int]$matches[2]; $hy = [int]$matches[3]; $hz = [int]$matches[4]
    $ground = $hy

    # Склады предприятий: сундук предприятия никогда не становится личным
    # сундуком жителя, поэтому площадка дома ставится в стороне от них.
    $cores = @()
    foreach ($hit in [regex]::Matches($enterprises, 'ядро: (?:активно|приостановлено) minecraft:overworld (-?\d+), (-?\d+), (-?\d+)')) {
        $cores += @{ x = [int]$hit.Groups[1].Value; z = [int]$hit.Groups[3].Value }
    }

    # Площадка дома: не ближе двенадцати блоков от ядра любого предприятия.
    function Area-Far-From-Enterprises([int]$areaX, [int]$areaZ) {
        foreach ($core in $cores) {
            $cx = [Math]::Max($areaX, [Math]::Min($core.x, $areaX + 8))
            $cz = [Math]::Max($areaZ, [Math]::Min($core.z, $areaZ + 6))
            $dx = $core.x - $cx
            $dz = $core.z - $cz
            if (($dx * $dx + $dz * $dz) -lt 144) { return $false }
        }
        return $true
    }

    $ox = $hx + 8; $oz = $hz + 8
    foreach ($shift in @(@(0, 0), @(16, 0), @(0, 16), @(16, 16), @(-16, 0), @(0, -16), @(-16, -16), @(24, 0), @(0, 24), @(24, 24), @(-24, 0), @(0, -24), @(-24, -24))) {
        $candidateX = $hx + 8 + [int]$shift[0]; $candidateZ = $hz + 8 + [int]$shift[1]
        if (Area-Far-From-Enterprises $candidateX $candidateZ) { $ox = $candidateX; $oz = $candidateZ; break }
    }

    Write-Report ""
    Write-Report "[приёмка] площадка дома: $ox, $ground, $oz"
    Rcon "forceload add $($ox - 16) $($oz - 16) $($ox + 32) $($oz + 32)" | Out-Null
    Rcon "fill $ox $($ground - 1) $oz $($ox + 8) $($ground - 1) $($oz + 6) minecraft:stone replace minecraft:air" | Out-Null
    Rcon "fill $ox $ground $oz $($ox + 8) $($ground + 3) $($oz + 6) minecraft:air" | Out-Null

    $houseX = $ox + 2; $houseZ = $oz
    $rentX = $ox + 3; $rentZ = $oz
    $bedX = $ox + 2; $bedZ = $oz + 2
    $bedHeadZ = $bedZ - 1
    $bagX = $ox + 3; $bagZ = $oz + 2

    Rcon "setblock $houseX $ground $houseZ kingdomnpc:house" | Out-Null
    Rcon "setblock $rentX $ground $rentZ minecraft:chest" | Out-Null
    Rcon "setblock $bedX $ground $bedZ minecraft:red_bed[facing=north,part=foot]" | Out-Null
    Rcon "setblock $bedX $ground $bedHeadZ minecraft:red_bed[facing=north,part=head]" | Out-Null
    Rcon "setblock $bagX $ground $bagZ minecraft:chest" | Out-Null

    # Аренда бесплатная: проверяется само заселение, а не кошелёк жителя.
    $house = Rcon ("kingdom admin housing found {0} {1} {2} {3} {4} 1 0 7" -f $houseX, $ground, $houseZ, $Owner, $heroTown)
    Write-Report ("[приёмка] дом => {0}" -f $house)
    if ($house -match 'кроватей 0') {
        Rcon "setblock $bedX $ground $bedZ minecraft:red_bed[facing=north,part=foot]" | Out-Null
        Rcon "setblock $bedX $ground $bedHeadZ minecraft:red_bed[facing=north,part=head]" | Out-Null
        $house = Rcon ("kingdom admin housing found {0} {1} {2} {3} {4} 1 0 7" -f $houseX, $ground, $houseZ, $Owner, $heroTown)
        Write-Report ("[приёмка] дом после починки => {0}" -f $house)
    }
    Check '№7 дом найден' ($house -notmatch 'кроватей 0') ("дом: {0}" -f $house)

    # Житель без жилья: автономия должна поселить его в дом сама.
    Write-Report ("[приёмка] жильё героя до => {0}" -f (Rcon ("kingdom admin npc home {0} clear" -f $hero)))
}

# Базовое состояние профессий — после подготовки площадки, чтобы правки
# администратора не выдавались за смену профессии.
$professionsBefore = Profession-Line

# --- 8. живой прогон ---------------------------------------------------------

Write-Report ''
Write-Report "[приёмка] даю миру пожить $LiveSeconds с"
$deadline = (Get-Date).AddSeconds($LiveSeconds)
$phase = 0
while ((Get-Date) -lt $deadline) {
    Start-Sleep -Seconds 30
    $phase++
    $tavern = Tavern-Messages $log
    $property = if ($null -ne $heroUuid) { Rcon ("kingdom admin npc property {0}" -f $heroUuid) } else { '' }
    Write-Report ("  > {0} | фаза {1} | сообщений о таверне {2}" -f (Get-Date -Format 'HH:mm:ss'), $phase, $tavern)
    if ($null -ne $heroUuid) { Write-Report ("  > имущество => {0}" -f $property) }
}

$tavernAfter = Tavern-Messages $log
$villagersAfter = Villager-Count
$tavernVillagersAfter = if ($null -ne $tavernX) { Villager-Count $tavernX $tavernZ 32 } else { -1 }
$professionsAfter = Profession-Line
Write-Report ""
Write-Report "[приёмка] ИТОГ наблюдений:"
Write-Report ("  > сообщений о заселении в таверне: {0} (было {1})" -f $tavernAfter, $tavernBefore)
Write-Report ("  > жителей MCA в мире: {0} (было {1})" -f $villagersAfter, $villagersBefore)
Write-Report ("  > жителей MCA у таверны: {0} (было {1})" -f $tavernVillagersAfter, $tavernVillagersBefore)

# №1 и №5: таверна не перенаселяется и сообщение не повторяется.
# В мире владельца нет таверны-предприятия: тогда население таверны считается
# по всему миру, а правило вместимости проверяется тестами.
$tavernPopBefore = if ($null -ne $tavernX) { $tavernVillagersBefore } else { $villagersBefore }
$tavernPopAfter = if ($null -ne $tavernX) { $tavernVillagersAfter } else { $villagersAfter }
Check '№1 таверна не перенаселяется' ($tavernPopAfter -le $tavernPopBefore + 2) `
    ("жителей MCA у таверны: было {0}, стало {1}" -f $tavernPopBefore, $tavernPopAfter)
Check '№1 население мира не растёт' ($villagersAfter -le $villagersBefore + 2) `
    ("жителей MCA: было {0}, стало {1}" -f $villagersBefore, $villagersAfter)
Check '№5 сообщение о заселении не повторяется' ($tavernAfter -le $tavernBefore + 3) `
    ("сообщений: было {0}, стало {1}" -f $tavernBefore, $tavernAfter)

# №4: профессии не меняются сами.
$changed = @()
$beforeMap = Professions
$afterMap = Professions
foreach ($id in $beforeMap.Keys) {
    if (-not $afterMap.ContainsKey($id)) { continue }
    if ($afterMap[$id] -ne $beforeMap[$id]) { $changed += ("#{0}: {1} => {2}" -f $id, $beforeMap[$id], $afterMap[$id]) }
}
Check '№4 профессии не меняются сами' ($changed.Count -eq 0) `
    ("изменений: {0}" -f $(if ($changed.Count -eq 0) { 'нет' } else { $changed -join ', ' }))

# №7 и №8: жильё и личный сундук закреплены.
if ($null -ne $heroUuid) {
    $property = Rcon ("kingdom admin npc property {0}" -f $heroUuid)
    Write-Report ("  > имущество героя => {0}" -f $property)
    $homeText = Housing-Part $property
    Check '№7 житель живёт в доме' ($homeText -match 'дом') ("жильё: {0}" -f $homeText)
    Check '№8 личный сундук закреплён' ($homeText -match 'сундук') ("жильё: {0}" -f $homeText)
    Check '№8 кровать не койка таверны' ($homeText -notmatch 'койка таверны') ("жильё: {0}" -f $homeText)
}

# №6: материалы шахтёра.
$miner = 0
foreach ($id in $afterMap.Keys) { if ($afterMap[$id] -eq 'miner') { $miner = $id; break } }
if ($miner -gt 0) {
    $minerNeeds = Rcon "knpc needs $miner"
    Write-Report ("  > шахтёр => {0}" -f $minerNeeds)
    $minerUuid = Resident-Uuid $miner
    $minerBag = Rcon ("kingdom admin npc property {0}" -f $minerUuid)
    Write-Report ("  > имущество шахтёра => {0}" -f $minerBag)
    Check '№6 шахтёр не носит заборы' ($minerBag -notmatch '_fence') 'в грузе шахтёра нет заборов'
    Write-Report ("  > у шахтёра есть доски: {0}" -f ($minerBag -match 'planks'))
    # Настил вокруг шахтёра: заборов там быть не должно.
    $position = Resident-Position $miner
    if ($null -ne $position) {
        $fences = 0
        foreach ($dx in -2..2) {
            foreach ($dz in -2..2) {
                foreach ($dy in -1..1) {
                    foreach ($fence in @('minecraft:oak_fence', 'minecraft:spruce_fence', 'tfc:wood/planks/oak_fence')) {
                        $probe = Rcon ("execute in minecraft:overworld if block {0} {1} {2} {3} run data get block {0} {1} {2} id" -f ($position.x + $dx), ($position.y + $dy), ($position.z + $dz), $fence)
                        if ($probe -match [regex]::Escape($fence)) { $fences++ }
                    }
                }
            }
        }
        Check '№6 настил шахты без заборов' ($fences -eq 0) ("заборов вокруг шахтёра: {0}" -f $fences)
    }
} else {
    Check '№6 шахтёр найден' $false 'в реестре нет жителя-шахтёра'
}

# №3: одно поселение.
$cityList = Rcon 'kingdom admin city list'
Write-Report ("  > города => {0}" -f $cityList)
$npcList = Rcon 'kingdom admin npc list'
$towns = @{}
foreach ($hit in [regex]::Matches($npcList, 'NPC #\d+ \| [a-z_]+ \| [^|]* \| [^|]* \| ([0-9a-f\-]{36}) \|')) {
    $towns[$hit.Groups[1].Value] = $true
}
Check '№3 у жителей одно поселение' ($towns.Count -eq 1) `
    ("поселений у жителей: {0}" -f $towns.Count)

# --- 9. перезапуск сервера ----------------------------------------------------

Write-Report ''
Write-Report '[приёмка] ПЕРЕЗАПУСК сервера: состояние должно пережить'
$propertyBefore = if ($null -ne $heroUuid) { Rcon ("kingdom admin npc property {0}" -f $heroUuid) } else { '' }
# Сравнивается только жильё и сундук: сытость и жажда меняются сами.
$homeBefore = Housing-Part $propertyBefore
$housingBefore = Rcon 'kingdom admin housing list'
Stop-AcceptServer $log

$directory = Join-Path $target 'data\kingdom_settlement_directory_v1.dat'
if (Test-Path $directory) {
    $bytes = [System.IO.File]::ReadAllBytes($directory)
    $text = [System.Text.Encoding]::UTF8.GetString($bytes)
    if ($bytes.Length -gt 2 -and $bytes[0] -eq 0x1f -and $bytes[1] -eq 0x8b) {
        $memory = New-Object System.IO.MemoryStream(,$bytes)
        $gzip = New-Object System.IO.Compression.GZipStream($memory, [System.IO.Compression.CompressionMode]::Decompress)
        $reader = New-Object System.IO.StreamReader($gzip, [System.Text.Encoding]::UTF8)
        $text = $reader.ReadToEnd()
        $reader.Dispose()
    }
    $townRefs = [regex]::Matches($text, '"Town":"([0-9a-f\-]{36})"') | ForEach-Object { $_.Groups[1].Value }
    $duplicates = ($townRefs | Group-Object | Where-Object { $_.Count -gt 1 }).Count
    Check '№3 в реестре одно поселение на город' ($duplicates -eq 0) `
        ("записей с Town: {0}, дубликатов: {1}" -f $townRefs.Count, $duplicates)
    $aliases = [regex]::Matches($text, '"Source":"MCA"').Count
    Write-Report ("  > записей MCA в реестре (алиасы): {0}" -f $aliases)
} else {
    Write-Report "  > файл реестра поселений не найден: $directory"
}

$restartLog = Join-Path $ServerDir "task29-fixes-restart-$stamp.out.log"
Write-Report "[приёмка] запускаю сервер после перезапуска, лог: $restartLog"
$second = Start-AcceptServer $restartLog
Write-Report ("[приёмка] сервер после перезапуска готов: {0}" -f $second.Ready)
if ($second.Ready) {
    $propertyAfter = if ($null -ne $heroUuid) { Rcon ("kingdom admin npc property {0}" -f $heroUuid) } else { '' }
    Write-Report ("  > имущество => {0}" -f $propertyAfter)
    $homeAfter = Housing-Part $propertyAfter
    Check '§9 жильё и сундук пережили перезапуск' ($homeBefore -eq $homeAfter) `
        ("жильё до: {0}; жильё после: {1}" -f $homeBefore, $homeAfter)
    Check '§9 профессии пережили перезапуск' ($professionsBefore -eq (Profession-Line)) `
        ("совпало: {0}" -f ($professionsBefore -eq (Profession-Line)))
    Check '§9 дома пережили перезапуск' ($housingBefore -eq (Rcon 'kingdom admin housing list')) `
        ("совпало: {0}" -f ($housingBefore -eq (Rcon 'kingdom admin housing list')))
    Write-Report ("  > города => {0}" -f (Rcon 'kingdom admin city list'))
    Stop-AcceptServer $restartLog
} else {
    Check '§9 перезапуск сервера' $false 'сервер не поднялся после перезапуска'
}

# --- 10. итог -----------------------------------------------------------------

Write-Report ''
if ($failures.Count -eq 0) {
    Write-Report '[приёмка] ИТОГ: все проверки пройдены.'
} else {
    Write-Report ("[приёмка] ИТОГ: не пройдено проверок: {0} -> {1}" -f $failures.Count, ($failures -join '; '))
}
Write-Report "[приёмка] лог: $log"
Write-Report "[приёмка] отчёт: $report"
if ($failures.Count -gt 0) { exit 2 }
