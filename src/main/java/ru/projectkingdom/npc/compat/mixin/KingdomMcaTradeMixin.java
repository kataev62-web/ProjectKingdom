package ru.projectkingdom.npc.compat.mixin;

import net.minecraft.world.entity.npc.Villager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import ru.projectkingdom.npc.compat.KingdomMcaEmployment;

/** A salaried Kingdom employee does not also offer an independent emerald shop. */
@Pseudo
@Mixin(targets = "forge.net.conczin.mca.entity.VillagerEntityMCA", remap = false)
public abstract class KingdomMcaTradeMixin {
    @Inject(method = "canTradeWithProfession", at = @At("HEAD"), cancellable = true, remap = false)
    private void kingdom$contractTrade(CallbackInfoReturnable<Boolean> ci) {
        if (KingdomMcaEmployment.employed((Villager) (Object) this)) ci.setReturnValue(false);
    }
}
