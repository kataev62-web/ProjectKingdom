package ru.projectkingdom.npc.compat.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The capacity of a settlement belongs to the Kingdom.
 *
 * <p>MCA counts the beds of a village by its own points of interest and uses
 * the number as the limit of its population. The Kingdom owns the capacity of
 * a settlement: the real beds of its houses and the bunks of its taverns. The
 * count of MCA is therefore never applied: one settlement has one capacity,
 * the same number on the blueprint of MCA and in the town hall.
 */
@Pseudo
@Mixin(targets = {
        "forge.net.conczin.mca.server.world.data.Village",
        "forge.net.mca.server.world.data.Village" }, remap = false)
public abstract class KingdomMcaVillageMixin {
    @Inject(method = "updateMaxPopulation", at = @At("HEAD"), cancellable = true,
            require = 0, remap = false)
    private void kingdom$capacity(CallbackInfo ci) {
        ci.cancel();
    }
}
