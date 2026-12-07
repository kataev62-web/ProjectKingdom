# Kingdom Engine — серверное ядро Project Kingdom

Kingdom Engine — гибридное ядро игры: **Rust** считает, планирует и симулирует общество,
**Java 17 / Forge** остаётся единственным исполнителем в мире Minecraft. Обмен — асинхронный,
по протоколу **gRPC** (protobuf, `kingdom.v1`).

```
┌──────────────────────┐   observations (что уже есть в мире)   ┌────────────────────────┐
│  Java 17 / Forge     │ ─────────────────────────────────────▶ │  Kingdom Engine (Rust) │
│  kingdomnpc          │                                         │  • NPC, профессии      │
│  • трогает миры       │ ◀───────────────────────────────────── │  • домохозяйства      │
│  • проверяет планы    │   plans (что нужно сделать) + acks      │  • предприятия        │
│  • исполняет вручную  │                                         │  • экономика, банки    │
└──────────────────────┘                                         │  • торговля, логистика │
                                                                │  • поселения, гос-ва  │
                                                                │  • фоновая симуляция  │
                                                                │  • хранение и миграции │
                                                                └────────────────────────┘
```

## Принципы, зашитые в код

1. **Minecraft — источник достоверных данных.** Движок знает только то, что мод сообщил
   наблюдениями. Ничего не существует «по умолчанию».
2. **Rust планирует, Java исполняет.** План — это намерение; мод проверяет условия и отвечает
   подтверждением (`PlanAck`). Неподтверждённый план считается невыполненным.
3. **Запрет виртуальной добычи.** Деньги и предметы не создаются: `Ledger::credit`/`debit`
   требуют *физическое подтверждение* (идентификатор наблюдения), иначе операция отклоняется.
   `Ledger::transfer` не меняет совокупную денежную массу.
4. **Защита от дублирования.** У каждого плана стабильный `dedup_key`; реестр планов не выдаёт
   один и тот же ключ дважды, а мод дополнительно сверяет `plan_id` при подтверждении.
5. **Сохранение миров.** Состояние движка лежит рядом с сервером в `kingdom-engine-data`
   (`snapshot.json` + `journal.jsonl`), версионируется и мигрируется. Мир Minecraft не меняется.
6. **Отказоустойчивость.** Мод не блокируется на движке: все вызовы асинхронные, при обрыве
   моста игра работает как раньше, а состояние движка восстанавливается при следующем старте.

## Состав репозитория

| Путь | Назначение |
|---|---|
| `engine/proto/kingdom/v1/kingdom_engine.proto` | протокол gRPC (описание всех сообщений и методов) |
| `engine/crates/kingdom-engine-core` | доменная модель, 11 подсистем, хранение, миграции, потоки заданий |
| `engine/crates/kingdom-engine-proto` | сгенерированные prost/tonic-типы и преобразования в доменную модель |
| `engine/crates/kingdom-engine-server` | бинарник `kingdom-engine` (gRPC-сервер, headless-симуляция, снапшоты, миграции) |
| `engine/config/engine.toml` | пример конфигурации сервера движка |
| `engine/scripts/*.ps1` | сборка и запуск под Windows (PowerShell 5.1) |
| `src/main/java/ru/projectkingdom/engine` | Java-мост: gRPC-клиент, сбор наблюдений, исполнение планов |

## Подсистемы ядра

| Подсистема | Файл | Что делает |
|---|---|---|
| Фоновая симуляция | `systems/background.rs` | планирование вне загруженных чанков, карта нагрузки по чанкам |
| Население | `systems/population.rs` | домохозяйства, рождаемость, взросление, наследование |
| NPC | `systems/npc.rs` | потребности, характер, способности, расписание, решения |
| Профессии | `systems/professions.rs` | планирование работы, смены, производственные задания |
| Предприятия | `systems/enterprise.rs` | производство, сотрудники, развитие, управление |
| Экономика | `systems/economy.rs` | почасовая зарплата, цены, налоги, доходы и расходы |
| Банки | `systems/bank.rs` | вклады, кредиты, резервы, банкротства |
| Торговля | `systems/trade.rs` | спрос, предложение, покупки и продажи |
| Логистика | `systems/logistics.rs` | склады, маршруты, сухопутные и морские перевозки |
| Поселения | `systems/settlement.rs` | население, территория, строительство, развитие |
| Государства | `systems/nation.rs` | управление, казна, налоги, дипломатия |

Дополнительно: `storage.rs` (сохранение, восстановление, миграции схемы), `perf.rs` (очереди
заданий, пул потоков, балансировка нагрузки), `ledger.rs` (бухгалтерия денег), `api.rs` (фасад).

## Сборка

Требуется Rust (stable) и protoc.

```powershell
# Linux / macOS
cd engine
cargo build --release
cargo test

# Windows (PowerShell 5.1)
powershell -NoProfile -ExecutionPolicy Bypass -File engine\scripts\build.ps1
```

`protoc` берётся из переменной окружения `PROTOC`; если она не задана, используется `protoc` из
PATH.

### Сборки для Windows и Linux

Скрипты сборки кладут готовые бинарники в `engine/dist/<target>/<profile>/`.

```powershell
# Windows: своя платформа
powershell -NoProfile -ExecutionPolicy Bypass -File engine\scripts\build.ps1 -Release

# Windows: обе платформы сразу (нужен rustup target add x86_64-unknown-linux-gnu)
powershell -NoProfile -ExecutionPolicy Bypass -File engine\scripts\build.ps1 -Release -All

# Linux: своя платформа и обе сразу
engine/scripts/build.sh --release
engine/scripts/build.sh --release --all
```

Требования к целям:

| Цель | Что нужно |
|---|---|
| `x86_64-pc-windows-msvc` | Visual Studio Build Tools (MSVC) — на Windows ставится вместе с rustup |
| `x86_64-unknown-linux-gnu` | `rustup target add x86_64-unknown-linux-gnu` и линкер (`x86_64-linux-gnu-gcc`); сборка прямо на Linux не требует ничего дополнительно |

Каталог сборки можно увести на другой диск через `CARGO_TARGET_DIR` (параметр `-TargetDir`
у скрипта PowerShell) — это важно, когда на системном диске мало места.

## Запуск

```powershell
# 1. Подготовить конфигурацию
Copy-Item engine\config\engine.toml .\engine.toml

# 2. Запустить движок
.\engine\target\release\kingdom-engine.exe --config .\engine.toml serve
```

Движок слушает `127.0.0.1:50051` (по умолчанию) и пишет состояние в каталог `kingdom-engine-data`.

Полезные подкоманды:

```powershell
kingdom-engine --config .\engine.toml simulate --ticks 1000 --verbose   # headless-прогон
kingdom-engine --config .\engine.toml snapshot --out state.json         # выгрузка состояния
kingdom-engine --config .\engine.toml import --file state.json          # загрузка состояния
kingdom-engine --config .\engine.toml migrate --target 3                # миграция схемы
kingdom-engine --version                                                # версия бинарника
```

## Связка с модом

1. Мод читает `config/kingdom-engine.properties` в каталоге сервера:

   ```properties
   engine.enabled=true
   engine.host=127.0.0.1
   engine.port=50051
   engine.observeIntervalTicks=100
   engine.planIntervalTicks=50
   engine.requestTimeoutMillis=5000
   ```

2. При старте сервера мод поднимает мост (`KingdomEngineIntegration`), каждые
   `observeIntervalTicks` отправляет наблюдения, каждые `planIntervalTicks` запрашивает планы и
   выполняет их на серверном потоке.
3. Состояние моста: команда `/engine status` (уровень OP 2).

Мост **выключен по умолчанию**: без `engine.enabled=true` мод ведёт себя ровно как раньше.

### Какие планы мод исполняет сейчас

| План | Поведение в моде |
|---|---|
| `ASSIGN_WORK` | жителю назначается задание и рабочее место; требуется нужный инструмент и живой NPC |
| `DELIVER_GOODS` | грузчик сам идёт к складу-отправителю, берёт товар и несёт его на склад-получатель; движок не перемещает предметы между складами |
| `PAY_WAGE` | монеты физически переходят из кассы предприятия в личное хранилище жителя; если зарплата уже начислена в расчётной книге мода, платёж отклоняется, чтобы одна и та же работа не была оплачена дважды |
| остальные виды | подтверждаются как «исполнение в моде ещё не поддержано» — движок видит отказ и корректирует модель |

### Имена счетов и идемпотентность

Мод и ядро используют одни и те же имена счетов бухгалтерии:

| Счёт | Кто владеет |
|---|---|
| `enterprise:<id>:cash` | касса предприятия |
| `settlement:<id>:treasury` | казна поселения |
| `nation:<id>:treasury` | казна государства |
| `npc:<id>` | кошелёк жителя |

Журнал исполненных планов (`kingdom_engine_plan_journal_v1`) хранится в мире вместе с остальными
данными мода: план, который уже исполнен в мире, не исполняется второй раз — в том числе после
перезапуска сервера. В журнал попадают только те планы, которые действительно применены, поэтому
отклонённый платёж или отказ доставки можно повторить позже.


Описание протокола: [`engine/docs/PROTOCOL_RU.md`](docs/PROTOCOL_RU.md).
