package ru.projectkingdom.npc.compat;

import net.minecraft.world.entity.npc.Villager;
import ru.projectkingdom.npc.KingdomMcaAdapter;
import ru.projectkingdom.npc.KingdomNpcData;

/**
 * The working place of a resident of the Kingdom.
 *
 * <p>The working places of the Kingdom are the enterprises of the settlement,
 * not the points of interest of MCA. A resident who is known to the Kingdom is
 * therefore never offered the search of MCA for a vanilla job site.
 */
public final class KingdomMcaWorkplace {
    private KingdomMcaWorkplace() {}

    /** Whether the working place of the resident is led by the Kingdom. */
    public static boolean handled(Villager resident) {
        if (!KingdomMcaAdapter.isResident(resident)) return false;
        var server = resident.level().getServer();
        if (server == null) return false;
        for (var worker : KingdomNpcData.get(server).all())
            if (worker.entityId.equals(resident.getUUID())) return true;
        return false;
    }
}
