package ru.projectkingdom.npc.compat.mixin;

import java.lang.reflect.Field;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ru.projectkingdom.network.KingdomNetwork;
import ru.projectkingdom.network.OpenKingdomMcaManagementPacket;
import ru.projectkingdom.network.KingdomResidentHomeBindingPacket;

/** Adds the request directly to MCA's original interaction screen. */
@Pseudo
@Mixin(targets = "forge.net.conczin.mca.client.gui.InteractScreen", remap = false)
public abstract class KingdomMcaScreenMixin extends Screen {
    protected KingdomMcaScreenMixin(Component title) { super(title); }
    @Inject(method = {"init", "m_7856_"}, at = @At("TAIL"), require = 1, remap = false)
    private void kingdom$managementEntry(CallbackInfo ci) {
        try {
            Field field = getClass().getDeclaredField("villager");
            field.setAccessible(true);
            if (!(field.get(this) instanceof Entity resident)) return;
            addRenderableWidget(Button.builder(Component.literal("Королевство"), button ->
                    KingdomNetwork.CHANNEL.sendToServer(new OpenKingdomMcaManagementPacket(resident.getUUID())))
                    .bounds(width - 112, 6, 106, 20).build());
            addRenderableWidget(Button.builder(Component.literal("Дом / личный сундук"), button -> {
                    KingdomNetwork.CHANNEL.sendToServer(new KingdomResidentHomeBindingPacket(resident.getUUID()));
                    onClose();
                }).bounds(width - 152, 30, 146, 20).build());
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            // Unknown optional MCA version keeps its ordinary screen intact.
        }
    }
}
