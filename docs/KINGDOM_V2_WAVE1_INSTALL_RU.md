# Project Kingdom v2 — установка первой волны

## 1. Что ставится

| Артефакт | Что это | Куда |
|---|---|---|
| `kingdomnpc-<версия>.jar` | сборка мода Project Kingdom (сервер + клиент) | `mods/` клиента и `mods/` сервера |
| `Project_Kingdom_RU.zip` | ресурс-пак русификации | `resourcepacks/` клиента |
| `kingdom_schematics/` | 48 строительных схем каталога | `<мир>/data/kingdom_schematics` |
| `docs/KINGDOM_V2_WAVE1_ACCEPTANCE_RU.md` | сценарий приёмки владельцем | для проверки |

## 2. Требования

* Minecraft 1.20.1
* Forge 47.4.10
* Java 17

## 3. Обязательные моды и версии

Мод требует Forge и Minecraft. Остальные моды нужны для полного набора механик волны;
версии — те, что проверены на изолированном сервере.

| Мод | Версия | Зачем |
|---|---|---|
| TerraFirmaCraft | 3.2.26 | настоящий металл для монетного двора Avalon, физическая добыча |
| Minecraft Comes Alive | 7.7.1-beta.5 | жители MCA, семьи, расписание, инвентарь |
| Ancient Warfare | 0.2.9 | переводы пака RU, караваны |
| Create | 6.0.8 | инфраструктура и транспорт |
| Firmalife | 2.1.28 | агропроизводство |
| Small Ships | 2.0.1 | морская доставка |
| Recruits | 1.15.2 | военная система (следующий этап) |
| Townstead | 0.8.0 | внешние поселения |
| MineColonies Conversations / Crime / Reputation | 1.8.2 / 0.7.7 / 0.6.2 | репутация и разговоры MCA |
| Structurize | 1.0.818 | строительство |
| Patchouli | 1.20.1-85 | книги |
| WorldEdit | 7.2.15 | формат схем каталога |
| GeckoLib | 4.8.6 | анимации существ |
| Architectury | 9.2.14 | обязателен для части модов |
| Legendary Survival Overhaul | 2.4.7 | болезни и голод |
| Domum Ornamentum | 1.0.304 | декор |
| Voice Chat | 2.6.24 | голоса NPC |
| Xaero's Minimap / World Map | 26.6.0 / 1.47.0 | карты |
| WTHIT | 8.21.1 | подсветка |
| Embeddium | 0.3.31 | производительность |
| Chunky | 1.3.146 | прегенерация |
| Axiomata | 0.1.0-beta.10 | освещение |
| AstikorCart Redux | 1.2.5 | тележки |
| Currents of Trade | 1.0.7 | торговля |
| Animal Feeder Plus | 1.2.0 | животные |
| TFC Gen Viewer / Groomer | 1.2.1 / 0.2.4 | инструменты TFC |
| siegeworks | 0.1.0-beta.11 | осады |
| badpackets | 0.4.3 | оптимизация сети |
| mcaconversations / multipiston | — | вспомогательные |

Полный проверенный список — 38 JAR в `mods/` изолированного сервера.

## 4. Установка

### 4.1 Мод

1. Остановить клиент и сервер.
2. Положить `kingdomnpc-<версия>.jar` в `mods/` клиента и в `mods/` сервера.
3. Один и тот же JAR на клиенте и на сервере: сетевой протокол мода строгий.

Проверка целостности сборки (PowerShell):

```powershell
Get-FileHash D:\ProjectKingdom\release\kingdomnpc-0.1.0-stage0-voice3.3.jar -Algorithm SHA256
```

Ожидается `4479a49b6992b21fc04024b0ee6e7566ba695488a34b07eddebb646597016c1d`.

### 4.2 Ресурс-пак

```powershell
python localization\install_ru.py build --output D:\ProjectKingdom\release\Project_Kingdom_RU.zip
python localization\install_ru.py install --game-dir D:\ProjectKingdom\game
```

Скрипт проверяет `pack_format` (15), раскладывает пак в `<game>/resourcepacks`,
ставит `lang:ru_ru` в `options.txt`, добавляет пак в `resourcePacks` и сохраняет
`options.txt.before-project-kingdom-ru`.

Проверка покрытия переводов по установленным модам:

```powershell
python localization\install_ru.py audit --mods D:\ProjectKingdom\game\mods --output D:\ProjectKingdom\release\ru-audit.json
```

### 4.3 Каталог строительных проектов

Сервер должен быть выключен.

```powershell
python design\building_catalog_v2\install_catalog.py --world D:\ProjectKingdom\server\world
```

Скрипт проверит 48 схем (статическая валидация), разложит их в
`<мир>/data/kingdom_schematics` и не перезапишет уже установленные файлы. Перед
установкой в мир рекомендуется сначала запустить проверку без `--world`:

```powershell
python design\building_catalog_v2\install_catalog.py
```

### 4.4 Миграция существующего мира

Миграция выполняется сама при первом запуске сервера после установки:

* старые королевства и города переносятся в новую модель государств
  (`KingdomStateMigration`, идемпотентно, один раз);
* старые вклады городского банка переносятся в банковскую сеть
  (`KingdomBankBridge.importLegacy`) — **только** те, которые реально покрыты монетами
  в сейфе; остальные остаются в архиве требований и по-прежнему сверяются управляющим;
* расширение территории при повышении уровня ратуши работает само.

Резерв копии мира перед первым запуском обязателен.

## 5. Проверка после установки

В консоли сервера:

```
/knpc mint stats
/knpc bank stats
/knpc enterprise tier
/kstate list
```

Ожидаемое: ненулевые числа резервов и обязательств в `/knpc bank stats`, список
государств в `/kstate list`.

Если сервер отвечает на первую команду «Unknown or incomplete command», повторите её:
при загрузке Forge команды модов регистрируются одновременно с первыми тиками, и
консольная команда может прийти раньше регистрации дерева команд. На рабочем
сервере повторная команда выполняется нормально.
