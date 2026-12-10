package ru.projectkingdom.npc.compat.mixin;

import java.lang.reflect.Field;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ru.projectkingdom.npc.compat.KingdomMcaBuildingTypes;
import ru.projectkingdom.npc.compat.KingdomMcaReflect;

/**
 * The blueprint of MCA shows the settlement of the Kingdom.
 *
 * <p>The interface of MCA stays as it is: the map of the village, the pages of
 * the catalogue, the rank and the rules. The Kingdom adds to the map the
 * borders of the settlement, the real population of the settlement and the
 * number of the free beds of its houses and of its taverns. Every label is
 * written in full: no Russian name of a settlement is cut on the blueprint.
 */
@Pseudo
@Mixin(targets = {
        "forge.net.conczin.mca.client.gui.BlueprintScreen",
        "forge.net.mca.client.gui.BlueprintScreen" }, remap = false)
public abstract class KingdomMcaBlueprintMixin extends Screen {
    protected KingdomMcaBlueprintMixin(Component title) { super(title); }

    @Inject(method = "m_88315_", at = @At("TAIL"), require = 0, remap = false)
    private void kingdom$settlement(GuiGraphics graphics, int mouseX, int mouseY,
                                    float partialTick, CallbackInfo ci) {
        try {
            Object village = village();
            if (village == null) return;
            drawBorders(graphics, village);
            drawSummary(graphics, village);
        } catch (RuntimeException failure) {
            // The overlay of the Kingdom is an addition: the blueprint of MCA
            // stays usable even when the data of the Kingdom are not there.
        }
    }

    /** The village of MCA that the blueprint shows. */
    @Unique
    private Object village() {
        try {
            Field field = getClass().getDeclaredField("village");
            field.setAccessible(true);
            return field.get(this);
        } catch (ReflectiveOperationException | RuntimeException absent) {
            return null;
        }
    }

    /** The borders of the settlement on the map of MCA. */
    @Unique
    private void drawBorders(GuiGraphics graphics, Object village) {
        int[] box = KingdomMcaReflect.box(village);
        int count = Math.max(Math.max(box[3] - box[0] + 1, box[4] - box[1] + 1),
                box[5] - box[2] + 1);
        int mapSize = 75;
        int originY = height / 2 + 8;
        float scale = Math.min((float) mapSize / (count + 3) * 2.0F, 2.0F);
        var center = KingdomMcaReflect.center(village);
        int x0 = (int) (width / 2 + (box[0] - center.getX()) * scale);
        int y0 = (int) (originY + (box[2] - center.getZ()) * scale);
        int x1 = (int) (width / 2 + (box[3] - center.getX()) * scale);
        int y1 = (int) (originY + (box[5] - center.getZ()) * scale);
        int color = 0x99FFD966;
        graphics.fill(x0, y0, x1, y0 + 1, color);
        graphics.fill(x0, y1 - 1, x1, y1, color);
        graphics.fill(x0, y0, x0 + 1, y1, color);
        graphics.fill(x1 - 1, y0, x1, y1, color);
    }

    /** The population, the free beds and the plots of the settlement. */
    @Unique
    private void drawSummary(GuiGraphics graphics, Object village) {
        int population = KingdomMcaReflect.population(village);
        int capacity = KingdomMcaReflect.beds(village);
        int free = Math.max(0, capacity - population);
        int freePlots = 0, leasedPlots = 0;
        for (Object building : KingdomMcaReflect.buildings(village).values()) {
            String type = KingdomMcaReflect.buildingType(building);
            if (KingdomMcaBuildingTypes.PLOT_FREE.equals(type)) freePlots++;
            else if (KingdomMcaBuildingTypes.PLOT_LEASED.equals(type)) leasedPlots++;
        }
        int x = width / 2 - 75;
        int y = height / 2 + 92;
        line(graphics, x, y, "Население поселения: " + population + " из " + capacity + " мест");
        line(graphics, x, y + 11, "Свободных жилых мест: " + free);
        line(graphics, x, y + 22, "Участков свободно: " + freePlots
                + ", арендовано: " + leasedPlots);
    }

    /** One line of the summary, written in full. */
    @Unique
    private void line(GuiGraphics graphics, int x, int y, String text) {
        graphics.fill(x - 2, y - 2, x + font.width(text) + 2, y + 10, 0xC0101010);
        graphics.drawString(font, text, x, y, 0xFFFFFFFF, false);
    }
}
