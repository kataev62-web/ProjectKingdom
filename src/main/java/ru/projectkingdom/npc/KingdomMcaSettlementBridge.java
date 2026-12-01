package ru.projectkingdom.npc;

import java.util.Optional;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.npc.Villager;
import ru.projectkingdom.state.KingdomSettlementDirectory;

/** Read only native MCA village membership; add aliases only to a proven legal Kingdom town. */
public final class KingdomMcaSettlementBridge {
    private KingdomMcaSettlementBridge() {}
    public static boolean synchronize(MinecraftServer server,Villager npc,KingdomNpcData.Worker worker) {
        if(!KingdomMcaAdapter.isResident(npc)) return false;
        var town=KingdomCivicsData.get(server).townOf(worker.entityId);
        if(town==null) return false;
        var directory=KingdomSettlementDirectory.get(server);
        var legal=directory.entries().stream().filter(e->town.id().equals(e.townId())
            && worker.dimension.equals(e.dimension())).findFirst().orElse(null);
        if(legal==null) return false;
        try {
            Object residency=npc.getClass().getMethod("getResidency").invoke(npc);
            Object home=residency.getClass().getMethod("getHomeVillage").invoke(residency);
            if(!(home instanceof Optional<?> village) || village.isEmpty()) return false;
            Object id=village.get().getClass().getMethod("getId").invoke(village.get());
            return directory.linkExternal(legal.id(),KingdomSettlementDirectory.Source.MCA,
                worker.dimension+":"+id);
        } catch(ReflectiveOperationException | LinkageError unavailable) {return false;}
    }
}
