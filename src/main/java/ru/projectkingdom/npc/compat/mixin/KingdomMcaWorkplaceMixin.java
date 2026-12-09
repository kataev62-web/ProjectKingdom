package ru.projectkingdom.npc.compat.mixin;

import java.lang.reflect.Field;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.npc.Villager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ru.projectkingdom.network.OpenKingdomMcaManagementPacket;
import ru.projectkingdom.npc.compat.KingdomMcaWorkplace;

/**
 * The button «Работа» of MCA leads to the enterprises of the Kingdom.
 *
 * <p>MCA looks for a job site of the vanilla points of interest, the working
 * places of the Kingdom are not such points: MCA always answers «Не вижу ни
 * одного свободного рабочего места». A resident of the Kingdom is therefore
 * offered the real enterprises of his settlement instead.
 */
@Pseudo
@Mixin(targets = "forge.net.conczin.mca.entity.ai.Residency", remap = false)
public abstract class KingdomMcaWorkplaceMixin {
    @Inject(method = "setWorkplace", at = @At("HEAD"), cancellable = true, require = 0, remap = false)
    private void kingdom$workplace(ServerPlayer player, CallbackInfo ci) {
        Villager resident = resident();
        if (resident == null || player == null) return;
        if (!KingdomMcaWorkplace.handled(resident)) return;
        ci.cancel();
        OpenKingdomMcaManagementPacket.open(player, resident.getUUID());
    }

    /** The resident of the registry of MCA, read without a hard link to MCA. */
    private Villager resident() {
        try {
            Field field = getClass().getDeclaredField("entity");
            field.setAccessible(true);
            Object value = field.get(this);
            return value instanceof Villager resident ? resident : null;
        } catch (ReflectiveOperationException | RuntimeException absent) {
            return null;
        }
    }
}
