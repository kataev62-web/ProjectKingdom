package ru.projectkingdom.npc;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.ItemStack;

/**
 * The keeper of the warehouse.
 *
 * <p>He carries the real goods of the raw warehouse of his employer to the
 * real finished warehouse, one real stack at a time. Nothing is created and
 * nothing is teleported: the goods travel through the real bag of the
 * resident.
 */
public final class KingdomWarehouseWork {
    private KingdomWarehouseWork() {}
    private static final double REACH = 2.5;

    public static boolean tick(ServerLevel level, Villager npc, KingdomNpcData.Worker w) {
        if (!KingdomProfessionWork.engaged(level, w, null)) return false;
        Container source = KingdomProfessionWork.source(level, w);
        Container destination = KingdomProfessionWork.destination(level, w);
        if (source == null || destination == null || source == destination) return false;
        // 1: the carried goods reach the real finished warehouse.
        // The tools of the keeper stay with him and never block his work.
        if (KingdomProfessionWork.hasDeliverable(w)) {
            BlockPos dest = new BlockPos(w.destX, w.destY, w.destZ);
            BlockPos stand = KingdomProfessionWork.approach(level, dest);
            if (npc.distanceToSqr(dest.getX() + 0.5, dest.getY(), dest.getZ() + 0.5) > REACH * REACH) {
                npc.getNavigation().moveTo(stand.getX() + 0.5, stand.getY(), stand.getZ() + 0.5, 0.8);
                return false;
            }
            return KingdomProfessionWork.deliver(level, npc, w, destination, KingdomProfessionWork::tool);
        }
        // 2: one real stack leaves the real raw warehouse.
        BlockPos src = new BlockPos(w.sourceX, w.sourceY, w.sourceZ);
        BlockPos stand = KingdomProfessionWork.approach(level, src);
        if (npc.distanceToSqr(src.getX() + 0.5, src.getY(), src.getZ() + 0.5) > REACH * REACH) {
            npc.getNavigation().moveTo(stand.getX() + 0.5, stand.getY(), stand.getZ() + 0.5, 0.8);
            return false;
        }
        List<ItemStack> taken = KingdomResidentInventory.extract(source,
                stack -> !stack.isEmpty() && !KingdomProfessionWork.tool(stack), 1);
        if (taken.isEmpty()) return false;
        for (ItemStack stack : taken) {
            // The goods of the enterprise are the cargo of the keeper: only
            // they reach the finished warehouse of the employer.
            KingdomProfessionWork.markCargo(w, stack);
            NpcFieldWork.put(w, stack);
        }
        KingdomNpcData.get(level.getServer()).setDirty();
        return true;
    }
}
