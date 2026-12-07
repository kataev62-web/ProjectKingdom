package ru.projectkingdom.npc;

import java.util.List;
import java.util.UUID;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.ItemStack;

/**
 * Physical hunting.
 *
 * <p>The hunter really strikes a living animal with the real damage of a
 * villager and collects the real native drops of the carcass. No meat, hide
 * or pelt is ever created by the mod, and a foreign herd is never touched.
 */
public final class KingdomHunterWork {
    private KingdomHunterWork() {}
    private static final double RADIUS = 12.0;
    private static final double REACH = 3.0;

    public static boolean tick(ServerLevel level, Villager npc, KingdomNpcData.Worker w) {
        if (!KingdomProfessionWork.engaged(level, w, null)) return false;
        Container finished = KingdomProfessionWork.destination(level, w);
        if (finished == null) return false;
        // 1: the real catch of the previous hunt reaches the real warehouse.
        if (KingdomProfessionWork.deliver(level, npc, w, finished, KingdomProfessionWork::tool)) return true;
        // 2: the real drops of a carcass that lies nearby are collected.
        if (gather(level, npc, w) > 0) return true;
        // 3: a real animal of the employer's own ground is struck.
        LivingEntity prey = prey(level, npc, w);
        if (prey == null) return false;
        if (npc.distanceToSqr(prey.getX(), prey.getY(), prey.getZ()) > REACH * REACH) {
            npc.getNavigation().moveTo(prey.getX(), prey.getY(), prey.getZ(), 0.85);
            return false;
        }
        if (prey.hurt(level.damageSources().mobAttack(npc), KingdomProfessionWork.damage(npc))) {
            w.skillXp++;
            w.energy = Math.max(0, w.energy - 1);
            KingdomNpcData.get(level.getServer()).setDirty();
        }
        return false; // One real strike per work interval.
    }

    /** Animals are hunted on the employer's own ground and in the open country. */
    private static boolean huntable(ServerLevel level, KingdomNpcData.Worker w, LivingEntity entity) {
        if (entity == null || !entity.isAlive() || entity.isBaby()) return false;
        if (entity.getUUID().equals(w.entityId)) return false;
        if (entity instanceof net.minecraft.world.entity.monster.Enemy) return false;
        if (entity instanceof net.minecraft.world.entity.npc.AbstractVillager) return false;
        // The wild animals of TFC live in the package of the prey: they are not
        // the vanilla animals and they do not extend the vanilla animal class.
        boolean animal = entity instanceof net.minecraft.world.entity.animal.Animal
                || entity.getClass().getName().startsWith("net.dries007.tfc.common.entities.prey.");
        if (!animal) return false;
        UUID owner = KingdomTerritories.get(level.getServer()).owner(level, entity.blockPosition());
        // A herd of a foreign citizen is never hunted.
        return owner == null || owner.equals(w.employer);
    }

    /** The nearest real animal that may be hunted. */
    private static LivingEntity prey(ServerLevel level, Villager npc, KingdomNpcData.Worker w) {
        LivingEntity best = null;
        double distance = Double.MAX_VALUE;
        for (LivingEntity entity : level.getEntitiesOfClass(LivingEntity.class,
                npc.getBoundingBox().inflate(RADIUS))) {
            if (!huntable(level, w, entity)) continue;
            double current = entity.distanceTo(npc);
            if (current < distance) { distance = current; best = entity; }
        }
        return best;
    }

    /** Collects the real drops of a carcass; foreign ground stays untouched. */
    private static int gather(ServerLevel level, Villager npc, KingdomNpcData.Worker w) {
        int gathered = 0;
        for (ItemEntity item : level.getEntitiesOfClass(ItemEntity.class,
                npc.getBoundingBox().inflate(6.0), e -> e.isAlive() && !e.hasPickUpDelay())) {
            UUID owner = KingdomTerritories.get(level.getServer()).owner(level, item.blockPosition());
            if (owner != null && !owner.equals(w.employer)) continue;
            ItemStack stack = item.getItem();
            if (stack.isEmpty() || !NpcFieldWork.canFit(w, List.of(stack))) continue;
            NpcFieldWork.put(w, stack.copy());
            gathered += stack.getCount();
            item.discard();
        }
        if (gathered > 0) {
            w.fieldHarvested += gathered;
            KingdomNpcData.get(level.getServer()).setDirty();
        }
        return gathered;
    }
}
