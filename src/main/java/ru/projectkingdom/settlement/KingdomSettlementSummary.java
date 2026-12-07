package ru.projectkingdom.settlement;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import net.minecraft.server.MinecraftServer;
import ru.projectkingdom.npc.KingdomCivicsData;
import ru.projectkingdom.npc.KingdomEnterpriseData;
import ru.projectkingdom.state.KingdomSettlementDirectory;

/**
 * Сводка поселения: одна строка вместо четырёх разных реестров.
 *
 * <p>Население, здания, участки, предприятия и территория одного поселения
 * собираются в одном месте и читаются из одного источника истины: города
 * Kingdom (граждане и участки), реестра поселений (население и здания
 * внешних поселений) и реестра предприятий (дела города).
 *
 * <p>Посёлок MCA, который вошёл в город Kingdom, не считается дважды: его
 * жители уже в списке граждан, а его здания добавлены к зданиям города.
 */
public final class KingdomSettlementSummary {
    private KingdomSettlementSummary() {}

    /** Сводка одного поселения. */
    public record Summary(UUID settlementId, UUID townId, String name, String source,
                          int residents, int plots, int buildings, int enterprises,
                          int borderChunks, int merged) {
        /** True when the settlement is a town of the Kingdom. */
        public boolean town() { return townId != null; }
    }

    /** Сводка поселения города. */
    public static Summary of(MinecraftServer server, UUID townId) {
        if (server == null || townId == null) return null;
        var civics = KingdomCivicsData.get(server);
        var town = civics.townById(townId);
        if (town == null) return null;
        var directory = KingdomSettlementDirectory.get(server);
        var entry = directory.entry(townId);
        UUID settlementId = entry != null ? entry.id() : townId;
        int residents = members(civics, townId);
        int plots = plots(civics, townId);
        int buildings = directory.buildingCount(settlementId);
        int borders = directory.reportedBorders(settlementId).size();
        int merged = 0;
        // Дубли, слитые с городом, добавляют свои здания и границы один раз.
        for (var duplicate : directory.mergedEntries(settlementId)) {
            merged++;
            buildings += directory.buildingCount(duplicate.id());
            borders += directory.reportedBorders(duplicate.id()).size();
        }
        int enterprises = enterprises(server, civics, town);
        return new Summary(settlementId, townId, town.name(),
                entry == null ? KingdomSettlementDirectory.Source.KINGDOM.name() : entry.source().name(),
                residents, plots, buildings, enterprises, borders, merged);
    }

    /**
     * Сводки всех поселений сервера.
     *
     * <p>Сначала города Kingdom, потом внешние поселения, которые ещё не вошли
     * ни в один город: ни одно поселение не пропадает из списка.
     */
    public static List<Summary> all(MinecraftServer server) {
        List<Summary> result = new ArrayList<>();
        if (server == null) return List.copyOf(result);
        var civics = KingdomCivicsData.get(server);
        var directory = KingdomSettlementDirectory.get(server);
        for (var town : civics.towns()) {
            var summary = of(server, town.id());
            if (summary != null) result.add(summary);
        }
        for (var entry : directory.visibleEntries()) {
            if (entry.townId() != null) continue;
            result.add(new Summary(entry.id(), null, entry.name(), entry.source().name(),
                    directory.population(entry.id()), 0, directory.buildingCount(entry.id()), 0,
                    directory.reportedBorders(entry.id()).size(), 0));
        }
        return List.copyOf(result);
    }

    /** Строка сводки для ратуши. */
    public static String line(MinecraftServer server, UUID townId) {
        var summary = of(server, townId);
        if (summary == null) return "Поселение: нет данных";
        String text = "Поселение: жителей " + summary.residents()
                + ", участков " + summary.plots()
                + ", зданий " + summary.buildings();
        String business = "Предприятий " + summary.enterprises()
                + ", границ " + summary.borderChunks() + " чанков";
        if (summary.merged() > 0) business += ", слито поселений " + summary.merged();
        return text + " | " + business;
    }

    /** The citizens of a town, counted once. */
    private static int members(KingdomCivicsData civics, UUID townId) {
        Set<UUID> seen = new HashSet<>();
        for (int page = 0; page < 64; page++) {
            var batch = civics.townMembers(townId, page, 32);
            if (batch.isEmpty()) break;
            seen.addAll(batch);
            if (batch.size() < 32) break;
        }
        return seen.size();
    }

    /** The plots of a town. */
    private static int plots(KingdomCivicsData civics, UUID townId) {
        int plots = 0;
        for (int page = 0; page < 64; page++) {
            var batch = civics.townPlots(townId, page, 32);
            if (batch.isEmpty()) break;
            plots += batch.size();
            if (batch.size() < 32) break;
        }
        return plots;
    }

    /** The enterprises of a town: the mayor keeps the ownership of the city. */
    private static int enterprises(MinecraftServer server, KingdomCivicsData civics,
                                  KingdomCivicsData.Town town) {
        var firms = KingdomEnterpriseData.get(server);
        Set<UUID> owners = new HashSet<>();
        owners.add(town.mayor());
        for (int page = 0; page < 64; page++) {
            var batch = civics.townMembers(town.id(), page, 32);
            if (batch.isEmpty()) break;
            owners.addAll(batch);
            if (batch.size() < 32) break;
        }
        int count = 0;
        for (var firm : firms.all())
            if (owners.contains(firm.owner())) count++;
        return count;
    }
}
