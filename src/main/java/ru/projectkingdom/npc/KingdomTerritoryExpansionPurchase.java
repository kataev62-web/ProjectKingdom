package ru.projectkingdom.npc;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import ru.projectkingdom.administration.KingdomAdministrationData;
import ru.projectkingdom.settlement.KingdomSettlementGrowth;
import ru.projectkingdom.state.KingdomSettlementExpansion;
import ru.projectkingdom.state.KingdomSettlementGrowthSettings;
import ru.projectkingdom.state.KingdomStateData;

/**
 * Automatic growth of the settlement territory when the town hall is promoted.
 *
 * <p>The new chunks are bought with the money of the settlement: the civic
 * ledger and the municipal bank-backed reserve move together, exactly as the
 * manual purchase on the city map does. Foreign land is never taken, the
 * existing borders of the settlement are kept, and a promotion without money
 * in the city treasury does not silently grant free land.
 */
public final class KingdomTerritoryExpansionPurchase {
    private KingdomTerritoryExpansionPurchase() {}

    /** Result of one automatic expansion. */
    public record Outcome(int added, int skipped, int already, long price,
                           boolean paid, String reason) {
        public boolean changed() { return added > 0; }
        public String summary() {
            if (!paid && added == 0)
                return "Территория не расширена: " + reason + ".";
            return "Расширение: чанков " + added + ", занято другими " + skipped
                    + ", уже своих " + already + ", оплачено " + price + " медных.";
        }
    }

    /**
     * Buys the territory of the given rank for the settlement.
     *
     * <p>Only free chunks around the centre of the settlement are bought, and
     * only as many of them as the treasury of the settlement can pay for.
     */
    public static Outcome expand(MinecraftServer server, UUID townId,
                                  KingdomSettlementGrowth.Rank rank) {
        if (server == null || townId == null || rank == null)
            return new Outcome(0, 0, 0, 0, false, "нет данных о поселении");
        var civics = KingdomCivicsData.get(server);
        var territory = KingdomTerritories.get(server);
        var settings = KingdomSettlementGrowthSettings.get(server);
        var town = civics.townById(townId);
        if (town == null)
            return new Outcome(0, 0, 0, 0, false, "поселение не найдено");

        List<KingdomCivicsData.Plot> owned = new ArrayList<>();
        for (int page = 0; page < 64; page++) {
            var batch = civics.townPlots(townId, page, 32);
            if (batch.isEmpty()) break;
            owned.addAll(batch);
            if (batch.size() < 32) break;
        }
        if (owned.isEmpty())
            return new Outcome(0, 0, 0, 0, false, "у поселения нет земли");

        String dimension = owned.get(0).dimension();
        Set<String> target = KingdomSettlementExpansion.targetCells(owned,
                settings.territoryChunks(rank));
        List<KingdomExpansionPlans.Cell> candidates = new ArrayList<>();
        int skipped = 0, already = 0;
        for (String cell : target) {
            String[] parts = cell.split("\\|");
            String dim = parts[0];
            int cx = Integer.parseInt(parts[1]);
            int cz = Integer.parseInt(parts[2]);
            var plot = civics.plot(dim, cx, cz);
            if (plot != null) {
                if (townId.equals(plot.town())) already++;
                else skipped++;
                continue;
            }
            UUID legacy = territory.legacyClaimOwner(dim, cx, cz);
            if (legacy != null && !legacy.equals(town.mayor())) {
                skipped++;
                continue;
            }
            candidates.add(new KingdomExpansionPlans.Cell(dim, cx, cz));
        }
        if (candidates.isEmpty())
            return new Outcome(0, skipped, already, 0, true, "свободной земли рядом нет");

        // The square grows from the centre outwards: the bought land stays
        // connected to the land the settlement already owns.
        int centerX = owned.stream().mapToInt(KingdomCivicsData.Plot::x).sum() / owned.size();
        int centerZ = owned.stream().mapToInt(KingdomCivicsData.Plot::z).sum() / owned.size();
        candidates.sort(Comparator
                .comparingInt((KingdomExpansionPlans.Cell cell) ->
                        Math.abs(cell.x() - centerX) + Math.abs(cell.z() - centerZ))
                .thenComparingInt(KingdomExpansionPlans.Cell::x)
                .thenComparingInt(KingdomExpansionPlans.Cell::z));

        long price = candidates.size() * KingdomExpansionQuote.PRICE_PER_CHUNK;
        long treasury = civics.townById(townId).treasury();
        if (treasury < price) {
            long missing = price - treasury;
            return new Outcome(0, skipped, already, price, false,
                    "в казне поселения не хватает " + missing
                            + " медных на оплату " + candidates.size() + " чанков");
        }

        var admin = KingdomAdministrationData.get(server);
        UUID transaction = UUID.randomUUID();
        if (!admin.debitExpansion(townId, transaction, price))
            return new Outcome(0, skipped, already, price, false,
                    "городской банк не может обслужить оплату расширения");
        if (!civics.commitPaidExpansion(transaction, townId, dimension, candidates, price)) {
            admin.refundExpansion(transaction);
            return new Outcome(0, skipped, already, price, false,
                    "оплата прошла, но земля не зарегистрирована");
        }
        // The civic record is authoritative; the legacy ownership mirror is
        // repaired afterwards and never charged twice.
        for (var cell : candidates) {
            var pos = new net.minecraft.core.BlockPos(cell.x() << 4, 64, cell.z() << 4);
            territory.claimByChunk(cell.dimension(), cell.x(), cell.z(), town.mayor());
            territory.claim(server.overworld(), pos, town.mayor());
        }
        // The border of the state follows the city.
        var states = KingdomStateData.get(server);
        if (states != null && town.nation() != null) {
            for (var cell : candidates)
                states.claimBorder(cell.dimension(), cell.x(), cell.z(), town.nation());
        }
        return new Outcome(candidates.size(), skipped, already, price, true, "");
    }

    /** Chunks of the settlement that are already owned, for diagnostics. */
    public static Set<String> ownedCells(KingdomCivicsData civics, UUID townId) {
        Set<String> cells = new HashSet<>();
        if (civics == null || townId == null) return cells;
        for (int page = 0; page < 64; page++) {
            var batch = civics.townPlots(townId, page, 32);
            if (batch.isEmpty()) break;
            for (var plot : batch) cells.add(plot.dimension() + "|" + plot.x() + "|" + plot.z());
            if (batch.size() < 32) break;
        }
        return cells;
    }
}
