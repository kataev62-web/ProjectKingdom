# Интеграционные интерфейсы: государства, территории и управление

Ветка `minimax-cloud/state-territory-v2`, база `main` = `407f68f3`.
Пакет `ru.projectkingdom.state`.

Документ описывает серверные данные и операции, которые доступны другим
исполнителям (экономика, склады, MCA, Living Villages) и интерфейсу книги.

## 1. Что не трогается

Системы банков, монет, кошельков, складов, касс предприятий, производственных
профессий, поведения NPC, генерации мира, лаунчера, боевого ИИ и логистики
**не изменялись**. Государственные деньги не хранятся в новом месте: казначейство
государства — это резерв столицы внутри банковской системы
(`KingdomAdministrationData.treasuryReserve`), второго денежного хранилища нет.

## 2. Постоянное хранилище

| Класс | SavedData | Что хранит |
|---|---|---|
| `KingdomStateData` | `kingdom_states_v1` | государства, должности, гражданство, законы, отношения, обязательства, границы |
| `KingdomSettlementDirectory` | `kingdom_settlement_directory_v1` | единый реестр поселений: постоянный ID, внешние привязки, население, здания, границы |
| `KingdomSettlementGrowthSettings` | `kingdom_settlement_growth_settings_v1` | размеры территорий по уровням, расстояния разрешений, ставка налога по умолчанию, мирный режим |
| `KingdomSettlementPermissions` | `kingdom_settlement_permissions_v1` | разрешения на основание поселения рядом с городом |
| `KingdomStateTaxation` | `kingdom_taxation_v1` | ставки налогов городов |

Все операции проверяются до первой записи: операция применяется целиком либо
не меняет ничего.

## 3. Государства

```java
KingdomStateData states = KingdomStateData.get(server);
states.createState(id, name, capitalTown, ruler, coatOfArms, now);
states.transferPower(stateId, newRuler);          // новый правитель обязан быть гражданином
states.appointOffice(stateId, Office.CHANCELLOR, holder, now);
states.dismissOffice(stateId, Office.CHANCELLOR);  // права отзываются немедленно
states.grantCitizenship(stateId, player, now);
states.revokeCitizenship(stateId, player);        // вместе с должностями
states.setLaw(stateId, Law.LAND_USE, "RESTRICTED", now);
states.setRelation(stateId, otherStateId, Relation.WAR, now);
states.claimBorder(dimension, chunkX, chunkZ, stateId); // чужой чанк не перехватывается
```

Высокоуровневые операции с проверкой полномочий — `KingdomStateService`:
`foundState`, `transferPower`, `appoint`, `dismiss`, `grantCitizenship`,
`revokeCitizenship`, `setLaw`, `setRelation`, `attachTown`, `detachTown`,
`setCapital`, `setCoatOfArms`, `renameState`.

## 4. Единый реестр поселений

Каждое поселение — Kingdom, MCA, Living Villages, Townstead — получает один
постоянный идентификатор (`UUID`), который не меняется при пересоздании.

```java
KingdomSettlementDirectory directory = KingdomSettlementDirectory.get(server);
// Поселение Kingdom: идентификатор города и есть постоянный идентификатор.
directory.register(townId, name, dimension, chunkX, chunkZ, townId, now);
// Внешнее поселение: вызывающий код (интеграция MCA или Living Villages)
// приносит только идентификатор и положение.
directory.bindExternal(Source.MCA, "mca:42", "Деревня", dimension, x, z, townId, now);
// Синхронизация данных от интеграции:
directory.reportPopulation(settlementId, 12);
directory.reportBuildings(settlementId, 5);
directory.reportBorders(settlementId, List.of("minecraft:overworld|1|1"));
```

Ограничения реестра: одно внешнее поселение не регистрируется дважды, на одном
чанке не может стоять два поселения, один город закрепляется за одним
поселением. Внутреннее поведение MCA и Living Villages не меняется.

## 5. Развитие поселений

Размеры территорий настраиваются на сервере:

```java
KingdomSettlementGrowthSettings settings = KingdomSettlementGrowthSettings.get(server);
settings.territoryChunks(Rank.HAMLET);    // 64 чанка по умолчанию
settings.setTerritoryChunks(Rank.CITY, 512);
settings.setCityPermissionDistance(4);    // ближе — нужно разрешение города
settings.setStatePermissionDistance(8);
```

При повышении уровня ратуши территория растёт сама
(`KingdomSettlementExpansion.apply`). Расширение только добавляет свободные
чанки: чужая земля не перехватывается, жители, здания, предприятия, договоры и
имущество сохраняются.

## 6. Земельные участки

Действующий реестр участков и договоров аренды — `KingdomCivicsData`
(`offerLease`, `canAcceptLease`, `acceptLease`, `canRenewLease`, `renewLease`,
`surrenderLease`, `clearExpiredLease`, `assessExpiredLease`,
`recordLeaseDebtPayment`). Земля не продаётся навсегда: срок договора
обязателен, просрочка становится задолженностью, новый договор не стирает старый
долг.

Добавлено: `KingdomCivicsData.plot(String dimension, int chunkX, int chunkZ)` —
поиск участка без обращения к уровню, и `KingdomCivicsData.setNation` — смена
государственной принадлежности города без потери имущества.

## 7. Налоги и дань

```java
KingdomStateTaxation taxation = KingdomStateTaxation.get(server);
taxation.setCityRate(townId, 150);                 // промилле, ноль разрешён
taxation.effectiveRate(civics, states, townId);
taxation.assessTribute(server, stateId, debtorTown, creditor, copper, dueAt, Delivery.CARAVAN);
taxation.confirmPayment(server, obligationId);     // только после фактической оплаты
```

Способы доставки: `Delivery.CARAVAN` (собственный обоз) и
`Delivery.ROYAL_COLLECTOR` (королевский сборщик). Монеты не перемещаются между
казнами: служба записывает обязательство и подтверждает уже состоявшуюся оплату.

## 8. Безопасность территории

```java
KingdomTerritorySafety.setExceptionSource(new KingdomTerritorySafety.ExceptionSource() {
    @Override public boolean allowsHostileSpawn(ServerLevel level, BlockPos pos) { ... }
    @Override public boolean allowsAttack(ServerLevel level, Entity target) { ... }
});
```

По умолчанию в мирное время на территории города запрещён враждебный спавн и
нападения на игроков и мирных жителей; нападения на скот и хозяйственный забой
разрешены. Исключения для войн, осад и преступлений не утверждены: подключаются
через интерфейс, решение за их пределами не принимается.

## 9. Полномочия

```java
KingdomGovernanceRights.mayState(states, actor, stateId, Permission.SET_LAWS);
KingdomGovernanceRights.mayTown(civics, administration, actor, townId, Permission.MANAGE_LAND);
KingdomGovernanceRights.rolesOf(server, actor);
```

Полномочия вычисляются из живых данных при каждом обращении и не кэшируются,
поэтому снятие с должности отзывает их немедленно.

## 10. Интерфейс для книги и карт

```java
KingdomGovernanceApi.state(server, stateId);          // данные государства
KingdomGovernanceApi.settlement(server, townId);      // данные поселения
KingdomGovernanceApi.settlements(server);              // список поселений
KingdomGovernanceApi.leases(server, dimension);        // карта аренды
KingdomGovernanceApi.borders(server, dimension);       // карта границ
KingdomGovernanceApi.plots(server, townId);            // земельный интерфейс
KingdomGovernanceApi.cityMembers(server, townId);      // жители и должности
KingdomGovernanceApi.stateOffices(server, stateId);    // должности государства
KingdomGovernanceApi.landStatus(server, dimension, x, z);
```

Визуальная часть вкладки «Государство» и картографический движок — отдельная
работа; сервер отдаёт готовые модели данных.

## 11. Команды

`/kstate info | list | settlements | found <имя> | name <имя> | ruler <игрок> | appoint <должность> <игрок> |
dismiss <должность> | citizen add|remove <игрок> | law <ЗАКОН> <значение> | tax <промилле> |
relation <государство> <отношение> | cities | permit <игрок> | obligations | land <x> <z>`

Чтение (`list`, `settlements`, `info`, `obligations`) работает из консоли
сервера, изменение — только от игрока.

## 12. Миграция

`KingdomStateMigration.migrate(server)` переносит существующие королевства и
города в новую модель: идентификаторы сохраняются, жители, земля, договоры и
имущество остаются на местах. Миграция идемпотентна и выполняется один раз при
старте сервера (`KingdomStateMaintenance.migrate`). Результат пишется в журнал
сервера: `Kingdom state migration: 0 states, 0 settlements, 0 border chunks` —
значит, переносить было нечего, данные уже в новой модели.

