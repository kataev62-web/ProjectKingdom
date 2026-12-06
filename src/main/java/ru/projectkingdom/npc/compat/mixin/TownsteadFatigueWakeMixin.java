package ru.projectkingdom.npc.compat.mixin;

import net.minecraft.world.entity.npc.Villager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Redirect;
import ru.projectkingdom.npc.KingdomResidentRestController;

/** Native needs continue, but a second fatigue policy must not immediately
 * wake an MCA resident whose observed Kingdom fatigue still requires rest. */
@Pseudo
@Mixin(targets="com.aetherianartificer.townstead.tick.FatigueVillagerTicker",remap=false)
public abstract class TownsteadFatigueWakeMixin {
    @Redirect(method="tick",at=@At(value="INVOKE",target="Lcom/aetherianartificer/townstead/fatigue/RestDecision;shouldWake()Z"),require=1,remap=false)
    private static boolean kingdom$keepObservedFatigueSleep(@Coerce Object decision,@Coerce Object actor){
        if(actor instanceof Villager resident&&KingdomResidentRestController.requiresRestControl(resident))return false;
        try{return Boolean.TRUE.equals(decision.getClass().getMethod("shouldWake").invoke(decision));}
        catch(ReflectiveOperationException error){throw new IllegalStateException("Townstead rest decision API changed",error);}
    }
}
