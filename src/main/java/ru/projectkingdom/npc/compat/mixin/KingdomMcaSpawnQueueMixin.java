package ru.projectkingdom.npc.compat.mixin;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.npc.Villager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import ru.projectkingdom.npc.compat.KingdomMcaResidents;

/**
 * The identity of a resident of the Kingdom is never replaced.
 *
 * <p>MCA replaces every ordinary villager by a villager of MCA and gives the
 * new villager a new identity. A resident of the Kingdom would lose his
 * identity, his contracts, his home and his name, and the registry of the
 * Kingdom would keep a record of a villager that does not exist any more. The
 * residents of the Kingdom are therefore never replaced: only the villagers
 * that belong to nobody are taken over by MCA.
 */
@Pseudo
@Mixin(targets = {
        "forge.net.conczin.mca.server.SpawnQueue",
        "forge.net.mca.server.SpawnQueue" }, remap = false)
public abstract class KingdomMcaSpawnQueueMixin {
    @Inject(method = "addVillager", at = @At("HEAD"), cancellable = true,
            require = 0, remap = false)
    private void kingdom$identity(Entity entity, CallbackInfoReturnable<Boolean> ci) {
        if (!(entity instanceof Villager villager)) return;
        if (!KingdomMcaResidents.registered(villager)) return;
        ci.setReturnValue(false);
    }
}
