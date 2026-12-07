package ru.projectkingdom.core;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.Button;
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
    private Button statePanelButton;
    private Button questPrevious, questNext, avalonButton, questFilter;
    private int questPage, selectedQuest, filter;
    private java.util.List<KingdomBookMenu.QuestLine> visibleQuests(){
        return menu.quests().stream().filter(q->filter==0||filter==1&&!q.completed()&&!q.locked()||filter==2&&q.completed()).toList();
    }

    private static String tr(String key, Object... args) {
        return Component.translatable("screen.kingdomnpc.quest." + key, args).getString();
    }

    private void updateQuestButtons() {
        if (questPrevious == null || questNext == null) return;
        boolean visible = selected == BookModel.Section.QUESTS;
        int count = visibleQuests().size();
        questPage = QuestJournalPages.clamp(questPage, count);
        questPrevious.visible = questNext.visible = visible;
        if(avalonButton!=null)avalonButton.visible=visible;
        if(questFilter!=null)questFilter.visible=visible;
        questPrevious.active = visible && questPage > 0;
        questNext.active = visible && questPage + 1 < QuestJournalPages.pageCount(count);
    }

    private void changeQuestPage(int delta) {
        questPage = QuestJournalPages.clamp(questPage + delta, visibleQuests().size());
        selectedQuest = QuestJournalPages.start(questPage, visibleQuests().size());
        updateQuestButtons();
    }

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
        var rightPage = KingdomBookLayout.rightPage();
        statePanelButton = addRenderableWidget(Button.builder(Component.literal("Управление государством"), b ->
                KingdomNetwork.CHANNEL.sendToServer(new ru.projectkingdom.state.KingdomStatePanelPacket(menu.containerId,
                        ru.projectkingdom.state.KingdomStatePanelPacket.Kind.OPEN, ru.projectkingdom.state.KingdomStatePanel.Tab.GOVERNMENT,0,-1,0,0,"")))
                .bounds(leftPos + rightPage.x() + 10, topPos + rightPage.bottom() - 28, rightPage.width()-20, 20).build());
        statePanelButton.visible = selected == BookModel.Section.STATE;
        int buttonY = topPos + rightPage.bottom() - 28;
        questPrevious = addRenderableWidget(Button.builder(Component.literal("◀"), button -> changeQuestPage(-1))
                .bounds(leftPos + rightPage.x() + 10, buttonY, 20, 15).build());
        questNext = addRenderableWidget(Button.builder(Component.literal("▶"), button -> changeQuestPage(1))
                .bounds(leftPos + rightPage.right() - 29, buttonY, 20, 15).build());
        avalonButton=addRenderableWidget(Button.builder(Component.literal("Авалон"), b->
                KingdomNetwork.CHANNEL.sendToServer(new ru.projectkingdom.network.OpenAvalonStartPacket(menu.containerId)))
                .bounds(leftPos + rightPage.x()+32, buttonY, rightPage.width()-64, 15).build());
        questFilter=addRenderableWidget(Button.builder(Component.literal("Все задания"), b->{
            filter=(filter+1)%3;questPage=0;selectedQuest=0;
            b.setMessage(Component.literal(filter==0?"Все задания":filter==1?"Активные":"Завершённые"));updateQuestButtons();
        }).bounds(leftPos+leftPage.x()+10, topPos+leftPage.bottom()-28,leftPage.width()-20,16).build());
        questPrevious.setTooltip(Tooltip.create(Component.translatable("screen.kingdomnpc.quest.previous")));
        questNext.setTooltip(Tooltip.create(Component.translatable("screen.kingdomnpc.quest.next")));
        updateQuestButtons();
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
                centerText(graphics, tr("progress", menu.completedQuests(), menu.quests().size()),
                        center, y + 22, BURGUNDY_DARK);
                if (selectedQuest >= 0 && selectedQuest < visibleQuests().size()) {
                    var quest = visibleQuests().get(selectedQuest);
                    label(graphics, tr(quest.completed() ? "completed" : quest.locked() ? "locked" : "available"), page.x() + 10, y + 36);
                    wrapped(graphics, quest.title() + ": " + quest.objective(), page, y + 48);
                    if(!quest.hint().isBlank())wrapped(graphics, quest.hint(), page, y + 100);
                } else {
                    wrapped(graphics, tr("empty"), page, y + 36);
                }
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

    /** Page through the server snapshot; selecting a row never records a quest fact. */
    private void renderQuests(GuiGraphics graphics, KingdomBookLayout.Rect page, int y) {
        var quests = visibleQuests();
        if (quests.isEmpty()) {
            wrapped(graphics, tr("empty"), page, y);
            return;
        }
        int start = QuestJournalPages.start(questPage, quests.size());
        int end = QuestJournalPages.end(questPage, quests.size());
        for (int index = start; index < end; index++) {
            var quest = quests.get(index);
            int line = y + (index - start) * 11;
            String mark = quest.completed() ? "✔ " : quest.locked() ? "· " : "▸ ";
            int color = quest.completed() ? SUCCESS : quest.locked() ? INK_MUTED : BURGUNDY_DARK;
            if (index == selectedQuest) graphics.fill(page.x() + 8, line - 1, page.right() - 7, line + 10, 0x55C6A46A);
            String title = mark + quest.title();
            if (font.width(title) > page.width() - 20)
                title = font.plainSubstrByWidth(title, page.width() - 26) + "…";
            graphics.drawString(font, KingdomFonts.readable(title), page.x() + 10, line, color, false);
        }
        centerText(graphics, tr("page", questPage + 1, QuestJournalPages.pageCount(quests.size())),
                page.x() + page.width() / 2, page.bottom() - 24, INK);
    }

    @Override public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (selected == BookModel.Section.QUESTS && button == 0) {
            var page = KingdomBookLayout.rightPage();
            double x = mouseX - leftPos, y = mouseY - topPos - page.y() - 34;
            if (x >= page.x() + 8 && x < page.right() - 7 && y >= 0 && y < QuestJournalPages.PAGE_SIZE * 11) {
                int index = QuestJournalPages.start(questPage, visibleQuests().size()) + (int)(y / 11);
                if (index < QuestJournalPages.end(questPage, visibleQuests().size())) {
                    selectedQuest = index;
                    return true;
                }
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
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
            updateQuestButtons();
            if(statePanelButton!=null)statePanelButton.visible=section==BookModel.Section.STATE;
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
