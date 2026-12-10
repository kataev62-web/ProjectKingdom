package ru.projectkingdom.npc.compat;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.npc.Villager;
import ru.projectkingdom.npc.KingdomMcaAdapter;
import ru.projectkingdom.npc.KingdomNpcData;
import ru.projectkingdom.npc.KingdomResidentSafety;

/**
 * The registration of the residents of MCA in the registry of the Kingdom.
 *
 * <p>A villager of MCA is registered as soon as he appears and as soon as his
 * chunk is loaded again. The identity of the entity is the identity of the
 * resident: a villager that is loaded again is never a second resident, and a
 * resident that walks into another chunk is never lost. The opening of the
 * interface of MCA never registers anybody: the registration happens by the
 * appearance of the villager, not by the hand of the player.
 */
public final class KingdomMcaResidents {
    private KingdomMcaResidents() {}

    /**
     * Registers a villager of MCA once.
     *
     * <p>The record of an already known resident is returned unchanged: his
     * contracts, his home, his profession and his family are never reset by
     * the mere fact that his chunk was loaded again.
     *
     * @return the record of the resident, null when the villager is not a
     *         villager of MCA.
     */
    public static KingdomNpcData.Worker register(MinecraftServer server, ServerLevel level,
                                                  Villager villager) {
        if (server == null || level == null || villager == null) return null;
        if (!KingdomMcaAdapter.isResident(villager)) return null;
        var registry = KingdomNpcData.get(server);
        String name = villager.hasCustomName() ? villager.getCustomName().getString() : "Житель";
        var known = registry.findByEntity(villager.getUUID());
        var worker = registry.ensureWorker(villager.getUUID(), name,
                level.dimension().location().toString(), level.getDayTime() / 24000L);
        boolean changed = known == null;
        if ("minecraft".equals(worker.originMod)) { worker.originMod = "mca"; changed = true; }
        if (villager.isBaby() && worker.ageYears > 10) { worker.ageYears = 10; changed = true; }
        villager.setPersistenceRequired();
        KingdomResidentSafety.recordSafe(worker, villager.blockPosition(), registry);
        // The settlement of a resident: the town of his home, otherwise the
        // town he stands in. A resident without a home is not counted in the
        // population of the settlement until the Kingdom houses him.
        KingdomResidentSafety.assignLocalCitizen(server, level, villager, worker, registry);
        // The record of a known resident is not written again on every sweep:
        // the save data of the kingdom keeps its own pace.
        if (changed) registry.setDirty();
        return worker;
    }

    /** Whether the villager is already a resident of the Kingdom. */
    public static boolean registered(Villager villager) {
        if (villager == null || villager.level() == null) return false;
        var server = villager.level().getServer();
        if (server == null) return false;
        return KingdomNpcData.get(server).findByEntity(villager.getUUID()) != null;
    }

    /**
     * The sweep of the loaded villagers of MCA.
     *
     * <p>The appearance of a villager registers him at once, and the sweep
     * catches the villagers that were loaded with their chunk without an
     * event of their own. The record of an already known resident is never
     * touched: the contracts, the home and the family of a resident survive.
     */
    public static void sweep(MinecraftServer server) {
        if (server == null) return;
        for (ServerLevel level : server.getAllLevels())
            for (var entity : level.getAllEntities())
                if (entity instanceof Villager villager)
                    register(server, level, villager);
    }
}
