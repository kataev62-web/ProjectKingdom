package ru.projectkingdom.npc;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.npc.Villager;

/**
 * The guard of the settlement.
 *
 * <p>The guard holds its real post, the real core of its own enterprise, and
 * meets a real attacker with the real damage of a villager. It never creates
 * a threat and never strikes a resident or a citizen of another town.
 */
public final class KingdomGuardWork {
    private KingdomGuardWork() {}
    private static final double RADIUS = 14.0;
    private static final double REACH = 3.0;

    public static boolean tick(ServerLevel level, Villager npc, KingdomNpcData.Worker w) {
        if (!KingdomProfessionWork.engaged(level, w, null)) return false;
        // 1: a real attacker near the post is met with real damage.
        LivingEntity threat = threat(level, npc, w);
        if (threat != null) {
            if (npc.distanceToSqr(threat.getX(), threat.getY(), threat.getZ()) > REACH * REACH) {
                npc.getNavigation().moveTo(threat.getX(), threat.getY(), threat.getZ(), 0.9);
                return false;
            }
            if (threat.hurt(level.damageSources().mobAttack(npc), KingdomProfessionWork.damage(npc))) {
                w.skillXp++;
                w.energy = Math.max(0, w.energy - 1);
                KingdomNpcData.get(level.getServer()).setDirty();
            }
            return false;
        }
        // 2: the guard holds the real post of its own enterprise.
        BlockPos post = post(level, w);
        if (post == null) return false;
        if (npc.distanceToSqr(post.getX() + 0.5, post.getY(), post.getZ() + 0.5) > 4.0) {
            // The core of the enterprise is solid: the guard stands beside it.
            BlockPos stand = KingdomProfessionWork.approach(level, post);
            npc.getNavigation().moveTo(stand.getX() + 0.5, stand.getY(), stand.getZ() + 0.5, 0.7);
        }
        return false;
    }

    /** The real core of the enterprise of the guard. */
    private static BlockPos post(ServerLevel level, KingdomNpcData.Worker w) {
        UUID company = KingdomProfessionWork.enterprise(w);
        if (company == null) return null;
        var core = KingdomEnterpriseData.get(level.getServer()).core(company);
        if (core == null || !core.active()) return null;
        if (!core.dimension().equals(w.dimension)) return null;
        BlockPos pos = BlockPos.of(core.packedPos());
        return level.hasChunkAt(pos) ? pos : null;
    }

    /** A real hostile creature near the guard; residents are never a threat. */
    private static LivingEntity threat(ServerLevel level, Villager npc, KingdomNpcData.Worker w) {
        LivingEntity best = null;
        double distance = Double.MAX_VALUE;
        for (LivingEntity entity : level.getEntitiesOfClass(LivingEntity.class,
                npc.getBoundingBox().inflate(RADIUS))) {
            if (!(entity instanceof net.minecraft.world.entity.monster.Enemy hostile)) continue;
            if (!entity.isAlive() || entity.isBaby()) continue;
            if (entity.getUUID().equals(w.entityId)) continue;
            double current = entity.distanceTo(npc);
            if (current < distance) { distance = current; best = entity; }
        }
        return best;
    }
}
