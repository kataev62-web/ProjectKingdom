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

# --- содержимое склада и блоки мира ------------------------------------------

function Chest-Items([int]$x, [int]$y, [int]$z) {
    $out = Rcon "execute in minecraft:overworld positioned $x $y $z run data get block $x $y $z Items"
    if ($out -match 'Items:\s*\[(.*)\]') { return $matches[1] }
    return $out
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
function Put-Personal([string]$uuid, [int]$slot, [string]$item, [int]$count) {
    foreach ($kind in @('mca:male_villager', 'mca:female_villager', 'minecraft:villager')) {
        $answer = Rcon ("execute in minecraft:overworld as @e[type={0}] run data get entity @s UUID" -f $kind)
        if ($answer -notmatch [regex]::Escape($uuid)) { continue }
        $out = Rcon ("item replace entity @e[type={0},limit=1] container.{1} with {2} {3}" -f $kind, $slot, $item, $count)
        Write-Report ("  > личное {0} x{1} жителю {2} => {3}" -f $item, $count, $uuid, $out)
        return $true
    }
    Write-Report ("  > личное {0} x{1} жителю {2} => сущность не найдена" -f $item, $count, $uuid)
    return $false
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

$content = Get-Content $properties -Raw
$content = [regex]::Replace($content, '(?m)^level-name=.*$', "level-name=$AcceptName")
Set-Content -Path $properties -Value $content -Encoding ASCII -NoNewline
Write-Report "[приёмка] level-name=$AcceptName"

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
    Start-Sleep -Seconds 10

    # --- 6. №1 назначение склада ----------------------------------------------
    $lumberStatus = Worker-Status $lumber
    $minerStatus = Worker-Status $miner
    Write-Report ("[приёмка] лесоруб: {0}" -f $lumberStatus)
    Write-Report ("[приёмка] шахтёр: {0}" -f $minerStatus)
    $accessOk = ($lumberStatus -notmatch 'Нет доступа к назначенным складам') `
        -and ($lumberStatus -notmatch 'Склад предприятия не назначен') `
        -and ($minerStatus -notmatch 'Нет доступа к назначенным складам') `
        -and ($minerStatus -notmatch 'Склад предприятия не назначен')
    Check '№1 назначение склада' $accessOk `
        ("лесоруб: {0} | шахтёр: {1}" -f $lumberStatus, $minerStatus)

    # Настоящий инструмент на настоящем складе сырья лесоруба.
    Put-Item $lumberStore.raw.x $lumberStore.raw.y $lumberStore.raw.z 0 $axe 1 | Out-Null
    Put-Item $minerStore.raw.x $minerStore.raw.y $minerStore.raw.z 0 $beam 32 | Out-Null
    # Личное имущество жителя: еда не должна попасть на склад предприятия.
    Put-Personal $workers[$lumber].uuid 0 $bread 4 | Out-Null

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
    while ((Get-Date) -lt $deadline) {
        Start-Sleep -Seconds 30
        $lumberStatus = Worker-Status $lumber
        $minerStatus = Worker-Status $miner
        $lumberItems = Chest-Items $lumberStore.raw.x $lumberStore.raw.y $lumberStore.raw.z
        $lumberDone = Chest-Items $lumberStore.finished.x $lumberStore.finished.y $lumberStore.finished.z
        $minerDone = Chest-Items $minerStore.finished.x $minerStore.finished.y $minerStore.finished.z
        Write-Report ("  > {0} | лесоруб: {1}" -f (Get-Date -Format 'HH:mm:ss'), $lumberStatus)
        Write-Report ("  > шахтёр: {0}" -f $minerStatus)
        Write-Report ("  > склад сырья лесоруба: {0}" -f $lumberItems)
        Write-Report ("  > склад продукции лесоруба: {0}" -f $lumberDone)
        Write-Report ("  > склад продукции шахтёра: {0}" -f $minerDone)
        if ($lumberItems -notmatch [regex]::Escape($axe)) { $axeTaken = $true }
        if ($lumberDone -match 'tfc:wood/log/') { $lumberWood = $true }
        if ($minerDone -match 'tfc:') { $minerOre = $true }
        if ($lumberDone -match 'minecraft:bread') { $personalLeak = $true }
        if ($lumberStatus -match 'Рубит|Срублено|Топор') { $lumberWork = $true }
        if ($minerStatus -match 'Добывает|балк|креплен') { $minerWork = $true }
        if ($axeTaken -and $lumberWood -and $minerOre -and -not $personalLeak) { break }
    }

    Check '№2 получение инструментов' $axeTaken `
        ("топор {0} взят лесорубом со склада сырья" -f $axe)
    Check '№3 работа шахтёра' ($minerWork -and $minerOre) `
        ("состояние: {0} | продукция шахтёра: {1}" -f $minerStatus, $minerDone)
    Check '№4 работа лесоруба' ($lumberWork -and $lumberWood) `
        ("состояние: {0} | продукция лесоруба: {1}" -f $lumberStatus, $lumberDone)
    Check '№6 личное имущество' (-not $personalLeak) `
        ("хлеб в складе продукции: {0}" -f $personalLeak)

    # --- 8. №5 пополнение склада ---------------------------------------------
    Write-Report ''
    Write-Report "[приёмка] опустошаю склад сырья лесоруба"
    Clear-Chest $lumberStore.raw.x $lumberStore.raw.y $lumberStore.raw.z
    $starved = $false
    $starveDeadline = (Get-Date).AddSeconds(240)
    while ((Get-Date) -lt $starveDeadline) {
        Start-Sleep -Seconds 20
        $lumberStatus = Worker-Status $lumber
        Write-Report ("  > лесоруб без материалов: {0}" -f $lumberStatus)
        if ($lumberStatus -match 'Нет подходящего топора|нет нужных материалов|Нет прав|Склад предприятия') {
            $starved = $true
            break
        }
    }
    Check '№5a причина остановки названа' $starved ("состояние: {0}" -f $lumberStatus)
    Put-Item $lumberStore.raw.x $lumberStore.raw.y $lumberStore.raw.z 0 $axe 1 | Out-Null
    $resumed = $false
    $resumeDeadline = (Get-Date).AddSeconds(300)
    while ((Get-Date) -lt $resumeDeadline) {
        Start-Sleep -Seconds 20
        $lumberStatus = Worker-Status $lumber
        Write-Report ("  > лесоруб после пополнения: {0}" -f $lumberStatus)
        if ($lumberStatus -match 'Рубит|Срублено|Идёт за топором') { $resumed = $true; break }
    }
    Check '№5b работа возобновилась после пополнения' $resumed ("состояние: {0}" -f $lumberStatus)

    # --- 9. №7 перезапуск мира -----------------------------------------------
    Write-Report ''
    Write-Report "[приёмка] перезапускаю мир"
    Stop-AcceptServer $log
    $server = Start-AcceptServer $log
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
        $works = $statusAfter -notmatch 'Нет доступа к назначенным складам' `
            -and $statusAfter -notmatch 'Склад предприятия не назначен'
        Check '№7 работа продолжается после перезапуска' $works ("состояние: {0}" -f $statusAfter)
    }
} catch {
    Check 'приёмка без исключений' $false $_.Exception.Message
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
