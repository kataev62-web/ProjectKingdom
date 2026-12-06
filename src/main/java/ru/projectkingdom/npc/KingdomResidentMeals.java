package ru.projectkingdom.npc;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.npc.Villager;

/** Personal food stays separate from employer rations and is physically consumed. */
public final class KingdomResidentMeals {
    private KingdomResidentMeals() {}
    public static boolean coolingDown(KingdomNpcData.Worker worker,long tick) {
        return worker.lastMealTick>=0 && tick>=worker.lastMealTick && tick-worker.lastMealTick<200;
    }
    public static boolean tick(ServerLevel level,Villager npc,KingdomNpcData.Worker worker) {
        if(worker.hunger>=50 || !worker.physicalBag || worker.inventoryRecoveryRequired
                || coolingDown(worker,level.getGameTime()) || KingdomNpcBagMenu.isOpen(worker.entityId))return false;
        var bag=KingdomResidentInventory.personal(npc);
        if(!KingdomResidentLife.knownPersonalBag(bag))return false;
        for(int slot=0;slot<bag.getContainerSize();slot++) {
            var stack=bag.getItem(slot);
            if(KingdomNpcNutrition.inspect(stack)==null || !bag.canTakeItem(bag,slot,stack))continue;
            var actual=bag.removeItem(slot,1);if(actual.isEmpty())return false;
            if(!KingdomNpcNutrition.eatPhysical(npc,worker,actual)) {
                var left=bag.getItem(slot);if(left.isEmpty())bag.setItem(slot,actual);else left.grow(actual.getCount());
                bag.setChanged();return false;
            }
            bag.setChanged();KingdomResidentInventory.syncToWorker(worker,bag);
            KingdomNpcData.get(level.getServer()).setDirty();return true;
        }
        return false;
    }
}
