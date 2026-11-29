package ru.projectkingdom.state;

import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import ru.projectkingdom.npc.KingdomCivicsData;

/**
 * Перенос существующих данных в новую модель государств и поселений.
 *
 * <p>Миграция ничего не теряет: идентификаторы королевств и городов
 * сохраняются, жители, земля, договоры и имущество остаются на своих
 * местах. Миграция идемпотентна: повторный запуск ничего не меняет.
 */
public final class KingdomStateMigration {
    private static final org.slf4j.Logger LOGGER = com.mojang.logging.LogUtils.getLogger();

    private KingdomStateMigration() {}

    /** Результат миграции. */
    public record Report(int statesImported, int settlementsImported, int bordersImported) {
        public boolean changed() { return statesImported > 0 || settlementsImported > 0; }
        public String summary() {
            return "Импортировано государств: " + statesImported
                    + ", поселений: " + settlementsImported
                    + ", чанков границ: " + bordersImported + ".";
        }
    }

    /**
     * Переносит королевства и города в новый реестр.
     *
     * <p>Идентификатор королевства остаётся прежним: ссылки на него из
     * других систем не ломаются.
     */
    public static Report migrate(MinecraftServer server) {
        if (server == null) return new Report(0, 0, 0);
        var civics = KingdomCivicsData.get(server);
        var states = KingdomStateData.get(server);
        var directory = KingdomSettlementDirectory.get(server);
        long now = System.currentTimeMillis();
        int stateCount = 0, settlementCount = 0, borderCount = 0;

        for (var nation : civics.nations()) {
            if (states.stateById(nation.id()) != null) continue;
            UUID capital = null;
            for (var town : civics.towns()) {
                if (!nation.id().equals(town.nation())) continue;
                if (capital == null) capital = town.id();
                if (town.mayor().equals(nation.ruler())) { capital = town.id(); break; }
            }
            if (!states.createState(nation.id(), nation.name(), capital, nation.ruler(), "", now)) {
                LOGGER.warn("Kingdom state migration: state {} ({}) was not created", nation.name(), nation.id());
                continue;
            }
            if (nation.ruler() != null) states.grantCitizenship(nation.id(), nation.ruler(), now);
            civics.mirrorNation(nation.id(), nation.name(), nation.ruler());
            for (var town : civics.towns()) {
                if (!nation.id().equals(town.nation())) continue;
                for (int page = 0; page < 64; page++) {
                    var batch = civics.townPlots(town.id(), page, 32);
                    if (batch.isEmpty()) break;
                    for (var plot : batch)
                        if (states.claimBorder(plot.dimension(), plot.x(), plot.z(), nation.id())) borderCount++;
                    if (batch.size() < 32) break;
                }
            }
            stateCount++;
        }

        for (var town : civics.towns()) {
            if (directory.entry(town.id()) != null) continue;
            String dimension = null;
            int chunkX = 0, chunkZ = 0;
            for (int page = 0; page < 64; page++) {
                var batch = civics.townPlots(town.id(), page, 32);
                if (batch.isEmpty()) break;
                dimension = batch.get(0).dimension();
                chunkX = batch.get(0).x();
                chunkZ = batch.get(0).z();
                break;
            }
            if (dimension == null) continue;
            if (!directory.register(town.id(), town.name(), dimension, chunkX, chunkZ, town.id(), now)) {
                LOGGER.warn("Kingdom state migration: settlement {} ({}) was not registered", town.name(), town.id());
                continue;
            }
            if (town.nation() != null) directory.attachState(town.id(), town.nation());
            settlementCount++;
        }
        Report report = new Report(stateCount, settlementCount, borderCount);
        LOGGER.info("Kingdom state migration: {} states, {} settlements, {} border chunks",
                stateCount, settlementCount, borderCount);
        return report;
    }
}
