package ru.projectkingdom.state;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import ru.projectkingdom.npc.KingdomCivicsData;
import ru.projectkingdom.npc.KingdomTerritories;
import ru.projectkingdom.settlement.KingdomSettlementGrowth;

/**
 * Автоматическое расширение территории поселения при повышении уровня.
 *
 * <p>Расширение только добавляет свободные чанки: чужая земля никогда не
 * перехватывается, а жители, здания, предприятия, договоры и имущество
 * остаются на месте. Если часть площади занята, она пропускается и
 * отчётом сообщается отдельно.
 */
public final class KingdomSettlementExpansion {
    private KingdomSettlementExpansion() {}

    /** Итог расширения. */
    public record Report(UUID townId, KingdomSettlementGrowth.Rank rank,
                         int added, int skippedForeign, int alreadyOwned, int total) {
        public boolean changed() { return added > 0; }
        public String summary() {
            return "Уровень " + rank.title() + ": добавлено чанков " + added
                    + ", занято другими " + skippedForeign
                    + ", уже своих " + alreadyOwned + ".";
        }
    }

    /** Применяет расширение к поселению. */
    public static Report apply(MinecraftServer server, UUID townId, KingdomSettlementGrowth.Rank rank) {
        if (server == null) return new Report(townId, rank, 0, 0, 0, 0);
        return apply(KingdomCivicsData.get(server), KingdomTerritories.get(server),
                KingdomSettlementGrowthSettings.get(server), KingdomStateData.get(server),
                townId, rank);
    }

    /**
     * Применяет расширение к поселению.
     *
     * <p>Форма с явными данными проверяется тестами без сервера: правило
     * «чужую землю не отбирать» не должно зависеть от живого мира.
     */
    public static Report apply(KingdomCivicsData civics, KingdomTerritories territory,
                                KingdomSettlementGrowthSettings settings, KingdomStateData states,
                                UUID townId, KingdomSettlementGrowth.Rank rank) {
        if (civics == null || territory == null || settings == null || townId == null || rank == null)
            return new Report(townId, rank, 0, 0, 0, 0);
        var town = civics.townById(townId);
        if (town == null) return new Report(townId, rank, 0, 0, 0, 0);

        // All plots of the town: the list is paged, a big city has more than
        // one page of plots.
        var allPlots = new ArrayList<KingdomCivicsData.Plot>();
        for (int page = 0; page < 64; page++) {
            var batch = civics.townPlots(townId, page, 32);
            if (batch.isEmpty()) break;
            allPlots.addAll(batch);
            if (batch.size() < 32) break;
        }
        if (allPlots.isEmpty()) return new Report(townId, rank, 0, 0, 0, 0);

        int target = settings.territoryChunks(rank);
        Set<String> cells = targetCells(allPlots, target);
        int added = 0, skipped = 0, already = 0;
        for (String cell : cells) {
            String[] parts = cell.split("\\|");
            String dimension = parts[0];
            int cx = Integer.parseInt(parts[1]);
            int cz = Integer.parseInt(parts[2]);
            var plot = civics.plot(dimension, cx, cz);
            if (plot != null) {
                if (townId.equals(plot.town())) { already++; continue; }
                skipped++;
                continue;
            }
            UUID legacy = territory.legacyClaimOwner(dimension, cx, cz);
            if (legacy != null && !legacy.equals(town.mayor())) { skipped++; continue; }
            if (!territory.claimByChunk(dimension, cx, cz, town.mayor())) { skipped++; continue; }
            if (!civics.claim(town.mayor(), dimension, cx, cz)) {
                territory.adminReleaseClaim(dimension, cx, cz, town.mayor());
                skipped++;
                continue;
            }
            added++;
        }
        // The border of the state follows the city, but never takes a chunk
        // that already belongs to another state.
        if (states != null && town.nation() != null) {
            for (String cell : cells) {
                String[] parts = cell.split("\\|");
                int x=Integer.parseInt(parts[1]),z=Integer.parseInt(parts[2]);
                var plot=civics.plot(parts[0],x,z);
                if(plot!=null&&townId.equals(plot.town()))
                    states.claimBorder(parts[0],x,z,town.nation());
            }
        }
        return new Report(townId, rank, added, skipped, already, cells.size());
    }

    /**
     * Клетки целевой территории: квадрат вокруг центра поселения.
     *
     * <p>Центр считается по занятым чанкам, поэтому расширение растёт от
     * фактической застройки, а не от заранее заданной точки.
     */
    public static Set<String> targetCells(List<KingdomCivicsData.Plot> plots, int chunkCount) {
        Set<String> cells = new LinkedHashSet<>();
        if (plots == null || plots.isEmpty() || chunkCount < 1) return cells;
        long sumX = 0, sumZ = 0;
        for (var plot : plots) { sumX += plot.x(); sumZ += plot.z(); }
        int centerX = (int) Math.round((double) sumX / plots.size());
        int centerZ = (int) Math.round((double) sumZ / plots.size());
        int side = (int) Math.ceil(Math.sqrt(chunkCount));
        int half = side / 2;
        for (int dx = -half; dx < side - half; dx++)
            for (int dz = -half; dz < side - half; dz++)
                cells.add(plots.get(0).dimension() + "|" + (centerX + dx) + "|" + (centerZ + dz));
        return cells;
    }
}
