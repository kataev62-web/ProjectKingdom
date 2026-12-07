package ru.projectkingdom.trade;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import ru.projectkingdom.npc.KingdomCurrency;
import ru.projectkingdom.npc.KingdomPhysicalCash;

/**
 * The server menu of a market.
 *
 * <p>The menu shows the goods of the market with their price and their real
 * stock, the real money of the cashbox and the price per unit. Every action
 * is settled on the server: the client only asks, the server moves the real
 * coins and the real goods.
 */
public final class KingdomMarketMenu extends ChestMenu {
    public static final int GOODS_SLOT = 9;
    public static final int GOODS_SLOTS = 9;
    public static final int CASH_SLOT = 18;
    public static final int PRICE_SLOT = 19;
    public static final int SELL_SLOT = 20;
    public static final int OFFER_SLOT = 21;
    public static final int HINT_SLOT = 22;
    private static final int CONTAINER_SLOTS = 27;

    private final ServerPlayer viewer;
    private final SimpleContainer icons;
    private final KingdomMarketData data;
    private final KingdomMarketData.Market market;
    private final BlockPos pos;
    private final List<String> shown = new ArrayList<>();
    private boolean processing;

    private KingdomMarketMenu(int id, Inventory inventory, ServerPlayer viewer, SimpleContainer icons,
                              KingdomMarketData data, KingdomMarketData.Market market, BlockPos pos) {
        super(MenuType.GENERIC_9x3, id, inventory, icons, 3);
        this.viewer = viewer;
        this.icons = icons;
        this.data = data;
        this.market = market;
        this.pos = pos;
        draw();
    }

    /** Opens the market of a real place, false when the market is not ready. */
    public static boolean open(ServerPlayer player, BlockPos pos) {
        if (player == null || pos == null) return false;
        ServerLevel level = player.serverLevel();
        var market = KingdomMarketService.market(level, pos);
        if (market == null) {
            player.sendSystemMessage(Component.literal("[Рынок] Рынок не зарегистрирован."));
            return false;
        }
        if (market.warehouse == null || market.cashbox == null) {
            player.sendSystemMessage(Component.literal(
                    "[Рынок] Сначала привяжите склад и кассу: Shift+ПКМ по рынку пустой рукой."));
            return false;
        }
        var data = KingdomMarketData.get(player.getServer());
        player.openMenu(new SimpleMenuProvider((id, inventory, p) -> new KingdomMarketMenu(id, inventory, player,
                new SimpleContainer(CONTAINER_SLOTS), data, market, pos), Component.literal("Рынок")));
        return true;
    }

    private void draw() {
        // The offer of the player survives every redraw of the menu.
        ItemStack offer = icons.getItem(OFFER_SLOT).copy();
        shown.clear();
        for (int slot = 0; slot < CONTAINER_SLOTS; slot++) icons.setItem(slot, ItemStack.EMPTY);
        int index = 0;
        for (var entry : market.goods.entrySet()) {
            if (index >= GOODS_SLOTS) break;
            var id = ResourceLocation.tryParse(entry.getKey());
            if (id == null || !BuiltInRegistries.ITEM.containsKey(id)) continue;
            ItemStack icon = new ItemStack(BuiltInRegistries.ITEM.get(id));
            icon.getOrCreateTag().putBoolean(KingdomMarketService.ICON_TAG, true);
            icon.setHoverName(Component.literal("Товар: " + icon.getItem().getDescription().getString()
                    + " | " + market.priceCopper + " мед./шт. | в наличии: " + entry.getValue()
                    + " | ЛКМ — купить 1 шт."));
            icons.setItem(GOODS_SLOT + index, icon);
            shown.add(entry.getKey());
            index++;
        }
        ItemStack cash = new ItemStack(Items.GOLD_INGOT);
        cash.setHoverName(Component.literal("Касса рынка: " + cashValue() + " медных"));
        icons.setItem(CASH_SLOT, cash);
        ItemStack price = new ItemStack(Items.EMERALD);
        price.setHoverName(Component.literal("Цена за единицу: " + market.priceCopper + " медных"
                + " | Shift+ЛКМ с монетами на курсоре — изменить цену"));
        icons.setItem(PRICE_SLOT, price);
        ItemStack sell = new ItemStack(Items.EMERALD_BLOCK);
        sell.setHoverName(Component.literal("ПРОДАТЬ товар из слота " + (OFFER_SLOT + 1)
                + " — нажмите сюда"));
        icons.setItem(SELL_SLOT, sell);
        ItemStack hint = new ItemStack(Items.CHEST);
        hint.setHoverName(Component.literal("Выложить товар: положите его в слот " + (OFFER_SLOT + 1)
                + " и нажмите «Продать»."));
        icons.setItem(HINT_SLOT, hint);
        if (!offer.isEmpty()) icons.setItem(OFFER_SLOT, offer);
    }

    private long cashValue() {
        var cashbox = KingdomMarketService.cashbox(viewer.serverLevel(), market);
        return cashbox == null ? 0 : Math.max(0, KingdomPhysicalCash.value(cashbox));
    }

    private static String name(String itemId) {
        var id = ResourceLocation.tryParse(itemId);
        if (id == null || !BuiltInRegistries.ITEM.containsKey(id)) return itemId;
        return BuiltInRegistries.ITEM.get(id).getDescription().getString();
    }

    private void message(String text) {
        viewer.sendSystemMessage(Component.literal("[Рынок] " + text));
    }

    @Override public void clicked(int slotId, int button, ClickType type, Player player) {
        if (player != viewer || viewer.level().isClientSide || processing) return;
        if (slotId >= 0 && slotId < CONTAINER_SLOTS) {
            if (type == ClickType.PICKUP && slotId >= GOODS_SLOT && slotId < GOODS_SLOT + GOODS_SLOTS) {
                buy(slotId - GOODS_SLOT);
                return;
            }
            if (type == ClickType.PICKUP && slotId == SELL_SLOT) {
                sell();
                return;
            }
            if (type == ClickType.QUICK_MOVE && slotId == PRICE_SLOT) {
                setPrice();
                return;
            }
            // Only the offer slot accepts an item; every other slot is a picture.
            if (slotId != OFFER_SLOT) return;
            // Coins are not a good of a market: they are its money.
            if (!getCarried().isEmpty() && KingdomCurrency.value(getCarried()) > 0) return;
            super.clicked(slotId, button, type, player);
            return;
        }
        super.clicked(slotId, button, type, player);
    }

    @Override public ItemStack quickMoveStack(Player player, int index) {
        // The market carries no items: the real coins and the real goods live in the world.
        return ItemStack.EMPTY;
    }

    @Override public boolean stillValid(Player player) {
        if (player != viewer || !viewer.isAlive() || viewer.isRemoved()) return false;
        if (!viewer.serverLevel().dimension().location().toString().equals(market.dimension)) return false;
        return pos.distSqr(viewer.blockPosition()) <= 64;
    }

    private void buy(int index) {
        if (index < 0 || index >= shown.size()) {
            message("Товар больше не выставлен.");
            return;
        }
        ServerLevel level = viewer.serverLevel();
        var cashbox = KingdomMarketService.cashbox(level, market);
        var warehouse = KingdomMarketService.warehouse(level, market);
        if (cashbox == null || warehouse == null) {
            message("Склад или касса рынка недоступны.");
            return;
        }
        String itemId = shown.get(index);
        processing = true;
        try {
            boolean bought = KingdomMarketService.buyFromMarket(data, market, cashbox, warehouse, itemId, 1,
                    market.priceCopper, KingdomMarketService.playerPayment(viewer), viewer.getInventory(),
                    viewer.getUUID(), day(level));
            if (bought) {
                var item=BuiltInRegistries.ITEM.get(new ResourceLocation(itemId));
                ru.projectkingdom.quest.AvalonQuestHooks.purchase(viewer,new ItemStack(item));
                message("Куплено: " + name(itemId) + " за " + market.priceCopper + " медных.");
            }
            else message("Покупка не состоялась: не хватает монет, места или товара.");
        } finally {
            processing = false;
            draw();
            broadcastChanges();
        }
    }

    private void sell() {
        ItemStack offer = icons.getItem(OFFER_SLOT);
        if (offer.isEmpty()) {
            message("Положите товар в слот " + (OFFER_SLOT + 1) + ".");
            return;
        }
        ServerLevel level = viewer.serverLevel();
        var cashbox = KingdomMarketService.cashbox(level, market);
        var warehouse = KingdomMarketService.warehouse(level, market);
        if (cashbox == null || warehouse == null) {
            message("Склад или касса рынка недоступны.");
            return;
        }
        String itemId = BuiltInRegistries.ITEM.getKey(offer.getItem()).toString();
        int amount = offer.getCount();
        processing = true;
        try {
            boolean sold = KingdomMarketService.sellToMarket(data, market, cashbox, warehouse, itemId, amount,
                    market.priceCopper, icons, KingdomMarketService.playerPayout(viewer), viewer.getUUID(), day(level));
            if (sold) {
                ru.projectkingdom.quest.AvalonQuestHooks.recordVerified(viewer,ru.projectkingdom.quest.AvalonQuestHooks.Fact.TRADE_SETTLED);
                message("Продано: " + name(itemId) + " x" + amount + " за " + (market.priceCopper * amount) + " медных.");
            }
            else message("Продажа не состоялась: в кассе не хватает монет или склад полон.");
        } finally {
            processing = false;
            draw();
            broadcastChanges();
        }
    }

    private void setPrice() {
        ItemStack carried = getCarried();
        if (carried == null || carried.isEmpty()) {
            message("Положите монеты на курсор и нажмите Shift+ЛКМ по значку цены.");
            return;
        }
        long value = KingdomCurrency.value(carried);
        if (value <= 0) {
            message("Нужны монеты Королевства.");
            return;
        }
        if (market.owner != null && !market.owner.equals(viewer.getUUID()) && !viewer.hasPermissions(2)) {
            message("Цену меняет владелец рынка.");
            return;
        }
        ItemStack change = carried.copy();
        carried.setCount(0);
        if (!viewer.getInventory().add(change)) viewer.drop(change, false);
        market.priceCopper = value;
        data.setDirty();
        message("Цена за единицу: " + value + " медных.");
        draw();
        broadcastChanges();
    }

    private static long day(ServerLevel level) {
        return Math.max(0, level.getDayTime() / 24000L);
    }
}
