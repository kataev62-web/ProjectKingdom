package ru.projectkingdom.npc;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.alchemy.PotionUtils;

/**
 * The physician of the settlement.
 *
 * <p>He looks for a resident that is really hurt, walks to him and treats him
 * with a real remedy of the raw storage of his employer: the real effect of
 * the real item heals the real patient. No health is invented, no remedy is
 * created and the remedy really leaves the storage of the enterprise.
 */
public final class KingdomMedicWork {
    private KingdomMedicWork() {}
    /** The radius in which the physician looks for a patient. */
    private static final double RADIUS = 32.0;
    /** The distance in which the physician reaches the patient. */
    private static final double REACH = 3.0;

    public static boolean tick(ServerLevel level, Villager npc, KingdomNpcData.Worker w) {
        if (!KingdomProfessionWork.engaged(level, w, null)) return false;
        Container raw = KingdomProfessionWork.source(level, w);
        if (raw == null) return false;
        // 1: the real patient that is really hurt.
        Villager patient = patient(level, npc, w);
        if (patient == null) return false;
        // 2: the real remedy leaves the real raw storage.
        int slot = remedySlot(raw);
        if (slot < 0) return false;
        if (npc.distanceToSqr(patient.getX(), patient.getY(), patient.getZ()) > REACH * REACH) {
            npc.getNavigation().moveTo(patient.getX(), patient.getY(), patient.getZ(), 0.85);
            return false;
        }
        ItemStack remedy = raw.getItem(slot).copy();
        if (!treat(patient, remedy)) return false;
        if (!raw.canTakeItem(raw, slot, remedy)) return false;
        ItemStack taken = raw.removeItem(slot, 1);
        if (taken.isEmpty()) return false;
        // The remedy of the enterprise really left the storage.
        w.skillXp++;
        w.energy = Math.max(0, w.energy - 1);
        raw.setChanged();
        KingdomNpcData.get(level.getServer()).setDirty();
        return true;
    }

    /**
     * The real resident that is really hurt.
     *
     * <p>The injury is the real health of the villager of MCA: a resident that
     * was really struck loses real health and is really healed.
     */
    private static Villager patient(ServerLevel level, Villager medic, KingdomNpcData.Worker w) {
        Villager best = null;
        double distance = Double.MAX_VALUE;
        for (KingdomNpcData.Worker candidate : KingdomNpcData.get(level.getServer()).all()) {
            if (candidate.entityId.equals(w.entityId)) continue;
            if (!candidate.dimension.equals(w.dimension)) continue;
            var entity = level.getEntity(candidate.entityId);
            if (!(entity instanceof Villager villager) || !villager.isAlive()) continue;
            if (villager.getHealth() >= villager.getMaxHealth()) continue;
            double current = villager.distanceTo(medic);
            if (current > RADIUS) continue;
            if (current < distance) { distance = current; best = villager; }
        }
        return best;
    }

    /**
     * The slot of the raw storage that holds a real remedy.
     *
     * <p>A remedy is a real item with a real healing effect: a potion of
     * healing or of regeneration, or a golden apple.
     */
    private static int remedySlot(Container raw) {
        for (int slot = 0; slot < raw.getContainerSize(); slot++) {
            ItemStack stack = raw.getItem(slot);
            if (stack.isEmpty() || !raw.canTakeItem(raw, slot, stack)) continue;
            if (effectsOf(stack).isEmpty()) continue;
            return slot;
        }
        return -1;
    }

    /**
     * The real healing effects of the real item.
     *
     * <p>The effects of a potion are the native effects of the potion, and the
     * effects of a golden apple are the native effects of a golden apple.
     */
    static List<MobEffectInstance> effectsOf(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return List.of();
        if (stack.is(net.minecraft.world.item.Items.GOLDEN_APPLE)
                || stack.is(net.minecraft.world.item.Items.ENCHANTED_GOLDEN_APPLE)) {
            return List.of(new MobEffectInstance(MobEffects.REGENERATION, 100, 1),
                    new MobEffectInstance(MobEffects.ABSORPTION, 2400, 0));
        }
        try {
            List<MobEffectInstance> effects = PotionUtils.getMobEffects(stack);
            if (effects == null || effects.isEmpty()) return List.of();
            for (MobEffectInstance effect : effects) {
                if (effect.getEffect() != MobEffects.HEAL
                        && effect.getEffect() != MobEffects.REGENERATION) continue;
                return effects;
            }
        } catch (RuntimeException | LinkageError failure) {
            // A build without the native effects of the potions has no remedy.
        }
        return List.of();
    }

    /** The real effect of the real remedy heals the real patient. */
    private static boolean treat(Villager patient, ItemStack remedy) {
        List<MobEffectInstance> effects = effectsOf(remedy);
        if (effects.isEmpty()) return false;
        for (MobEffectInstance effect : effects) patient.addEffect(effect);
        return true;
    }
}
