package ru.projectkingdom.housing;

import java.util.Collections;
import java.util.ConcurrentModificationException;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.npc.Villager;
import ru.projectkingdom.npc.KingdomNpcData;
import ru.projectkingdom.settlement.KingdomTavernImmigration;

/**
 * The self settlement of the residents of the kingdom.
 *
 * <p>An adult resident without a home takes a free place of a house of his
 * settlement: a real bed, a personal chest and a paid rent with real coins.
 * When no house of the settlement has a free place, the resident asks the
 * tavern of the settlement, the existing logic of the tavern decides whether
 * a bunk is free.
 *
 * <p>Nothing is invented: the bed and the chest are real blocks of the world
 * and the rent is a transfer of real coins. A chunk is never force loaded.
 */
public final class KingdomHousingAutonomy {
    private KingdomHousingAutonomy() {}

    private static final org.slf4j.Logger LOGGER = com.mojang.logging.LogUtils.getLogger();
    /** The last reason of a refused settlement: one line of the log per resident. */
    private static final Map<UUID, String> FAILURES = new ConcurrentHashMap<>();

    private static final Map<MinecraftServer, Cursor> CURSORS = new WeakHashMap<>();

    private static final class Cursor {
        Iterator<KingdomNpcData.Worker> workers = Collections.emptyIterator();
        long lastTick = Long.MIN_VALUE;
    }

    /** At most four residents per second; getEntity never forces chunks to load. */
    public static void tick(MinecraftServer server) {
        if (server == null || server.getTickCount() % 20 != 0) return;
        Cursor cursor = CURSORS.computeIfAbsent(server, ignored -> new Cursor());
        if (cursor.lastTick == server.getTickCount()) return;
        cursor.lastTick = server.getTickCount();
        try {
            if (!cursor.workers.hasNext()) cursor.workers = KingdomNpcData.get(server).all().iterator();
            for (int i = 0; i < 4 && cursor.workers.hasNext(); i++) {
                var worker = cursor.workers.next();
                for (var level : server.getAllLevels()) {
                    if (!worker.dimension.equals(level.dimension().location().toString())) continue;
                    if (level.getEntity(worker.entityId) instanceof Villager npc && npc.isAlive())
                        act(server, level, npc, worker);
                    break;
                }
            }
        } catch (ConcurrentModificationException registryChanged) {
            cursor.workers = Collections.emptyIterator();
        }
    }

    /** The decision of the autonomy of a resident. */
    public enum Intent { KEEP, HOUSE, BUNK, WAIT }

    /**
     * The pure decision of the autonomy, testable without a running server.
     *
     * <p>A resident with a permanent home is left alone. A resident of the
     * tavern keeps looking for a permanent place: the bed of the tavern is
     * only a temporary home. A resident without any place takes a bunk of the
     * tavern, never the same place twice.
     */
    public static Intent decide(boolean hasHome, boolean temporaryHome,
                                boolean houseAvailable, boolean bunkAvailable) {
        if (hasHome && !temporaryHome) return Intent.KEEP;
        if (houseAvailable) return Intent.HOUSE;
        if (!hasHome && bunkAvailable) return Intent.BUNK;
        return Intent.WAIT;
    }

    /** A resident without a home looks for a place of his own. */
    private static void act(MinecraftServer server, ServerLevel level, Villager npc,
                            KingdomNpcData.Worker worker) {
        if (worker.ageYears < 18) return;
        if (worker.settlement == null || worker.settlement.isEmpty()) return;
        if ("wilderness".equals(worker.settlement)) return;
        UUID town = town(worker.settlement);
        if (town == null) return;

        var home = KingdomHousingService.findPlace(server, worker.dimension, worker.settlement,
                worker.familyName, worker.entityId);
        boolean houseAvailable = false;
        if (home != null) {
            home = KingdomHousingService.refresh(server, level, home);
            houseAvailable = KingdomHousingService.freeSlotOf(home, worker.entityId) >= 0;
        }
        Intent intent = decide(worker.hasHome, worker.homeIsTemporary, houseAvailable, true);
        if (intent == Intent.KEEP || intent == Intent.WAIT) return;

        if (intent == Intent.HOUSE) {
            int slot = KingdomHousingService.freeSlotOf(home, worker.entityId);
            if (slot >= 0) {
                var outcome = KingdomHousingService.settle(server, level, home, slot, npc, worker);
                if (outcome.ok()) {
                    // The place of his own is a permanent home now.
                    worker.homeIsTemporary = false;
                    KingdomNpcData.get(server).setDirty();
                    FAILURES.remove(worker.entityId);
                    notify(server, level, npc, worker, outcome.message());
                } else {
                    report(worker, "не поселился: " + outcome.message());
                }
            } else {
                report(worker, "в доме нет свободного места.");
            }
            return;
        }

        // No place in a house: the tavern of the settlement takes the resident in.
        if (worker.hasHome) return;
        var bed = KingdomTavernImmigration.freeTavernBed(server, town, worker.entityId);
        if (bed == null) {
            report(worker, "в поселении нет ни свободного места в доме, ни койки таверны.");
            return;
        }
        boolean changed = !worker.hasHome || worker.homeX != bed.getX()
                || worker.homeY != bed.getY() || worker.homeZ != bed.getZ();
        worker.hasHome = true;
        worker.homeIsTemporary = true;
        worker.homeX = bed.getX();
        worker.homeY = bed.getY();
        worker.homeZ = bed.getZ();
        KingdomNpcData.get(server).setDirty();
        // The message of the settlement goes to the chat only when the place of
        // the resident really changed: a resident never repeats the same line.
        if (changed) notify(server, level, npc, worker, "Житель поселился в таверне: койка " + bed.toShortString() + ".");
    }

    /** The reason of a refused settlement goes to the log of the server, one line per resident. */
    private static void report(KingdomNpcData.Worker worker, String reason) {
        if (worker == null) return;
        String previous = FAILURES.put(worker.entityId, reason);
        if (reason.equals(previous)) return;
        LOGGER.warn("[Kingdom] The resident #{} is not settled: {}", worker.id, reason);
    }

    /** The identity of the settlement of a resident. */
    public static UUID town(String settlement) {
        if (settlement == null || settlement.isEmpty()) return null;
        try {
            return UUID.fromString(settlement);
        } catch (IllegalArgumentException notATown) {
            return null;
        }
    }

    /** The message of the settlement goes to a player that witnesses it. */
    private static void notify(MinecraftServer server, ServerLevel level, Villager npc,
                                KingdomNpcData.Worker worker, String message) {
        for (ServerPlayer player : level.players()) {
            if (player.distanceToSqr(npc.getX(), npc.getY(), npc.getZ()) > 64 * 64) continue;
            player.sendSystemMessage(Component.literal("[Kingdom] " + message));
            return;
        }
    }
}
