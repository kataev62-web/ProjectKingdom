package ru.projectkingdom.npc;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * The server interface of the mint block of Avalon (task #09, §3).
 *
 * <p>The menu is a thin server surface: every button resolves the real containers
 * again and calls {@link KingdomMintService}. The client never sends an amount, a
 * price or a metal; it only says which button was pressed.
 *
 * <p>Nothing is moved out of the menu itself: the chest of the menu is a display.
 */
public final class KingdomAvalonMintMenu extends ChestMenu {
    /** The button of the minting run. */
    public static final int SLOT_MINT = 0;
    /** The button of the purchase of real metal. */
    public static final int SLOT_BUY = 1;
    /** The button that binds the treasury. */
    public static final int SLOT_BIND_TREASURY = 2;
    /** The button that binds the source of the metal. */
    public static final int SLOT_BIND_SOURCE = 3;
    /** The button of the report. */
    public static final int SLOT_REPORT = 4;
    /** The display of the daily limit. */
    public static final int SLOT_STATUS = 8;

    private final ServerPlayer operator;
    private final SimpleContainer display;

    private KingdomAvalonMintMenu(int id, Inventory inventory, ServerPlayer operator, SimpleContainer display) {
        super(MenuType.GENERIC_9x3, id, inventory, display, 3);
        this.operator = operator;
        this.display = display;
        draw();
    }

    /** Opens the mint interface for the administration of the server. */
    public static void open(ServerPlayer player) {
        if (player == null) return;
        player.openMenu(new SimpleMenuProvider((id, inventory, p) -> new KingdomAvalonMintMenu(
                id, inventory, player, new SimpleContainer(27)), Component.literal("Монетный двор Avalon")));
    }

    private void draw() {
        button(SLOT_MINT, Items.GOLD_INGOT, "ЧЕКАНИТЬ — сжечь слитки и выпустить монеты в казну");
        button(SLOT_BUY, Items.IRON_INGOT, "ЗАКУПИТЬ — купить слиток из сундука, на который смотрите");
        button(SLOT_BIND_TREASURY, Items.CHEST, "КАЗНА — привязать сундук с монетами (тот, на который смотрите)");
        button(SLOT_BIND_SOURCE, Items.BARREL, "ИСТОЧНИК — привязать сундук со слитками (тот, на который смотрите)");
        button(SLOT_REPORT, Items.BOOK, "ОТЧЁТ — рецепты, лимит и журнал эмиссии");
        var data = KingdomMintData.get(operator.getServer());
        ItemStack status = new ItemStack(KingdomCurrency.COPPER.get());
        status.setHoverName(Component.literal("Лимит выпуска: " + data.dailyCap() + " медных; сегодня выпущено: "
                + data.mintedToday() + "; всего выпущено: " + data.totalMintedValue()));
        display.setItem(SLOT_STATUS, status);
    }

    private void button(int slot, net.minecraft.world.item.Item item, String title) {
        ItemStack stack = new ItemStack(item);
        stack.setHoverName(Component.literal(title));
        display.setItem(slot, stack);
    }

    @Override
    public void clicked(int slotId, int button, ClickType clickType, Player player) {
        if (slotId < 0 || slotId >= display.getContainerSize()) {
            super.clicked(slotId, button, clickType, player);
            return;
        }
        if (clickType != ClickType.PICKUP) return;
        // The authority is checked again for every press: the role can be revoked.
        if (!KingdomMintService.isServerAdmin(operator)) {
            operator.sendSystemMessage(Component.literal(
                    "[Монетный двор] Роль администратора сервера больше не активна."));
            return;
        }
        switch (slotId) {
            case SLOT_MINT -> mint();
            case SLOT_BUY -> buy();
            case SLOT_BIND_TREASURY -> bind(true);
            case SLOT_BIND_SOURCE -> bind(false);
            case SLOT_REPORT -> report();
            default -> { }
        }
        draw();
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        // The menu carries no items: the real metal and the real coins live in the world.
        return ItemStack.EMPTY;
    }

    private void mint() {
        Container source = KingdomMintService.source(operator);
        Container treasury = KingdomMintService.treasury(operator);
        if (source == null || treasury == null) {
            operator.sendSystemMessage(Component.literal("[Монетный двор] Привяжите сундук с металлом и сундук-казну."));
            return;
        }
        if (source == treasury) {
            operator.sendSystemMessage(Component.literal(
                    "[Монетный двор] Источник металла и казна — разные сундуки."));
            return;
        }
        var status = KingdomMintService.mint(operator, source, treasury);
        operator.sendSystemMessage(Component.literal("[Монетный двор] " + KingdomMintService.message(status)));
    }

    private void buy() {
        Container seller = KingdomMintService.targeted(operator);
        Container treasury = KingdomMintService.treasury(operator);
        if (seller == null || treasury == null) {
            operator.sendSystemMessage(Component.literal(
                    "[Монетный двор] Посмотрите на сундук продавца и привяжите казну."));
            return;
        }
        if (seller == treasury) {
            operator.sendSystemMessage(Component.literal("[Монетный двор] Нельзя покупать металл в собственной казне."));
            return;
        }
        // The metal is taken from the real chest of the seller; the price is the
        // configured price of the administration.
        KingdomMintData.Metal metal = null;
        for (var entry : KingdomMintService.countIngots(seller).entrySet()) {
            KingdomMintData.Metal candidate = KingdomMintData.Metal.byId(entry.getKey());
            if (candidate != null) { metal = candidate; break; }
        }
        if (metal == null) {
            operator.sendSystemMessage(Component.literal("[Монетный двор] В сундуке нет слитков TFC."));
            return;
        }
        var status = KingdomMintService.buy(operator, seller, treasury, metal, 1, "block");
        operator.sendSystemMessage(Component.literal("[Монетный двор] " + KingdomMintService.message(status)));
    }

    private void bind(boolean treasury) {
        // The real target is the chest that the operator looks at.
        var hit = operator.pick(5.0F, 0.0F, false);
        if (!(hit instanceof net.minecraft.world.phys.BlockHitResult block)) {
            operator.sendSystemMessage(Component.literal("[Монетный двор] Посмотрите на сундук, который нужно привязать."));
            return;
        }
        if (KingdomContainerAccess.resolve(operator.serverLevel(), block.getBlockPos()) == null) {
            operator.sendSystemMessage(Component.literal("[Монетный двор] Это не контейнер."));
            return;
        }
        var data = KingdomMintData.get(operator.getServer());
        boolean ok = treasury
                ? data.bindTreasury(operator.serverLevel(), block.getBlockPos())
                : data.bindSource(operator.serverLevel(), block.getBlockPos());
        operator.sendSystemMessage(Component.literal(ok
                ? "[Монетный двор] " + (treasury ? "Казна" : "Источник металла") + " привязан(а)."
                : "[Монетный двор] Не удалось привязать контейнер."));
    }

    private void report() {
        var data = KingdomMintData.get(operator.getServer());
        var builder = new StringBuilder("[Монетный двор] Лимит: ").append(data.dailyCap())
                .append(" медных; сегодня: ").append(data.mintedToday())
                .append("; всего: ").append(data.totalMintedValue())
                .append("; слитков сожжено: ").append(data.totalConsumedIngots());
        for (KingdomMintData.Metal metal : KingdomMintData.Metal.values())
            builder.append("; ").append(metal.id()).append(": ")
                    .append(data.coinsPerIngot(metal)).append(" монет/слиток, закупка ")
                    .append(data.purchasePrice(metal)).append(" медных");
        operator.sendSystemMessage(Component.literal(builder.toString()));
        var journal = data.journal();
        int shown = Math.min(5, journal.size());
        for (int i = Math.max(0, journal.size() - shown); i < journal.size(); i++)
            operator.sendSystemMessage(Component.literal("[Монетный двор] Журнал: " + journal.get(i)));
    }
}
