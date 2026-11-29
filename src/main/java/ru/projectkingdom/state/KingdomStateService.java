package ru.projectkingdom.state;

import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import ru.projectkingdom.administration.AdministrativePermissionService;
import ru.projectkingdom.administration.KingdomAdministrationData;
import ru.projectkingdom.npc.KingdomCivicsData;

/**
 * Операции государственного управления: основание, власть, должности,
 * гражданство, законы, отношения и присоединение поселений.
 *
 * <p>Деньги здесь не появляются: налоги и дань живут обязательствами, а
 * фактические платежи проходят через банковскую систему.
 */
public final class KingdomStateService {
    private KingdomStateService() {}

    /** Результат операции с сообщением для игрока. */
    public record Outcome(Result result, UUID stateId, String message) {
        public boolean ok() { return result == Result.OK; }
    }

    /** Коды результата. */
    public enum Result {
        OK("Готово."),
        NO_SERVER("Сервер недоступен."),
        NOT_A_PLAYER("Операция доступна только игроку."),
        NOT_AUTHORIZED("Недостаточно полномочий."),
        NOT_FOUNDER("Основать государство может только основатель или мэр поселения."),
        NO_TOWN("У вас нет поселения."),
        ALREADY_A_STATE("Поселение уже входит в государство."),
        NAME_TAKEN("Такое название государства уже занято."),
        BAD_NAME("Название должно быть от 1 до 48 символов."),
        NO_STATE("Государство не найдено."),
        ALREADY_RULER("Этот игрок уже правит другим государством."),
        NOT_CITIZEN("Сначала выдайте гражданство в этом государстве."),
        OFFICE_TAKEN("Должность уже занята."),
        NO_OFFICE("Должность не занята."),
        SAME_HOLDER("Игрок уже занимает эту должность."),
        INVALID_VALUE("Недопустимое значение закона."),
        SAME_RELATION("Отношение уже такое."),
        CITY_PERMISSION("Рядом есть город: нужно его разрешение."),
        NO_PERMISSION("Разрешение на эту точку не выдано или истекло."),
        ALREADY_BOUND("Поселение уже закреплено за этим городом."),
        NOT_OURS("Город не входит в это государство."),
        NO_CAPITAL("У государства нет столицы.");

        private final String message;
        Result(String message) { this.message = message; }
        public String message() { return message; }
    }

    // -------------------------------------------------------- основание

    /**
     * Основание государства.
     *
     * <p>Основатель должен быть основателем или мэром поселения, у которого
     * ещё нет государства. Это поселение становится столицей.
     */
    public static Outcome foundState(ServerPlayer player, String name) {
        if (player == null || player.getServer() == null) return fail(Result.NO_SERVER);
        var server = player.getServer();
        if (!server.isSameThread()) return fail(Result.NO_SERVER);
        var civics = KingdomCivicsData.get(server);
        var administration = KingdomAdministrationData.get(server);
        var town = civics.townOf(player.getUUID());
        if (town == null) return fail(Result.NO_TOWN);
        if (town.nation() != null) return fail(Result.ALREADY_A_STATE);
        UUID founder = administration.founder(town.id());
        boolean mayFound = player.getUUID().equals(founder) || player.getUUID().equals(town.mayor());
        if (!mayFound) return fail(Result.NOT_FOUNDER);
        String title = name == null ? "" : name.strip();
        if (title.isEmpty() || title.length() > 48) return fail(Result.BAD_NAME);
        var states = KingdomStateData.get(server);
        if (states.stateByName(title) != null) return fail(Result.NAME_TAKEN);

        long now = System.currentTimeMillis();
        UUID stateId = UUID.randomUUID();
        if (!states.createState(stateId, title, town.id(), player.getUUID(), "", now))
            return fail(Result.NAME_TAKEN);
        states.grantCitizenship(stateId, player.getUUID(), now);
        // The legacy civic registry keeps a mirror of the state with the same
        // identifier, so the old systems keep working with the same rights.
        civics.mirrorNation(stateId, title, player.getUUID());
        // The city of the founder enters the composition of the state.
        civics.setNation(town.id(), stateId);
        // The border of the state starts with the land of the capital.
        for (int page = 0; page < 64; page++) {
            var batch = civics.townPlots(town.id(), page, 32);
            if (batch.isEmpty()) break;
            for (var plot : batch)
                states.claimBorder(plot.dimension(), plot.x(), plot.z(), stateId);
            if (batch.size() < 32) break;
        }
        var directory = KingdomSettlementDirectory.get(server);
        var entry = directory.entry(directory.idAtChunk(
                firstPlotDimension(civics, town.id()), firstPlotX(civics, town.id()),
                firstPlotZ(civics, town.id())));
        if (entry != null) directory.attachState(entry.id(), stateId);
        administration.record(town.id(), player.getUUID(), null,
                "Основано государство «" + title + "»", player.level().getGameTime());
        return new Outcome(Result.OK, stateId, "Государство «" + title + "» основано. Вы — правитель, столица — "
                + town.name() + ".");
    }

    // ------------------------------------------------------------ власть

    /** Передача власти: только правитель, новый правитель — гражданин. */
    public static Outcome transferPower(ServerPlayer actor, UUID stateId, UUID newRuler) {
        if (actor == null || actor.getServer() == null) return fail(Result.NO_SERVER);
        var server = actor.getServer();
        var states = KingdomStateData.get(server);
        var state = states.stateById(stateId);
        if (state == null) return fail(Result.NO_STATE);
        if (!actor.getUUID().equals(state.ruler())) return fail(Result.NOT_AUTHORIZED);
        if (newRuler == null) return fail(Result.NOT_AUTHORIZED);
        if (!states.isCitizen(stateId, newRuler)) return fail(Result.NOT_CITIZEN);
        for (var other : states.states())
            if (newRuler.equals(other.ruler()) && !other.id().equals(stateId))
                return fail(Result.ALREADY_RULER);
        if (!states.transferPower(stateId, newRuler)) return fail(Result.NOT_AUTHORIZED);
        return new Outcome(Result.OK, stateId, "Власть государством передана новому правителю.");
    }

    /** Назначение чиновника. */
    public static Outcome appoint(ServerPlayer actor, UUID stateId, KingdomStateData.Office office,
                                  UUID holder) {
        if (actor == null || actor.getServer() == null) return fail(Result.NO_SERVER);
        var states = KingdomStateData.get(actor.getServer());
        if (states.stateById(stateId) == null) return fail(Result.NO_STATE);
        if (office == null || holder == null) return fail(Result.NOT_AUTHORIZED);
        if (!KingdomGovernanceRights.mayState(actor.getServer(), actor.getUUID(), stateId,
                KingdomGovernanceRights.Permission.APPOINT_OFFICIALS)) return fail(Result.NOT_AUTHORIZED);
        if (!states.isCitizen(stateId, holder)) return fail(Result.NOT_CITIZEN);
        if (!states.appointOffice(stateId, office, holder, System.currentTimeMillis()))
            return fail(Result.NOT_AUTHORIZED);
        // The office is really granted, so the journal of Avalon records it.
        ru.projectkingdom.quest.AvalonQuestHooks.recordVerified(actor.getServer(), holder,
                ru.projectkingdom.quest.AvalonQuestHooks.Fact.OFFICE_ASSIGNED);
        return new Outcome(Result.OK, stateId, office.title() + " назначен.");
    }

    /** Увольнение чиновника: полномочия отзываются немедленно. */
    public static Outcome dismiss(ServerPlayer actor, UUID stateId, KingdomStateData.Office office) {
        if (actor == null || actor.getServer() == null) return fail(Result.NO_SERVER);
        var states = KingdomStateData.get(actor.getServer());
        if (states.stateById(stateId) == null) return fail(Result.NO_STATE);
        if (office == null) return fail(Result.NO_OFFICE);
        if (!KingdomGovernanceRights.mayState(actor.getServer(), actor.getUUID(), stateId,
                KingdomGovernanceRights.Permission.APPOINT_OFFICIALS)) return fail(Result.NOT_AUTHORIZED);
        if (!states.dismissOffice(stateId, office)) return fail(Result.NO_OFFICE);
        return new Outcome(Result.OK, stateId, office.title() + " снят с должности.");
    }

    // ------------------------------------------------------- гражданство

    public static Outcome grantCitizenship(ServerPlayer actor, UUID stateId, UUID player) {
        if (actor == null || actor.getServer() == null) return fail(Result.NO_SERVER);
        var states = KingdomStateData.get(actor.getServer());
        if (states.stateById(stateId) == null) return fail(Result.NO_STATE);
        if (player == null) return fail(Result.NOT_AUTHORIZED);
        if (!KingdomGovernanceRights.mayState(actor.getServer(), actor.getUUID(), stateId,
                KingdomGovernanceRights.Permission.MANAGE_CITIZENSHIP)) return fail(Result.NOT_AUTHORIZED);
        states.grantCitizenship(stateId, player, System.currentTimeMillis());
        return new Outcome(Result.OK, stateId, "Гражданство выдано.");
    }

    public static Outcome revokeCitizenship(ServerPlayer actor, UUID stateId, UUID player) {
        if (actor == null || actor.getServer() == null) return fail(Result.NO_SERVER);
        var states = KingdomStateData.get(actor.getServer());
        if (states.stateById(stateId) == null) return fail(Result.NO_STATE);
        if (player == null) return fail(Result.NOT_AUTHORIZED);
        if (!KingdomGovernanceRights.mayState(actor.getServer(), actor.getUUID(), stateId,
                KingdomGovernanceRights.Permission.MANAGE_CITIZENSHIP)) return fail(Result.NOT_AUTHORIZED);
        states.revokeCitizenship(stateId, player);
        return new Outcome(Result.OK, stateId, "Гражданство отозвано, должности сняты.");
    }

    // ---------------------------------------------------------- законы

    public static Outcome setLaw(ServerPlayer actor, UUID stateId, KingdomStateLaws.Law law,
                                  String value) {
        if (actor == null || actor.getServer() == null) return fail(Result.NO_SERVER);
        var states = KingdomStateData.get(actor.getServer());
        if (states.stateById(stateId) == null) return fail(Result.NO_STATE);
        if (law == null || value == null) return fail(Result.INVALID_VALUE);
        if (!KingdomGovernanceRights.mayState(actor.getServer(), actor.getUUID(), stateId,
                KingdomGovernanceRights.Permission.SET_LAWS)) return fail(Result.NOT_AUTHORIZED);
        if (!states.setLaw(stateId, law, value, System.currentTimeMillis()))
            return fail(Result.INVALID_VALUE);
        return new Outcome(Result.OK, stateId, "Закон «" + law.title() + "» изменён.");
    }

    // -------------------------------------------------------- отношения

    public static Outcome setRelation(ServerPlayer actor, UUID stateId, UUID otherState,
                                      KingdomStateData.Relation relation) {
        if (actor == null || actor.getServer() == null) return fail(Result.NO_SERVER);
        var states = KingdomStateData.get(actor.getServer());
        if (states.stateById(stateId) == null) return fail(Result.NO_STATE);
        if (states.stateById(otherState) == null) return fail(Result.NO_STATE);
        if (relation == null) return fail(Result.INVALID_VALUE);
        if (!KingdomGovernanceRights.mayState(actor.getServer(), actor.getUUID(), stateId,
                KingdomGovernanceRights.Permission.DIPLOMACY)) return fail(Result.NOT_AUTHORIZED);
        if (states.relationKind(stateId, otherState) == relation) return fail(Result.SAME_RELATION);
        states.setRelation(stateId, otherState, relation, System.currentTimeMillis());
        return new Outcome(Result.OK, stateId, "Отношения установлены: " + relation.name() + ".");
    }

    // ------------------------------------------------------- поселения

    /** Присоединение города к государству или смена его принадлежности. */
    public static Outcome attachTown(ServerPlayer actor, UUID stateId, UUID townId) {
        if (actor == null || actor.getServer() == null) return fail(Result.NO_SERVER);
        var server = actor.getServer();
        var states = KingdomStateData.get(server);
        var civics = KingdomCivicsData.get(server);
        if (states.stateById(stateId) == null) return fail(Result.NO_STATE);
        var town = civics.townById(townId);
        if (town == null) return fail(Result.NO_TOWN);
        if (townId.equals(states.stateById(stateId).capitalTown())) return fail(Result.NOT_AUTHORIZED);
        if (!KingdomGovernanceRights.mayState(server, actor.getUUID(), stateId,
                KingdomGovernanceRights.Permission.MANAGE_CITIZENSHIP)) return fail(Result.NOT_AUTHORIZED);
        if (townId.equals(town.id()) && town.nation() != null && !town.nation().equals(stateId)) {
            // Changing the affiliation of a city is a decision of its own
            // mayor and of the state that receives it.
            if (!actor.getUUID().equals(town.mayor())) return fail(Result.NOT_AUTHORIZED);
        }
        civics.mirrorNation(stateId, states.stateById(stateId).name(),
                states.stateById(stateId).ruler());
        if (!civics.setNation(townId, stateId)) return fail(Result.ALREADY_BOUND);
        for (int page = 0; page < 64; page++) {
            var batch = civics.townPlots(townId, page, 32);
            if (batch.isEmpty()) break;
            for (var plot : batch) states.claimBorder(plot.dimension(), plot.x(), plot.z(), stateId);
            if (batch.size() < 32) break;
        }
        return new Outcome(Result.OK, stateId, "Город присоединён к государству.");
    }

    /** Выход города из государства. */
    public static Outcome detachTown(ServerPlayer actor, UUID stateId, UUID townId) {
        if (actor == null || actor.getServer() == null) return fail(Result.NO_SERVER);
        var server = actor.getServer();
        var states = KingdomStateData.get(server);
        var civics = KingdomCivicsData.get(server);
        var state = states.stateById(stateId);
        if (state == null) return fail(Result.NO_STATE);
        var town = civics.townById(townId);
        if (town == null) return fail(Result.NO_TOWN);
        if (townId.equals(state.capitalTown())) return fail(Result.NOT_AUTHORIZED);
        if (!actor.getUUID().equals(state.ruler()) && !actor.getUUID().equals(town.mayor()))
            return fail(Result.NOT_AUTHORIZED);
        civics.setNation(townId, null);
        for (int page = 0; page < 64; page++) {
            var batch = civics.townPlots(townId, page, 32);
            if (batch.isEmpty()) break;
            for (var plot : batch) states.releaseBorder(plot.dimension(), plot.x(), plot.z(), stateId);
            if (batch.size() < 32) break;
        }
        return new Outcome(Result.OK, stateId, "Город вышел из состава государства.");
    }

    /** Смена столицы. */
    public static Outcome setCapital(ServerPlayer actor, UUID stateId, UUID townId) {
        if (actor == null || actor.getServer() == null) return fail(Result.NO_SERVER);
        var server = actor.getServer();
        var states = KingdomStateData.get(server);
        var state = states.stateById(stateId);
        if (state == null) return fail(Result.NO_STATE);
        var civics = KingdomCivicsData.get(server);
        var town = civics.townById(townId);
        if (town == null) return fail(Result.NO_TOWN);
        if (!actor.getUUID().equals(state.ruler())) return fail(Result.NOT_AUTHORIZED);
        if (town.nation() == null || !town.nation().equals(stateId)) return fail(Result.NOT_OURS);
        if (!states.setCapital(stateId, townId)) return fail(Result.NOT_AUTHORIZED);
        return new Outcome(Result.OK, stateId, "Столица государства — " + town.name() + ".");
    }

    /** Герб государства: короткая строка-ключ, которую рисует интерфейс. */
    public static Outcome setCoatOfArms(ServerPlayer actor, UUID stateId, String coatOfArms) {
        if (actor == null || actor.getServer() == null) return fail(Result.NO_SERVER);
        var states = KingdomStateData.get(actor.getServer());
        var state = states.stateById(stateId);
        if (state == null) return fail(Result.NO_STATE);
        if (!actor.getUUID().equals(state.ruler())) return fail(Result.NOT_AUTHORIZED);
        if (coatOfArms != null && coatOfArms.length() > 64) return fail(Result.INVALID_VALUE);
        if (!states.setCoatOfArms(stateId, coatOfArms)) return fail(Result.INVALID_VALUE);
        return new Outcome(Result.OK, stateId, "Герб государства обновлён.");
    }

    /** Переименование государства. */
    public static Outcome renameState(ServerPlayer actor, UUID stateId, String name) {
        if (actor == null || actor.getServer() == null) return fail(Result.NO_SERVER);
        var states = KingdomStateData.get(actor.getServer());
        var state = states.stateById(stateId);
        if (state == null) return fail(Result.NO_STATE);
        if (!actor.getUUID().equals(state.ruler())) return fail(Result.NOT_AUTHORIZED);
        if (!states.renameState(stateId, name)) return fail(Result.NAME_TAKEN);
        return new Outcome(Result.OK, stateId, "Название государства изменено.");
    }

    // -------------------------------------------- основание поселения

    /**
     * Нужно ли разрешение города для основания поселения в этой точке.
     *
     * <p>На достаточном удалении разрешение не требуется: обязанность дани
     * сохраняется, но препятствия основанию нет.
     */
    public static boolean cityPermissionRequired(MinecraftServer server, String dimension,
                                                  int chunkX, int chunkZ) {
        if (server == null || dimension == null) return false;
        var settings = KingdomSettlementGrowthSettings.get(server);
        int distance = settings.cityPermissionDistance();
        if (distance <= 0) return false;
        var civics = KingdomCivicsData.get(server);
        for (var town : civics.towns())
            for (int page = 0; page < 64; page++) {
                var batch = civics.townPlots(town.id(), page, 32);
                if (batch.isEmpty()) break;
                for (var plot : batch) {
                    if (!plot.dimension().equals(dimension)) continue;
                    if (Math.abs((long) plot.x() - chunkX) <= distance
                            && Math.abs((long) plot.z() - chunkZ) <= distance) return true;
                }
                if (batch.size() < 32) break;
            }
        return false;
    }

    /** Ближайший город, чьё разрешение требуется. */
    public static UUID nearestCity(MinecraftServer server, String dimension, int chunkX, int chunkZ) {
        if (server == null || dimension == null) return null;
        var settings = KingdomSettlementGrowthSettings.get(server);
        int distance = settings.cityPermissionDistance();
        UUID best = null;
        long bestDistance = Long.MAX_VALUE;
        var civics = KingdomCivicsData.get(server);
        for (var town : civics.towns())
            for (int page = 0; page < 64; page++) {
                var batch = civics.townPlots(town.id(), page, 32);
                if (batch.isEmpty()) break;
                for (var plot : batch) {
                    if (!plot.dimension().equals(dimension)) continue;
                    long d = Math.abs((long) plot.x() - chunkX) + Math.abs((long) plot.z() - chunkZ);
                    if (d <= distance && d < bestDistance) { bestDistance = d; best = town.id(); }
                }
                if (batch.size() < 32) break;
            }
        return best;
    }

    /** Проверка разрешения на основание поселения. */
    public static Outcome checkFoundingPermission(ServerPlayer player, String dimension,
                                                  int chunkX, int chunkZ) {
        if (player == null || player.getServer() == null) return fail(Result.NO_SERVER);
        if (!cityPermissionRequired(player.getServer(), dimension, chunkX, chunkZ))
            return new Outcome(Result.OK, null, "Разрешение города не требуется.");
        var permissions = KingdomSettlementPermissions.get(player.getServer());
        if (permissions.validFor(player.getUUID(), dimension, chunkX, chunkZ,
                System.currentTimeMillis()) != null)
            return new Outcome(Result.OK, null, "Разрешение города получено.");
        return fail(Result.CITY_PERMISSION);
    }

    /** Выдача разрешения на основание поселения администрацией города. */
    public static Outcome issueFoundingPermission(ServerPlayer actor, UUID holder, String dimension,
                                                  int chunkX, int chunkZ, long durationMillis) {
        if (actor == null || actor.getServer() == null) return fail(Result.NO_SERVER);
        var server = actor.getServer();
        var civics = KingdomCivicsData.get(server);
        var administration = KingdomAdministrationData.get(server);
        var town = civics.townOf(actor.getUUID());
        if (town == null) return fail(Result.NO_TOWN);
        UUID founder = administration.founder(town.id());
        if (!actor.getUUID().equals(founder) && !actor.getUUID().equals(town.mayor()))
            return fail(Result.NOT_AUTHORIZED);
        if (holder == null || dimension == null) return fail(Result.NOT_AUTHORIZED);
        var permission = KingdomSettlementPermissions.get(server)
                .issue(actor.getUUID(), holder, dimension, chunkX, chunkZ,
                        System.currentTimeMillis(), durationMillis);
        if (permission == null) return fail(Result.NOT_AUTHORIZED);
        return new Outcome(Result.OK, null, "Разрешение на основание поселения выдано.");
    }

    // --------------------------------------------------------- служебное

    private static Outcome fail(Result result) {
        return new Outcome(result, null, result.message());
    }

    private static String firstPlotDimension(KingdomCivicsData civics, UUID townId) {
        for (int page = 0; page < 64; page++) {
            var batch = civics.townPlots(townId, page, 32);
            if (batch.isEmpty()) return null;
            return batch.get(0).dimension();
        }
        return null;
    }

    private static int firstPlotX(KingdomCivicsData civics, UUID townId) {
        for (int page = 0; page < 64; page++) {
            var batch = civics.townPlots(townId, page, 32);
            if (batch.isEmpty()) return 0;
            return batch.get(0).x();
        }
        return 0;
    }

    private static int firstPlotZ(KingdomCivicsData civics, UUID townId) {
        for (int page = 0; page < 64; page++) {
            var batch = civics.townPlots(townId, page, 32);
            if (batch.isEmpty()) return 0;
            return batch.get(0).z();
        }
        return 0;
    }

    /** Проверка основателя: используется в найме и найме служебных операций. */
    public static boolean isFounder(MinecraftServer server, UUID actor, UUID townId) {
        if (server == null || actor == null || townId == null) return false;
        return actor.equals(KingdomAdministrationData.get(server).founder(townId));
    }

    /** Проверка мэра или основателя. */
    public static boolean isMayorOrFounder(MinecraftServer server, UUID actor, UUID townId) {
        if (server == null || actor == null || townId == null) return false;
        var civics = KingdomCivicsData.get(server);
        var town = civics.townById(townId);
        if (town == null) return false;
        return actor.equals(town.mayor()) || isFounder(server, actor, townId)
                || AdministrativePermissionService.mayPerformFounderOnly(actor,
                        KingdomAdministrationData.get(server).founder(townId));
    }
}
