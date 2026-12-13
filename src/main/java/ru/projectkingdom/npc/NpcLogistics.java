package ru.projectkingdom.npc;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.ItemStack;


/** Conservative, server-only chest-to-chest hauling: existing items move, never spawn. */
public final class NpcLogistics {
    private NpcLogistics() {}

    public static boolean isContainer(ServerLevel level, BlockPos pos) {
        return KingdomContainerAccess.resolve(level,pos)!=null;
    }

    public static void tick(ServerLevel level, Villager npc, KingdomNpcData.Worker worker) {
        if (!"haul".equals(worker.order) || worker.employer == null || worker.contractPaused || worker.ageYears < 18) return;
        if (!worker.hasSource || !worker.hasDestination || !worker.dimension.equals(level.dimension().location().toString())) return;
        if (worker.sourceX == worker.destX && worker.sourceY == worker.destY && worker.sourceZ == worker.destZ) return;
        // The employer must own both chunks AND explicitly mark their storage roles.
        KingdomTerritories access=KingdomTerritories.get(level.getServer());
        BlockPos source=new BlockPos(worker.sourceX,worker.sourceY,worker.sourceZ);
        BlockPos destination=new BlockPos(worker.destX,worker.destY,worker.destZ);
        if(KingdomContainerAccess.samePhysicalStorage(level,source,destination))return;
        if (!access.usable(level,source,worker.employer,"raw") || !access.usable(level,destination,worker.employer,"finished")) return;

        BlockPos target = worker.cargo.isEmpty() ? new BlockPos(worker.sourceX, worker.sourceY, worker.sourceZ) : new BlockPos(worker.destX, worker.destY, worker.destZ);
        if (!level.hasChunkAt(target)) return; // Never force-load remote chunks.
        if (npc.distanceToSqr(target.getX()+0.5, target.getY()+0.5, target.getZ()+0.5) > 6.25) {
            if (npc.getNavigation().isDone()) npc.getNavigation().moveTo(target.getX()+0.5,target.getY(),target.getZ()+0.5,0.8);
            return;
        }
        npc.getNavigation().stop();
        Container chest=KingdomContainerAccess.resolve(level,target);
        if(chest==null)return;
        if (worker.cargo.isEmpty()) {
            for (int i=0;i<chest.getContainerSize();i++) {
                ItemStack original=chest.getItem(i);
                if (original.isEmpty() || !chest.canTakeItem(chest, i, original)) continue;
                int quantity=Math.min(8,original.getCount());
                ItemStack extracted=chest.removeItem(i,quantity);
                if (extracted.isEmpty()) continue;
                worker.cargo=extracted.copy();
                chest.setChanged();
                KingdomNpcData.get(level.getServer()).setDirty();
                return;
            }
        } else {
            int delivered=KingdomResidentInventory.insertCount(chest,worker.cargo);
            if(delivered>0){
                worker.deliveredItems+=delivered;
                KingdomNpcData.get(level.getServer()).setDirty();
            }
        }
    }
}
