package ru.projectkingdom.npc.compat.mixin;

import net.minecraft.world.entity.npc.Villager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import ru.projectkingdom.npc.compat.KingdomMcaEmployment;

/**
 * The profession of a resident of the Kingdom belongs to the Kingdom.
 *
 * <p>MCA recruits the guards of a village among its residents: a lumberjack or
 * a miner becomes a guard of MCA and loses his profession of the Kingdom. A
 * resident with a profession of the Kingdom is an important resident of MCA
 * and is never recruited.
 */
@Pseudo
@Mixin(targets = "forge.net.conczin.mca.entity.VillagerEntityMCA", remap = false)
public abstract class KingdomMcaGuardMixin {
    @Inject(method = "isProfessionImportant", at = @At("HEAD"), cancellable = true,
            require = 0, remap = false)
    private void kingdom$important(CallbackInfoReturnable<Boolean> ci) {
        if (!KingdomMcaEmployment.keepsProfession((Villager) (Object) this)) return;
        ci.setReturnValue(true);
    }
}
