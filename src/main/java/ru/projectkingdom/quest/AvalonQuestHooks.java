package ru.projectkingdom.quest;

import java.util.List;
import java.util.Objects;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/** Серверный SPI. Не регистрировать recordVerified как обработчик C2S. */
public final class AvalonQuestHooks {
    private AvalonQuestHooks() {}
    public enum Fact {
        TAVERN_VISIT, TAVERN_BED, TAVERN_MEAL, AVALON_TOUR, JOB_BOARD,
        EMPLOYED, WORK_ACCEPTED, WAGE_PAID, WALLET_OPENED, BANK_VISIT, PURCHASE,
        HOUSE_RENT, LAND_RENT, ENTERPRISE_REGISTERED, NPC_HIRED, NPC_WAGE_PAID,
        ENTERPRISE_UPGRADED, STATUS_CHANGED, SETTLEMENT_FOUNDED, TRIBUTE_RECEIVED,
        TRADE_SETTLED, CARGO_DELIVERED, SEA_DELIVERED, OFFICE_ASSIGNED,
        MILITARY_ENLISTED, PATROL_ACCEPTED, SMITH_ORDER, POTTERY_ORDER, BAKERY_ORDER,
        MINING_ORDER, FARM_ORDER, HERD_ORDER, WOOD_ORDER
    }
    private static MinecraftServer server(ServerPlayer player) {
        MinecraftServer server = Objects.requireNonNull(player.getServer());
        if (!server.isSameThread()) throw new IllegalStateException("Требуется серверный поток");
        return server;
    }
    /** Вызывать после подтверждения права, реального действия и, для WAGE_PAID, расчёта. */
    public static boolean recordVerified(ServerPlayer player, Fact fact) {
        return AvalonQuestData.get(server(player)).record(player.getUUID(), Objects.requireNonNull(fact).name());
    }
    /** Только данные собственного журнала; пакет синхронизации реализуется вкладкой книги. */
    public static List<AvalonQuestProgress.Entry> snapshot(ServerPlayer player) {
        return AvalonQuestData.get(server(player)).snapshot(player.getUUID());
    }
}
