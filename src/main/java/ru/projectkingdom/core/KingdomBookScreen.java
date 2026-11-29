package ru.projectkingdom.core;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import ru.projectkingdom.network.KingdomNetwork;
import ru.projectkingdom.network.OpenKingdomMapsFromBookPacket;

public final class KingdomBookScreen extends AbstractContainerScreen<KingdomBookMenu> {
    private static final ResourceLocation BOOK_TEXTURE =
            new ResourceLocation("kingdomnpc", "textures/gui/player_book.png");
    private static final int INK = 0xFF352315;
    private static final int INK_MUTED = 0xFF735B37;
    private static final int LINE = 0xFFAA8A52;
    private static final int GOLD_DARK = 0xFF8C682E;
    private static final int GOLD = 0xFFD5B464;
    private static final int BURGUNDY_DARK = 0xFF43161A;
    private static final int BURGUNDY = 0xFF76262C;
    private static final int BURGUNDY_LIGHT = 0xFF984047;
    private static final int SUCCESS = 0xFF476A35;

    private BookModel.Section selected = BookModel.Section.PLAYER;
    private AbstractButton worldAtlasButton;

    public KingdomBookScreen(KingdomBookMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        imageWidth = KingdomBookLayout.WIDTH;
        imageHeight = KingdomBookLayout.HEIGHT;
    }

    @Override
    protected void init() {
        super.init();
        var leftPage = KingdomBookLayout.leftPage();
        worldAtlasButton = new AbstractButton(leftPos + leftPage.x() + 10,
                topPos + leftPage.y() + 130, leftPage.width() - 20, 20,
                Component.literal("Карты Kingdom")) {
            @Override public void onPress() {
                KingdomNetwork.CHANNEL.sendToServer(new OpenKingdomMapsFromBookPacket());
            }
            @Override protected void updateWidgetNarration(NarrationElementOutput narration) {
                defaultButtonNarrationText(narration);
            }
        };
        worldAtlasButton.visible = selected == BookModel.Section.WORLD || selected == BookModel.Section.STATE;
        addRenderableWidget(worldAtlasButton);
        var bounds = KingdomBookLayout.tabs();
        var sections = BookModel.Section.values();
        for (int index = 0; index < sections.length; index++) {
            var section = sections[index];
            var rect = bounds.get(index);
            var tab = new SectionTab(
                    leftPos + rect.x(), topPos + rect.y(), rect.width(), rect.height(), section);
            tab.setTooltip(Tooltip.create(Component.literal(section.title())));
            addRenderableWidget(tab);
        }
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        graphics.blit(BOOK_TEXTURE, leftPos, topPos, 0, 0,
                imageWidth, imageHeight, imageWidth, imageHeight);
    }

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY) {
        var left = KingdomBookLayout.leftPage();
        var right = KingdomBookLayout.rightPage();
        drawPageHeading(graphics, left, selected.title());
        drawPageHeading(graphics, right, rightHeading());
        renderLeftPage(graphics, left);
        renderRightPage(graphics, right);
        drawPageNumber(graphics, left, "I");
        drawPageNumber(graphics, right, "II");
    }

    private void renderLeftPage(GuiGraphics graphics, KingdomBookLayout.Rect page) {
        int center = page.x() + page.width() / 2;
        int y = page.y() + 31;
        graphics.renderItem(iconFor(selected), center - 8, y);

        switch (selected) {
            case PLAYER -> {
                centerText(graphics, playerName(), center, y + 23, INK);
                centerText(graphics, "● ПЕРСОНАЖ АКТИВЕН", center, y + 37, SUCCESS);
                divider(graphics, page, y + 54);
                wrapped(graphics, "Эта книга навсегда связана с вашим персонажем.", page, y + 64);
            }
            case FINANCE -> {
                centerText(graphics, "Личный счёт", center, y + 24, INK);
                centerText(graphics, formatAmount(menu.bankBalance()), center, y + 40, BURGUNDY_DARK);
                divider(graphics, page, y + 54);
                wrapped(graphics, "Средства в банке (медные монеты).", page, y + 64);
            }
            case STATE -> {
                wrapped(graphics, "Поселение: " + menu.town(), page, y + 24);
                wrapped(graphics, "Государство: " + menu.nation(), page, y + 66);
            }
            case WORLD -> wrapped(graphics, "Карты владений и общий атлас.", page, y + 24);
            case QUESTS -> {
                wrapped(graphics, "Квесты и поручения Avalon", page, y + 24);
                centerText(graphics, "Выполнено " + menu.completedQuests() + " из " + menu.quests().size(),
                        center, y + 44, BURGUNDY_DARK);
            }
        }
    }

    private void renderRightPage(GuiGraphics graphics, KingdomBookLayout.Rect page) {
        int x = page.x() + 10;
        int center = page.x() + page.width() / 2;
        int y = page.y() + 34;

        switch (selected) {
            case PLAYER -> {
                label(graphics, "ВЛАДЕЛЕЦ", x, y);
                centerText(graphics, playerName(), center, y + 16, INK);
                divider(graphics, page, y + 31);
                label(graphics, "СТАТУС КНИГИ", x, y + 43);
                graphics.drawString(font, KingdomFonts.readable("Выдана"), x, y + 58, SUCCESS, false);
                label(graphics, "Династия", x, y + 77);
                wrapped(graphics, menu.dynasty(), page, y + 90);
            }
            case FINANCE -> renderAmount(graphics, page, y, "Общий капитал", menu.totalCapital(),
                    "Банк, кошелёк и имущество персонажа.");
            case STATE -> {
                label(graphics, "Должности", x, y);
                wrapped(graphics, menu.civicRole(), page, y + 19);
                divider(graphics, page, y + 61);
                wrapped(graphics, "Управление поселением — в ратуше. Карты доступны слева.", page, y + 70);
            }
            case QUESTS -> renderQuests(graphics, page, y);
            case WORLD -> {
                label(graphics, "ЗЕМЕЛЬНАЯ КАРТА", x, y);
                wrapped(graphics, "Общий графический атлас, местоположение игрока и карты владений.", page, y + 19);
                divider(graphics, page, y + 61);
                wrapped(graphics, "Границы синхронизируются с сервером.", page, y + 70);
            }
        }
    }

    /** The journal of the quests of Avalon as it was sent by the server. */
    private void renderQuests(GuiGraphics graphics, KingdomBookLayout.Rect page, int y) {
        var quests = menu.quests();
        if (quests.isEmpty()) {
            wrapped(graphics, "Журнал заданий пока пуст: ни одно задание ещё не выполнено.", page, y);
            return;
        }
        int line = y;
        int shown = 0;
        for (var quest : quests) {
            if (shown >= 9 || line + 9 > page.bottom() - 14) break;
            String mark = quest.completed() ? "✔ " : quest.locked() ? "· " : "▸ ";
            int color = quest.completed() ? SUCCESS : quest.locked() ? INK_MUTED : BURGUNDY_DARK;
            graphics.drawString(font, KingdomFonts.readable(mark + quest.title()), page.x() + 10, line, color, false);
            line += 10;
            shown++;
        }
        int done = menu.completedQuests();
        divider(graphics, page, line + 2);
        wrapped(graphics, "Выполнено " + done + " из " + quests.size()
                + ". Награда отмечается в журнале: деньги выдаёт та система, которая совершила действие.",
                page, line + 12);
    }

    private void renderAmount(GuiGraphics graphics, KingdomBookLayout.Rect page, int y,
                              String caption, long amount, String description) {
        int center = page.x() + page.width() / 2;
        label(graphics, caption, page.x() + 10, y);
        centerText(graphics, formatAmount(amount), center, y + 21, BURGUNDY_DARK);
        centerText(graphics, "МОНЕТ", center, y + 36, INK_MUTED);
        divider(graphics, page, y + 54);
        wrapped(graphics, description, page, y + 65);
    }

    private void drawPageHeading(GuiGraphics graphics, KingdomBookLayout.Rect page, String text) {
        int center = page.x() + page.width() / 2;
        centerText(graphics, text, center, page.y() + 5, BURGUNDY_DARK);
        graphics.fill(page.x() + 9, page.y() + 18, page.right() - 8, page.y() + 19, LINE);
        graphics.fill(center - 14, page.y() + 17, center + 14, page.y() + 19, BURGUNDY);
    }

    private void drawPageNumber(GuiGraphics graphics, KingdomBookLayout.Rect page, String number) {
        centerText(graphics, number, page.x() + page.width() / 2, page.bottom() - 11, INK_MUTED);
    }

    private void divider(GuiGraphics graphics, KingdomBookLayout.Rect page, int y) {
        graphics.fill(page.x() + 12, y, page.right() - 11, y + 1, LINE);
    }

    private void label(GuiGraphics graphics, String text, int x, int y) {
        graphics.drawString(font, KingdomFonts.readable(text), x, y, INK_MUTED, false);
    }

    private void centerText(GuiGraphics graphics, String text, int centerX, int y, int color) {
        graphics.drawCenteredString(font, KingdomFonts.readable(font.width(text) > 112 ? font.plainSubstrByWidth(text, 108) + "…" : text), centerX, y, color);
    }

    private void wrapped(GuiGraphics graphics, String text, KingdomBookLayout.Rect page, int y) {
        graphics.drawWordWrap(font, KingdomFonts.readable(text), page.x() + 10, y, page.width() - 20, INK_MUTED);
    }

    private String rightHeading() {
        return switch (selected) {
            case PLAYER -> "Сведения";
            case FINANCE -> "Итог владений";
            case STATE -> "Государство";
            case QUESTS -> "Журнал";
            case WORLD -> "Мир";
        };
    }

    private String playerName() {
        return minecraft != null && minecraft.player != null
                ? minecraft.player.getName().getString()
                : "Игрок";
    }

    private static ItemStack iconFor(BookModel.Section section) {
        return new ItemStack(switch (section) {
            case PLAYER -> Items.PLAYER_HEAD;
            case FINANCE -> Items.GOLD_INGOT;
            case STATE -> Items.SHIELD;
            case QUESTS -> Items.WRITABLE_BOOK;
            case WORLD -> Items.COMPASS;
        });
    }

    private static String formatAmount(long amount) {
        return String.format(java.util.Locale.ROOT, "%,d", amount).replace(',', ' ');
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        super.render(graphics, mouseX, mouseY, partialTick);
        renderTooltip(graphics, mouseX, mouseY);
    }

    private final class SectionTab extends AbstractButton {
        private final BookModel.Section section;

        private SectionTab(int x, int y, int width, int height, BookModel.Section section) {
            super(x, y, width, height, Component.literal(section.title()));
            this.section = section;
        }

        @Override
        public void onPress() {
            selected = section;
            if (worldAtlasButton != null) worldAtlasButton.visible = section == BookModel.Section.WORLD || section == BookModel.Section.STATE;
        }

        @Override
        protected void updateWidgetNarration(NarrationElementOutput narration) {
            defaultButtonNarrationText(narration);
        }

        @Override
        protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
            boolean current = selected == section;
            int border = current ? GOLD : GOLD_DARK;
            int fill = current ? BURGUNDY_LIGHT : (isHoveredOrFocused() ? BURGUNDY : BURGUNDY_DARK);
            int x = getX();
            int y = getY();
            graphics.fill(x + 4, y, x + width - 3, y + height, border);
            graphics.fill(x + 1, y + 4, x + width, y + height - 4, border);
            graphics.fill(x + 5, y + 2, x + width - 4, y + height - 2, fill);
            graphics.fill(x + 3, y + 5, x + width - 2, y + height - 5, fill);
            graphics.fill(x + width - 2, y + 8, x + width + 5, y + height - 8,
                    current ? GOLD : BURGUNDY_DARK);
            graphics.renderItem(iconFor(section), x + 5, y + 4);
        }
    }
}
