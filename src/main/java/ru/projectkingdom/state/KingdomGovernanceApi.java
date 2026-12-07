package ru.projectkingdom.state;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import ru.projectkingdom.administration.KingdomAdministrationData;
import ru.projectkingdom.npc.KingdomCivicsData;
import ru.projectkingdom.npc.KingdomTerritories;

/**
 * Серверные данные и операции для вкладки «Государство» книги Kingdom,
 * управления поселением, карт границ и карт аренды.
 *
 * <p>Класс отдаёт готовые модели данных и операции. Визуальная часть и
 * картографический движок — отдельная работа; здесь только то, что сервер
 * готов отдать интерфейсу.
 */
public final class KingdomGovernanceApi {
    private KingdomGovernanceApi() {}

    /** Представление государства. */
    public record StateView(UUID id, String name, UUID ruler, UUID capitalTown, String capitalName,
                            String coatOfArms, int citizens, int cities, int borderChunks,
                            long treasuryReserve, List<String> offices, Map<String, String> laws,
                            List<KingdomStateData.Relation> wars) {}

    /** Представление поселения. */
    public record SettlementView(UUID townId, String name, UUID mayor, UUID stateId, String stateName,
                                 String rank, int plots, int residents, int leases, int debts,
                                 int taxRate, UUID settlementId, boolean external) {}

    /** Представление аренды для карты. */
    public record LeaseView(String dimension, int chunkX, int chunkZ, UUID tenant, UUID landlord,
                            long paidCopper, long expiresAt) {}

    /** Представление границы для карты. */
    public record BorderView(String dimension, int chunkX, int chunkZ, UUID stateId) {}

    /** Государство игрока. */
    public static UUID stateOf(MinecraftServer server, UUID player) {
        if (server == null || player == null) return null;
        var states = KingdomStateData.get(server);
        for (var state : states.states()) if (state.ruler().equals(player)) return state.id();
        for (var state : states.states()) if (states.offices(state.id()).stream().anyMatch(o -> o.holder().equals(player))) return state.id();
        var town = KingdomCivicsData.get(server).townOf(player);
        if (town != null && states.stateById(town.nation()) != null) return town.nation();
        for (var state : states.states()) if (states.isCitizen(state.id(), player)) return state.id();
        return town == null ? null : town.nation();
    }

    /** Данные государства для интерфейса. */
    public static StateView state(MinecraftServer server, UUID stateId) {
        if (server == null || stateId == null) return null;
        var states = KingdomStateData.get(server);
        var state = states.stateById(stateId);
        if (state == null) return null;
        var civics = KingdomCivicsData.get(server);
        var administration = KingdomAdministrationData.get(server);
        var capital = civics.townById(state.capitalTown());
        List<String> offices = new ArrayList<>();
        for (var office : states.offices(stateId))
            offices.add(office.office().title() + ": " + nameOf(server, office.holder()));
        Map<String, String> laws = new LinkedHashMap<>();
        for (var law : KingdomStateLaws.Law.values())
            laws.put(law.title(), states.lawValue(stateId, law));
        int cities = 0;
        for (var town : civics.towns()) if (stateId.equals(town.nation())) cities++;
        List<KingdomStateData.Relation> wars = new ArrayList<>();
        for (var relation : states.relations(stateId))
            if (relation.relation() == KingdomStateData.Relation.WAR) wars.add(relation.relation());
        // The treasury of the state is the reserve of the capital: there is no
        // second money store.
        long reserve = state.capitalTown() == null ? 0
                : administration.treasuryReserve(state.capitalTown());
        return new StateView(stateId, state.name(), state.ruler(), state.capitalTown(),
                capital == null ? "—" : capital.name(), state.coatOfArms(),
                states.citizens(stateId).size(), cities, states.borderSize(stateId), reserve,
                List.copyOf(offices), Map.copyOf(laws), List.copyOf(wars));
    }

    /** Данные поселения для интерфейса. */
    public static SettlementView settlement(MinecraftServer server, UUID townId) {
        if (server == null || townId == null) return null;
        var civics = KingdomCivicsData.get(server);
        var town = civics.townById(townId);
        if (town == null) return null;
        var directory = KingdomSettlementDirectory.get(server);
        var ranks = ru.projectkingdom.settlement.KingdomSettlementRanks.get(server);
        int plots = 0, leases = 0;
        for (int page = 0; page < 64; page++) {
            var batch = civics.townPlots(townId, page, 32);
            if (batch.isEmpty()) break;
            plots += batch.size();
            for (var plot : batch)
                if (civics.leaseContract(plot.dimension(), plot.x(), plot.z()) != null) leases++;
            if (batch.size() < 32) break;
        }
        var state = town.nation() == null ? null : KingdomStateData.get(server).stateById(town.nation());
        var taxation = KingdomStateTaxation.get(server);
        var debts = KingdomStateTaxation.get(server).debtsOf(server, townId).size();
        // The permanent identifier comes from the registry of the town itself.
        // The chunk index is only a fallback for a settlement that is not
        // registered yet.
        var entry = directory.entry(townId);
        UUID settlementId = entry != null ? entry.id()
                : directory.idAtChunk(dimensionOf(civics, townId), chunkXOf(civics, townId),
                        chunkZOf(civics, townId));
        // A settlement is external when another mod owns it.
        boolean external = entry != null && entry.source() != KingdomSettlementDirectory.Source.KINGDOM;
        return new SettlementView(townId, town.name(), town.mayor(), town.nation(),
                state == null ? "—" : state.name(),
                ranks.current(townId, ru.projectkingdom.settlement.KingdomSettlementGrowth.Rank.HAMLET).title(),
                plots, ru.projectkingdom.settlement.KingdomTavernImmigration.countResidents(server, townId),
                leases, debts, taxation.effectiveRate(server, townId), settlementId, external);
    }

    /** Все поселения сервера для интерфейса. */
    public static List<SettlementView> settlements(MinecraftServer server) {
        List<SettlementView> result = new ArrayList<>();
        if (server == null) return result;
        var civics = KingdomCivicsData.get(server);
        for (var town : civics.towns()) {
            var view = settlement(server, town.id());
            if (view != null) result.add(view);
        }
        return List.copyOf(result);
    }

    /** Аренды измерения для карты аренды. */
    public static List<LeaseView> leases(MinecraftServer server, String dimension) {
        List<LeaseView> result = new ArrayList<>();
        if (server == null || dimension == null) return result;
        var civics = KingdomCivicsData.get(server);
        for (var town : civics.towns())
            for (int page = 0; page < 64; page++) {
                var batch = civics.townPlots(town.id(), page, 32);
                if (batch.isEmpty()) break;
                for (var plot : batch) {
                    if (!plot.dimension().equals(dimension)) continue;
                    var contract = civics.leaseContract(plot.dimension(), plot.x(), plot.z());
                    if (contract == null) continue;
                    result.add(new LeaseView(plot.dimension(), plot.x(), plot.z(),
                            contract.tenant(), contract.landlord(), contract.paidCopper(),
                            contract.expiresAt()));
                }
                if (batch.size() < 32) break;
            }
        return List.copyOf(result);
    }

    /** Границы государств измерения для карты. */
    public static List<BorderView> borders(MinecraftServer server, String dimension) {
        List<BorderView> result = new ArrayList<>();
        if (server == null || dimension == null) return result;
        var states = KingdomStateData.get(server);
        for (var state : states.states())
            for (var border : states.borders(state.id()))
                if (border.dimension().equals(dimension))
                    result.add(new BorderView(border.dimension(), border.x(), border.z(),
                            border.stateId()));
        return List.copyOf(result);
    }

    /** Участки города с их зоной и арендаторами — для земельного интерфейса. */
    public static List<KingdomCivicsData.Plot> plots(MinecraftServer server, UUID townId) {
        if (server == null || townId == null) return List.of();
        var civics = KingdomCivicsData.get(server);
        List<KingdomCivicsData.Plot> result = new ArrayList<>();
        for (int page = 0; page < 64; page++) {
            var batch = civics.townPlots(townId, page, 32);
            if (batch.isEmpty()) break;
            result.addAll(batch);
            if (batch.size() < 32) break;
        }
        return List.copyOf(result);
    }

    /** Жители города с их муниципальными должностями — для интерфейса ратуши. */
    public static Map<String, String> cityMembers(MinecraftServer server, UUID townId) {
        Map<String, String> result = new LinkedHashMap<>();
        if (server == null || townId == null) return result;
        var civics = KingdomCivicsData.get(server);
        var administration = KingdomAdministrationData.get(server);
        for (int page = 0; page < 64; page++) {
            var batch = civics.townMembers(townId, page, 32);
            if (batch.isEmpty()) break;
            for (UUID member : batch) {
                var roles = administration.roles(townId, member);
                result.put(nameOf(server, member), roles == null || roles.isEmpty()
                        ? "житель" : String.join(", ", roles.stream().map(Enum::name).toList()));
            }
            if (batch.size() < 32) break;
        }
        return result;
    }

    /** Должности государства с их держателями — для вкладки «Государство». */
    public static Map<String, String> stateOffices(MinecraftServer server, UUID stateId) {
        Map<String, String> result = new LinkedHashMap<>();
        if (server == null || stateId == null) return result;
        var states = KingdomStateData.get(server);
        for (var office : states.offices(stateId))
            result.put(office.office().title(), nameOf(server, office.holder()));
        return result;
    }

    /** Владелец участка по чанку: город, арендатор или свободный участок. */
    public static String landStatus(MinecraftServer server, String dimension, int chunkX, int chunkZ) {
        if (server == null) return "—";
        var civics = KingdomCivicsData.get(server);
        var plot = civics.plot(dimension, chunkX, chunkZ);
        if (plot == null) return "Свободный участок";
        var town = civics.townById(plot.town());
        String city = town == null ? "—" : town.name();
        if (plot.tenant() != null) return city + " (арендатор " + nameOf(server, plot.tenant()) + ")";
        var legacy = KingdomTerritories.get(server).legacyClaimOwner(dimension, chunkX, chunkZ);
        return city + " (муниципальный участок)"
                + (legacy != null ? "" : " [вне реестра территорий]");
    }

    /** Имя участника: имя игрока или название поселения. */
    public static String nameOf(MinecraftServer server, UUID actor) {
        if (server == null || actor == null) return "—";
        var online = server.getPlayerList().getPlayer(actor);
        if (online != null) return online.getGameProfile().getName();
        var cache = server.getProfileCache();
        if (cache != null) {
            String name = cache.get(actor).map(profile -> profile.getName()).orElse(null);
            if (name != null) return name;
        }
        var civics = KingdomCivicsData.get(server);
        var town = civics.townOf(actor);
        if (town != null) return town.name();
        var state = KingdomStateData.get(server).stateById(stateOf(server, actor));
        if (state != null) return state.name();
        return actor.toString().substring(0, 8);
    }

    private static String dimensionOf(KingdomCivicsData civics, UUID townId) {
        for (int page = 0; page < 64; page++) {
            var batch = civics.townPlots(townId, page, 32);
            if (batch.isEmpty()) return null;
            return batch.get(0).dimension();
        }
        return null;
    }

    private static int chunkXOf(KingdomCivicsData civics, UUID townId) {
        for (int page = 0; page < 64; page++) {
            var batch = civics.townPlots(townId, page, 32);
            if (batch.isEmpty()) return 0;
            return batch.get(0).x();
        }
        return 0;
    }

    private static int chunkZOf(KingdomCivicsData civics, UUID townId) {
        for (int page = 0; page < 64; page++) {
            var batch = civics.townPlots(townId, page, 32);
            if (batch.isEmpty()) return 0;
            return batch.get(0).z();
        }
        return 0;
    }
}
