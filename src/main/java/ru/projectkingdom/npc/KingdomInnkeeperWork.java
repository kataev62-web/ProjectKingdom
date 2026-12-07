package ru.projectkingdom.npc;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.npc.Villager;
import ru.projectkingdom.enterprise.EnterpriseKind;
import ru.projectkingdom.settlement.KingdomTavernProvisions;

/**
 * The keeper of the inn.
 *
 * <p>He serves a real guest with a real portion of the real pantry of his
 * own tavern: the food leaves the pantry, enters the real bag of the guest
 * and feeds him with the real nutrition of the food. No meal is invented and
 * no guest is fed without food.
 */
public final class KingdomInnkeeperWork {
    private KingdomInnkeeperWork() {}
    private static final double REACH = 16.0;

    public static boolean tick(ServerLevel level, Villager npc, KingdomNpcData.Worker w) {
        if (!KingdomProfessionWork.engaged(level, w, EnterpriseKind.TAVERN)) return false;
        UUID enterprise = KingdomProfessionWork.enterprise(w);
        if (enterprise == null) return false;
        BlockPos tavern = tavern(level, enterprise);
        if (tavern == null) return false;
        // 1: a real guest that waits at the inn is served with a real portion.
        KingdomNpcData.Worker guest = guest(level, w, tavern);
        if (guest == null) return false;
        KingdomTavernProvisions.Portion portion = KingdomTavernProvisions.choose(level, enterprise);
        if (portion == null || portion.item() == null || portion.item().isEmpty()) return false;
        Container bag = KingdomResidentInventory.personal(entityOf(level, guest));
        if (bag == null || !KingdomResidentInventory.hasRoom(bag, portion.item())) return false;
        if (!KingdomTavernProvisions.consume(portion)) return false;
        if (!KingdomResidentInventory.insert(bag, portion.item())) {
            // The portion returns to the pantry instead of vanishing.
            portion.container().setItem(portion.slot(), portion.item());
            return false;
        }
        if (portion.nutrition() != null) KingdomNpcNutrition.eat(guest, portion.nutrition());
        else guest.hunger = Math.min(100, guest.hunger + 20);
        guest.lastMealDay = day(level);
        KingdomNpcData.get(level.getServer()).setDirty();
        w.skillXp++;
        return true;
    }

    /** The real core of the tavern of the innkeeper. */
    private static BlockPos tavern(ServerLevel level, UUID enterprise) {
        var core = KingdomEnterpriseData.get(level.getServer()).core(enterprise);
        if (core == null || !core.active()) return null;
        BlockPos pos = BlockPos.of(core.packedPos());
        return level.hasChunkAt(pos) ? pos : null;
    }

    /** A real free resident that waits at the inn and has not eaten today. */
    private static KingdomNpcData.Worker guest(ServerLevel level, KingdomNpcData.Worker w,
                                                BlockPos tavern) {
        long day = day(level);
        for (KingdomNpcData.Worker candidate : KingdomNpcData.get(level.getServer()).all()) {
            if (candidate.entityId.equals(w.entityId)) continue;
            if (!"free".equals(candidate.job) || candidate.employer != null) continue;
            if (candidate.lastMealDay >= day) continue;
            if (!candidate.dimension.equals(w.dimension)) continue;
            Villager entity = entityOf(level, candidate);
            if (entity == null || !entity.isAlive()) continue;
            if (entity.distanceToSqr(tavern.getX() + 0.5, tavern.getY() + 0.5,
                    tavern.getZ() + 0.5) > REACH * REACH) continue;
            return candidate;
        }
        return null;
    }

    /**
     * The day of the meal of the resident.
     *
     * <p>The whole settlement counts the days of the calendar of TFC: the
     * municipal canteen, the own farm of the resident and the tavern of the
     * settlement all write the same number into {@code lastMealDay}. The
     * innkeeper must use the same clock, otherwise a guest that has already
     * eaten today looks hungry to him and a guest that has not eaten looks
     * fed.
     */
    private static long day(ServerLevel level) {
        long day = KingdomSeasonCalendar.totalDays(level.getServer());
        if (day >= 0) return day;
        return Math.max(0, level.getDayTime() / 24000L);
    }

    private static Villager entityOf(ServerLevel level, KingdomNpcData.Worker w) {
        var entity = level.getEntity(w.entityId);
        return entity instanceof Villager villager ? villager : null;
    }
}
