package ru.projectkingdom.npc.compat.mixin;

import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * One mechanism of new residents: the Kingdom.
 *
 * <p>MCA rolls the arrival of an adventurer, of a cultist or of a wandering
 * trader at the inn of a village every minute. The rolls fill a tavern of two
 * beds with dozens of visitors and the messages of the arrival never stop. The
 * Kingdom settles the residents of a settlement itself, one arrival per day,
 * only with a free bed and only with real food: the arrivals of MCA are
 * therefore closed for good.
 */
@Pseudo
@Mixin(targets = {
        "forge.net.conczin.mca.server.world.data.villageComponents.VillageInnManager",
        "forge.net.mca.server.world.data.villageComponents.VillageInnManager" }, remap = false)
public abstract class KingdomMcaInnMixin {
    @Inject(method = "updateInn", at = @At("HEAD"), cancellable = true,
            require = 0, remap = false)
    private void kingdom$inn(ServerLevel world, CallbackInfo ci) {
        ci.cancel();
    }
}
