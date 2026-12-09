package ru.projectkingdom.npc.compat.mixin;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ru.projectkingdom.network.KingdomNetwork;
import ru.projectkingdom.network.OpenKingdomMcaManagementPacket;
import ru.projectkingdom.network.KingdomResidentHomeBindingPacket;
import com.mojang.logging.LogUtils;

/**
 * The request of the Kingdom directly in the original screen of MCA.
 *
 * <p>MCA builds the tree of its widgets itself: every layout of the screen
 * starts with {@code clearWidgets()}. The buttons of the Kingdom are added
 * after that call, in the tail of the layout, so they survive every rebuild
 * of the tree and never disappear from the screen.
 *
 * <p>The buttons live in the lower left corner: the original interface of MCA
 * keeps its own place.
 */
@Pseudo
@Mixin(targets = {
        "forge.net.conczin.mca.client.gui.AbstractDynamicScreen",
        "forge.net.mca.client.gui.AbstractDynamicScreen" }, remap = false)
public abstract class KingdomMcaScreenMixin extends Screen {
    /** The buttons of the Kingdom, per screen. */
    @Unique private static final Map<Object, List<Button>> KINGDOM_BUTTONS = new WeakHashMap<>();

    protected KingdomMcaScreenMixin(Component title) { super(title); }

    @Inject(method = "setLayout", at = @At("TAIL"), require = 0, remap = false)
    private void kingdom$managementEntry(String layout, CallbackInfo ci) {
        addKingdomButtons();
    }

    @Inject(method = {"init", "m_7856_"}, at = @At("TAIL"), require = 0, remap = false)
    private void kingdom$managementEntryInit(CallbackInfo ci) {
        addKingdomButtons();
    }

    /** Adds the buttons of the Kingdom, once per layout of the screen. */
    @Unique private void addKingdomButtons() {
        try {
            Entity resident = resident();
            if (resident == null) return;
            for (Button button : KINGDOM_BUTTONS.getOrDefault(this, List.of()))
                removeWidget(button);
            KINGDOM_BUTTONS.put(this, new ArrayList<>());
            Button management = Button.builder(Component.literal("Королевство"), button ->
                    KingdomNetwork.CHANNEL.sendToServer(new OpenKingdomMcaManagementPacket(resident.getUUID())))
                    .bounds(8, height - 28, 120, 20).build();
            Button home = Button.builder(Component.literal("Дом / личный сундук"), button ->
                    KingdomNetwork.CHANNEL.sendToServer(new KingdomResidentHomeBindingPacket(resident.getUUID())))
                    .bounds(134, height - 28, 150, 20).build();
            var buttons = new ArrayList<Button>();
            buttons.add(addRenderableWidget(management));
            buttons.add(addRenderableWidget(home));
            KINGDOM_BUTTONS.put(this, buttons);
        } catch (RuntimeException failure) {
            LogUtils.getLogger().warn("[Kingdom] The buttons of the Kingdom are not available: "
                    + failure.toString());
        }
    }

    /** The resident of the screen of MCA, found in the hierarchy of the screen. */
    @Unique private Entity resident() {
        for (Class<?> type = getClass(); type != null && type != Screen.class; type = type.getSuperclass()) {
            try {
                Field field = type.getDeclaredField("villager");
                field.setAccessible(true);
                Object value = field.get(this);
                if (value instanceof Entity resident) return resident;
            } catch (NoSuchFieldException absent) {
                // The next class of the hierarchy may hold the resident.
            } catch (IllegalAccessException | RuntimeException failure) {
                return null;
            }
        }
        return null;
    }
}
