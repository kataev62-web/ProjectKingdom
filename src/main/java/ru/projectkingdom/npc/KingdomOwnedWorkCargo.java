package ru.projectkingdom.npc;

import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;

/** Never relinquish durable work materials until the world accepts the real drop. */
public final class KingdomOwnedWorkCargo {
    private KingdomOwnedWorkCargo() {}
    public static boolean pending(MinecraftServer server,UUID resident) {
        return KingdomConstructionData.get(server).cargo(resident)!=null
            ||!KingdomNpcWorkshopData.get(server).product(resident).isEmpty();
    }
    public static void onDeath(ServerLevel level,Villager npc) {
        UUID id=npc.getUUID();
        var builds=KingdomConstructionData.get(level.getServer());
        var cargo=builds.cargo(id);
        if(cargo!=null && spawn(level,npc,cargo.material())) builds.releaseCargo(id);
        var shops=KingdomNpcWorkshopData.get(level.getServer());
        ItemStack product=shops.product(id);
        if(!product.isEmpty() && spawn(level,npc,product))shops.releaseProduct(id);
    }
    private static boolean spawn(ServerLevel level,Villager npc,ItemStack actual) {
        if(actual.isEmpty())return true;
        var entity=new ItemEntity(level,npc.getX(),npc.getY(),npc.getZ(),actual.copy());
        for(var worker:KingdomNpcData.get(level.getServer()).all())
            if(worker.entityId.equals(npc.getUUID()) && worker.employer!=null)entity.setTarget(worker.employer);
        return level.addFreshEntity(entity);
    }
}
