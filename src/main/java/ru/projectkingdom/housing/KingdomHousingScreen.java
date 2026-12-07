package ru.projectkingdom.housing;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ClickType;

/**
 * The desk of a house: the owner sees the household, the free places, the rent
 * and the term and decides who lives there.
 *
 * <p>The buttons are the action slots of the server menu: a button sends the
 * click of its slot and the server performs the action.
 */
public final class KingdomHousingScreen extends AbstractContainerScreen<KingdomHousingMenu> {
    public KingdomHousingScreen(KingdomHousingMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        this.imageWidth = 240;
        this.imageHeight = 196;
        this.inventoryLabelY = 999;
    }

    @Override protected void init() {
        super.init();
        int x = leftPos + 15;
        int y = topPos + 86;
        addRenderableWidget(Button.builder(Component.literal("Поселить жильца"),
                b -> click(KingdomHousingMenu.ACTION_SETTLE)).bounds(x, y, 100, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Мест +1"),
                b -> click(KingdomHousingMenu.ACTION_CAPACITY_UP)).bounds(x + 105, y, 100, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Мест -1"),
                b -> click(KingdomHousingMenu.ACTION_CAPACITY_DOWN)).bounds(x, y + 22, 100, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Аренда +5"),
                b -> click(KingdomHousingMenu.ACTION_PRICE_UP)).bounds(x + 105, y + 22, 100, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Аренда -5"),
                b -> click(KingdomHousingMenu.ACTION_PRICE_DOWN)).bounds(x, y + 44, 100, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Срок аренды"),
                b -> click(KingdomHousingMenu.ACTION_TERM)).bounds(x + 105, y + 44, 100, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Жилец выезжает"),
                b -> click(KingdomHousingMenu.ACTION_EVICT)).bounds(x, y + 66, 100, 20).build());
    }

    /** The click of the action slot reaches the server menu. */
    private void click(int action) {
        if (minecraft == null || minecraft.player == null || menu == null) return;
        minecraft.gameMode.handleInventoryMouseClick(menu.containerId, action, 0,
                ClickType.PICKUP, minecraft.player);
    }

    @Override protected void renderBg(GuiGraphics g, float partial, int mx, int my) {
        g.fill(leftPos - 3, topPos - 3, leftPos + imageWidth + 3, topPos + imageHeight + 3, 0xFF382719);
        g.fill(leftPos, topPos, leftPos + imageWidth, topPos + imageHeight, 0xFFDECC9E);
        g.fill(leftPos + 7, topPos + 7, leftPos + imageWidth - 7, topPos + imageHeight - 7, 0xFFF3E5C1);
        g.fill(leftPos + 12, topPos + 12, leftPos + imageWidth - 12, topPos + 13, 0xFF9A6B37);
        g.fill(leftPos + 12, topPos + 78, leftPos + imageWidth - 12, topPos + 79, 0xFFBA996A);
    }

    @Override protected void renderLabels(GuiGraphics g, int mx, int my) {
        g.drawCenteredString(font, "ЖИЛОЙ ДОМ", imageWidth / 2, 20, 0xFF49311D);
        g.drawString(font, "Владелец: " + menu.ownerName(), 15, 32, 0xFF49311D, false);
        g.drawString(font, "Мест: " + menu.capacity() + ", свободно: " + menu.freeSlots(), 15, 44, 0xFF49311D, false);
        g.drawString(font, "Аренда: " + menu.price() + " мед. за " + menu.days() + " дн.", 15, 56, 0xFF49311D, false);
        String residents = menu.residents().isEmpty() ? "никто" : String.join(", ", menu.residents());
        g.drawString(font, "Жильцы: " + residents, 15, 68, 0xFF49311D, false);
    }

    @Override public void render(GuiGraphics g, int mx, int my, float partial) {
        renderBackground(g);
        super.render(g, mx, my, partial);
        renderTooltip(g, mx, my);
    }
}
