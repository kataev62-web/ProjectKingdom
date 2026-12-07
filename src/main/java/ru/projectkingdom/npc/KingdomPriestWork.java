package ru.projectkingdom.npc;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.ItemStack;

/**
 * The priest of the settlement.
 *
 * <p>He keeps the post of his own enterprise, the place where the settlement
 * gathers, and holds the rite of the community once a day: a real offering
 * leaves the raw storage of his employer, and the real morale of the real
 * residents of his settlement rises. No offering is created and no mood is
 * invented.
 */
public final class KingdomPriestWork {
    private KingdomPriestWork() {}
    /** The distance in which the priest reaches his post. */
    private static final double REACH = 3.0;
    /** The morale that one rite gives to the residents of the settlement. */
    private static final int RITE_MORALE = 5;

    public static boolean tick(ServerLevel level, Villager npc, KingdomNpcData.Worker w) {
        if (!KingdomProfessionWork.engaged(level, w, null)) return false;
        Container raw = KingdomProfessionWork.source(level, w);
        if (raw == null) return false;
        long day = day(level);
        if (day >= 0 && w.lastRiteDay == day) return false;
        // 1: the real offering leaves the real raw storage.
        int slot = offeringSlot(raw);
        if (slot < 0) return false;
        // 2: the priest keeps the post of his own enterprise.
        BlockPos post = post(level, w);
        if (post == null) return false;
        if (npc.distanceToSqr(post.getX() + 0.5, post.getY(), post.getZ() + 0.5) > REACH * REACH) {
            BlockPos stand = KingdomProfessionWork.approach(level, post);
            npc.getNavigation().moveTo(stand.getX() + 0.5, stand.getY(), stand.getZ() + 0.5, 0.8);
            return false;
        }
        // 3: the rite of the community: the real morale of the real residents
        // of the settlement rises.
        if (!raw.canTakeItem(raw, slot, raw.getItem(slot))) return false;
        ItemStack taken = raw.removeItem(slot, 1);
        if (taken.isEmpty()) return false;
        int raised = 0;
        for (KingdomNpcData.Worker resident : KingdomNpcData.get(level.getServer()).all()) {
            if (!settlement(w).equals(resident.settlement)) continue;
            if (resident.entityId.equals(w.entityId)) continue;
            if (resident.morale >= 100) continue;
            resident.morale = Math.min(100, resident.morale + RITE_MORALE);
            raised++;
        }
        w.morale = Math.min(100, w.morale + RITE_MORALE);
        w.lastRiteDay = day;
        w.skillXp++;
        raw.setChanged();
        KingdomNpcData.get(level.getServer()).setDirty();
        return raised > 0;
    }

    /**
     * The slot of the raw storage that holds a real offering.
     *
     * <p>An offering is a real thing of the rite: a candle, bread or a drink.
     */
    private static int offeringSlot(Container raw) {
        for (int slot = 0; slot < raw.getContainerSize(); slot++) {
            ItemStack stack = raw.getItem(slot);
            if (stack.isEmpty() || !raw.canTakeItem(raw, slot, stack)) continue;            if (!offering(stack)) continue;
            return slot;
        }
        return -1;
    }

    /** Whether the real item is a real offering of the rite. */
    static boolean offering(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        String id = KingdomResidentInventory.itemId(stack);
        if (id.isEmpty()) return false;
        if (id.contains("candle")) return true;
        if (NpcFieldWork.residentFood(stack)) return true;
        return KingdomResidentThirst.isDrink(stack);
    }

    /** The real core of the enterprise of the priest. */
    private static BlockPos post(ServerLevel level, KingdomNpcData.Worker w) {
        UUID enterprise = KingdomProfessionWork.enterprise(w);
        if (enterprise == null) return null;
        var core = KingdomEnterpriseData.get(level.getServer()).core(enterprise);
        if (core == null || !core.active()) return null;
        if (!core.dimension().equals(level.dimension().location().toString())) return null;
        BlockPos pos = BlockPos.of(core.packedPos());
        return level.hasChunkAt(pos) ? pos : null;
    }

    /** The settlement of the priest. */
    private static String settlement(KingdomNpcData.Worker w) {
        return w == null || w.settlement == null ? "" : w.settlement;
    }

    /** The day of the rite, the same calendar as the rest of the settlement. */
    private static long day(ServerLevel level) {
        long day = KingdomSeasonCalendar.totalDays(level.getServer());
        return day < 0 ? Math.max(0, level.getDayTime() / 24000L) : day;
    }
}
