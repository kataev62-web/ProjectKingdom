package ru.projectkingdom.life;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.registries.ForgeRegistries;

/** Optional LSO-aware medicine selection, kept free of a hard compile dependency. */
public final class KingdomLifeMedical {
    private KingdomLifeMedical() {}
    public static boolean isMedicine(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        if (stack.is(KingdomLifeRegistry.BANDAGE.get())) return true;
        var id = ForgeRegistries.ITEMS.getKey(stack.getItem());
        if (id == null || !id.getNamespace().equals("legendarysurvivaloverhaul")) return false;
        String path = id.getPath().toLowerCase(java.util.Locale.ROOT);
        return path.contains("bandage") || path.contains("medkit") || path.contains("medicine") || path.contains("healing");
    }
    /** Heals real health and removes LSO-origin effects only when actual medicine was consumed. */
    public static boolean treat(LivingEntity patient, ItemStack medicine) {
        if (!canTreat(patient, medicine)) return false;
        boolean removedEffect = false;
        for (MobEffectInstance active : java.util.List.copyOf(patient.getActiveEffects())) {
            var id = BuiltInRegistries.MOB_EFFECT.getKey(active.getEffect());
            if (id != null && id.getNamespace().equals("legendarysurvivaloverhaul"))
                removedEffect |= patient.removeEffect(active.getEffect());
        }
        boolean injured = patient.getHealth() < patient.getMaxHealth();
        if (!injured && !removedEffect) return false;
        patient.heal(Math.min(6.0F, patient.getMaxHealth() - patient.getHealth()));
        return true;
    }
    public static boolean canTreat(LivingEntity patient, ItemStack medicine) {
        if (patient == null || !isMedicine(medicine)) return false;
        if (patient.getHealth() < patient.getMaxHealth()) return true;
        return patient.getActiveEffects().stream().anyMatch(active -> {
            var id = BuiltInRegistries.MOB_EFFECT.getKey(active.getEffect());
            return id != null && id.getNamespace().equals("legendarysurvivaloverhaul");
        });
    }
}
