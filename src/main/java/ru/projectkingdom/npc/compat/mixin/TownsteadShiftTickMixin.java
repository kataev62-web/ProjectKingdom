package ru.projectkingdom.npc.compat.mixin;

import net.minecraft.world.entity.npc.Villager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import ru.projectkingdom.npc.compat.KingdomMcaEmployment;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ru.projectkingdom.npc.KingdomMcaShiftArbiter;
import ru.projectkingdom.npc.KingdomResidentRestController;
import ru.projectkingdom.npc.compat.TownsteadNpcCompatibility;

/** Only native work/career systems yield; needs, consumption, family and personal life keep ticking. */
@Pseudo
@Mixin(targets = "com.aetherianartificer.townstead.tick.VillagerServerTickDispatcher", remap = false)
public abstract class TownsteadShiftTickMixin {
    @Inject(method = "tick(Lforge/net/conczin/mca/entity/VillagerEntityMCA;)V",
            at = @At("HEAD"), require = 1, remap = false)
    private static void kingdom$deferAutonomousTick(@Coerce Object resident, CallbackInfo ci) {
        if (!(resident instanceof Villager villager)
                || !(KingdomMcaShiftArbiter.onShift(villager.getUUID())
                    || KingdomResidentRestController.requiresRestControl(villager))) return;
        if (TownsteadNpcCompatibility.mustRest(villager)) {
            KingdomMcaShiftArbiter.release(villager);
        }
    }
    @Redirect(method = "runSteps", at = @At(value = "INVOKE",
            target = "Lcom/aetherianartificer/townstead/switchboard/Systems;on(Ljava/lang/String;)Z"),
            require = 1, remap = false)
    private static boolean kingdom$deferWorkSystem(String system, @Coerce Object resident,
                                                   long gameTime, boolean profiling) {
        if (resident instanceof Villager villager && TownsteadNpcCompatibility.deferNativeSystem(system,
                KingdomMcaEmployment.employed(villager), KingdomMcaShiftArbiter.onShift(villager.getUUID())
                    || KingdomResidentRestController.requiresRestControl(villager))) {
            TownsteadNpcCompatibility.recordDeferral();
            return false;
        }
        try {
            Class<?> systems = Class.forName("com.aetherianartificer.townstead.switchboard.Systems", false,
                    resident.getClass().getClassLoader());
            return Boolean.TRUE.equals(systems.getMethod("on", String.class).invoke(null, system));
        } catch (ReflectiveOperationException error) {
            throw new IllegalStateException("Townstead 0.8 switchboard contract changed", error);
        }
    }
}
