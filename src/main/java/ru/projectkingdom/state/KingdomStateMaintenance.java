package ru.projectkingdom.state;

import net.minecraft.server.MinecraftServer;

/**
 * Редкое обслуживание государственных данных.
 *
 * <p>Работает по таймеру, а не каждый тик: просроченные разрешения и
 * просроченные обязательства фиксируются без сканирования чанков мира.
 */
public final class KingdomStateMaintenance {
    private KingdomStateMaintenance() {}

    /** Однократный перенос старых данных. */
    public static boolean migrated;

    /** Перенос существующих королевств и городов в новую модель. */
    public static KingdomStateMigration.Report migrate(MinecraftServer server) {
        if (server == null) return new KingdomStateMigration.Report(0, 0, 0);
        if (migrated) return new KingdomStateMigration.Report(0, 0, 0);
        migrated = true;
        return KingdomStateMigration.migrate(server);
    }

    /** Обслуживание: истёкшие разрешения и просроченные обязательства. */
    public static int service(MinecraftServer server) {
        if (server == null) return 0;
        long now = System.currentTimeMillis();
        int touched = 0;
        touched += KingdomSettlementPermissions.get(server).expire(now);
        // Единая система поселений: дубль чужой деревни против города Kingdom
        // сливается с городом. Слияние идемпотентно и ничего не удаляет.
        touched += ru.projectkingdom.settlement.KingdomSettlementUnifier.unify(server).merged();
        var states = KingdomStateData.get(server);
        var taxation = KingdomStateTaxation.get(server);
        for (var obligation : states.obligations()) {
            if (obligation.status() != KingdomStateData.ObligationStatus.OPEN) continue;
            if (obligation.dueAt() > now) continue;
            if (taxation.markOverdue(server, obligation.id())) touched++;
        }
        return touched;
    }
}
