package ru.projectkingdom.npc;

import com.mojang.authlib.GameProfile;
import java.util.List;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.npc.Villager;
import net.minecraftforge.common.util.FakePlayerFactory;

/**
 * Physical fishing of TFC.
 *
 * <p>TFC has no passive fish trap: its guide asks for a float, a baited hook
 * and finally a real tool that kills the caught fish. The resident therefore
 * catches real fish of the employer's own water with real damage and takes
 * the real native drop of the carcass, exactly like the hunter does with the
 * land animals. The native loot table of TFC needs a player as the killer, so
 * the strike is attributed to the real employer of the resident.
 */
public final class KingdomFisherWork {
    private KingdomFisherWork() {}
    private static final double RADIUS = 12.0;
    private static final double REACH = 3.0;

    public static boolean tick(ServerLevel level, Villager npc, KingdomNpcData.Worker w) {
        if (!KingdomProfessionWork.engaged(level, w, null)) return false;
        Container finished = KingdomProfessionWork.destination(level, w);
        if (finished == null) return false;
        // 1: the real catch reaches the real finished warehouse.
        if (KingdomProfessionWork.deliver(level, npc, w, finished, KingdomProfessionWork::tool)) return true;
        // 2: a real fish of the employer's own water is caught.
        LivingEntity fish = fish(level, npc, w);
        if (fish == null) return false;
        if (npc.distanceToSqr(fish.getX(), fish.getY(), fish.getZ()) > REACH * REACH) {
            npc.getNavigation().moveTo(fish.getX(), fish.getY(), fish.getZ(), 0.85);
            return false;
        }
        // The native TFC loot of a fish needs a player as the killer.
        var fake = FakePlayerFactory.get(level, new GameProfile(w.employer, "KingdomFisher"));
        KingdomProfessionWork.markCatch(fish.getUUID(), w);
        try {
            if (fish.hurt(level.damageSources().mobAttack(fake), KingdomProfessionWork.damage(npc))) {
                w.skillXp++;
                w.energy = Math.max(0, w.energy - 1);
                KingdomNpcData.get(level.getServer()).setDirty();
            }
        } finally {
            KingdomProfessionWork.releaseCatch(fish.getUUID());
        }
        return false; // One real catch per work interval.
    }

    /** Only the real fish of TFC are caught; no dolphin, turtle or squid. */
    private static boolean catchable(ServerLevel level, KingdomNpcData.Worker w, LivingEntity entity) {
        if (entity == null || !entity.isAlive() || entity.isBaby()) return false;
        if (entity.getUUID().equals(w.entityId)) return false;
        if (entity instanceof net.minecraft.world.entity.monster.Enemy) return false;
        if (entity instanceof net.minecraft.world.entity.npc.AbstractVillager) return false;
        String name = entity.getClass().getName();
        if (!name.startsWith("net.dries007.tfc.common.entities.aquatic.")) return false;
        if (name.contains("Dolphin") || name.contains("Manatee") || name.contains("Turtle")
                || name.contains("Penguin") || name.contains("Octopoteuthis")) return false;
        // The employer's own water and the open country only.
        var owner = KingdomTerritories.get(level.getServer()).owner(level, entity.blockPosition());
        return owner == null || owner.equals(w.employer);
    }

    /** The nearest real fish that may be caught. */
    private static LivingEntity fish(ServerLevel level, Villager npc, KingdomNpcData.Worker w) {
        LivingEntity best = null;
        double distance = Double.MAX_VALUE;
        for (LivingEntity entity : level.getEntitiesOfClass(LivingEntity.class,
                npc.getBoundingBox().inflate(RADIUS))) {
            if (!catchable(level, w, entity)) continue;
            double current = entity.distanceTo(npc);
            if (current < distance) { distance = current; best = entity; }
        }
        return best;
    }
}
