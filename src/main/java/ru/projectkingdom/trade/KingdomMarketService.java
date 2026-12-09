package ru.projectkingdom.trade;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import ru.projectkingdom.economy.MoneyDenomination;
import ru.projectkingdom.npc.KingdomContainerAccess;
import ru.projectkingdom.npc.KingdomCurrency;
import ru.projectkingdom.npc.KingdomNpcCareerPolicy;
import ru.projectkingdom.npc.KingdomNpcData;
import ru.projectkingdom.npc.KingdomPhysicalCash;
import ru.projectkingdom.npc.KingdomResidentInventory;

/**
 * The trade of a market.
 *
 * <p>Nothing here is virtual: the price, the goods and the money are real. A
 * buyer pays with real coins that land in the real cashbox of the market, and
 * the goods leave the real warehouse for the real inventory of the buyer. A
 * trade that cannot be completed changes nothing at all: the coins, the goods
 * and the listing stay exactly as they were.
 *
 * <p>Every operation is written into the history of the market, so that the
 * owner of the market can read what really happened.
 */
public final class KingdomMarketService {
    private KingdomMarketService() {}

    /** The marker of the pictures of the market; they are never real goods. */
    public static final String ICON_TAG = "kingdomnpc:market_icon";

    /** A market that offers a good for a known price. */
    public record Offer(UUID marketId, String dimension, BlockPos pos, String itemId,
                        long unitPrice, int available) {}

    /** The real money of a buyer: it moves real coins into the cashbox of a market. */
    public interface Payment {
        /** The real money that this buyer owns right now, in copper units. */
        long available();
        /** Moves real coins of the given value into the cashbox of the market. */
        boolean pay(Container cashbox, long amount);
    }

    /** The real money of a market: it pays the seller from the real cashbox. */
    public interface Payout {
        /** The real money that the cashbox holds right now, in copper units. */
        long available(Container cashbox);
        /** Pays the seller from the cashbox of the market. */
        boolean pay(Container cashbox, long amount, Container recipient);
    }

    private static final Map<MinecraftServer, Map<UUID, Binding>> SESSIONS = new WeakHashMap<>();

    private record Binding(UUID marketId, int stage) {}

    /** The market that stands at a real place, null when there is none. */
    public static KingdomMarketData.Market market(ServerLevel level, BlockPos pos) {
        if (level == null || pos == null) return null;
        var data = KingdomMarketData.get(level.getServer());
        String dimension = level.dimension().location().toString();
        var market = data.marketAt(dimension, pos);
        if (market != null) return market;
        // A market whose record was lost is restored from its own block.
        if (level.getBlockEntity(pos) instanceof KingdomMarketBlockEntity core && core.owner() != null) {
            market = data.create(dimension, pos, core.owner());
            if (market != null) {
                core.bind(market.id, core.owner());
                data.setDirty();
            }
        }
        return market;
    }

    /** The real cashbox of a market, null when it is not bound or not loaded. */
    public static Container cashbox(ServerLevel level, KingdomMarketData.Market market) {
        if (level == null || market == null || market.cashbox == null) return null;
        if (!market.dimension.equals(level.dimension().location().toString())) return null;
        return KingdomContainerAccess.resolve(level, market.cashbox);
    }

    /** The real goods warehouse of a market, null when it is not bound or not loaded. */
    public static Container warehouse(ServerLevel level, KingdomMarketData.Market market) {
        if (level == null || market == null || market.warehouse == null) return null;
        if (!market.dimension.equals(level.dimension().location().toString())) return null;
        return KingdomContainerAccess.resolve(level, market.warehouse);
    }

    /** The markets that sell a good, the cheapest first. */
    public static List<Offer> offers(KingdomMarketData data, String itemId,
                                     java.util.function.Predicate<KingdomMarketData.Market> present) {
        if (data == null || itemId == null) return List.of();
        List<Offer> found = new ArrayList<>();
        for (var market : data.all()) {
            if (present != null && !present.test(market)) continue;
            int listed = market.listed(itemId);
            if (listed <= 0) continue;
            found.add(new Offer(market.id, market.dimension, market.pos, itemId,
                    market.priceCopper, listed));
        }
        found.sort(Comparator.comparingLong(Offer::unitPrice).thenComparing(offer -> offer.pos().asLong()));
        return List.copyOf(found);
    }

    /** The cheapest offer that the buyer can really pay for, null when none is affordable. */
    public static Offer chooseOffer(List<Offer> offers, long savings) {
        if (offers == null || savings <= 0) return null;
        Offer best = null;
        for (Offer offer : offers) {
            if (offer == null || offer.unitPrice() <= 0 || offer.unitPrice() > savings) continue;
            if (best == null || offer.unitPrice() < best.unitPrice()) best = offer;
        }
        return best;
    }

    /**
     * Buys goods of a market with the real money of a buyer.
     *
     * <p>The coins of the buyer land in the real cashbox, the goods leave the
     * real warehouse and appear in the real inventory of the buyer. When any
     * of this fails, nothing changes: the coins, the goods and the listing of
     * the market stay as they were.
     */
    public static boolean buyFromMarket(KingdomMarketData data, KingdomMarketData.Market market,
                                        Container cashbox, Container warehouse, String itemId, int amount,
                                        long unitPrice, Payment payment, Container buyer,
                                        UUID actor, long day) {
        if (data == null || market == null || cashbox == null || warehouse == null || payment == null
                || buyer == null || actor == null || itemId == null || amount <= 0 || unitPrice <= 0) return false;
        if (unitPrice != market.priceCopper) return false;
        long total = unitPrice * amount;
        if (total > 1_000_000L) return false;
        Item item = itemOf(itemId);
        if (item == null) return false;
        if (market.listed(itemId) < amount) return false;
        if (count(warehouse, item) < amount) return false;
        if (room(buyer, new ItemStack(item), amount) < amount) return false;
        if (payment.available() < total) return false;

        List<ItemStack> cashSnapshot = snapshot(cashbox);
        List<ItemStack> stockSnapshot = snapshot(warehouse);
        int taken = 0;
        int inserted = 0;
        try {
            if (!payment.pay(cashbox, total)) {
                restore(cashbox, cashSnapshot);
                return false;
            }
            taken = take(warehouse, item, amount);
            if (taken != amount) throw new IllegalStateException("Kingdom market: the stock changed during the trade");
            inserted = put(buyer, new ItemStack(item, amount));
            if (inserted != amount) throw new IllegalStateException("Kingdom market: the buyer refused the goods");
        } catch (RuntimeException failure) {
            restore(cashbox, cashSnapshot);
            restore(warehouse, stockSnapshot);
            if (inserted > 0) take(buyer, item, inserted);
            return false;
        }
        market.unlist(itemId, amount);
        market.record(new KingdomMarketData.Operation(day, actor, itemId, amount, unitPrice, total, false));
        data.setDirty();
        return true;
    }

    /**
     * Sells goods to a market.
     *
     * <p>The goods of the seller really enter the warehouse of the market and
     * the real coins of the cashbox really pay the seller. A failed trade
     * changes nothing.
     */
    public static boolean sellToMarket(KingdomMarketData data, KingdomMarketData.Market market,
                                       Container cashbox, Container warehouse, String itemId, int amount,
                                       long unitPrice, Container seller, Payout payout,
                                       UUID actor, long day) {
        if (data == null || market == null || cashbox == null || warehouse == null || seller == null
                || payout == null || actor == null || itemId == null || amount <= 0 || unitPrice <= 0) return false;
        if (unitPrice != market.priceCopper) return false;
        long total = unitPrice * amount;
        if (total > 1_000_000L) return false;
        Item item = itemOf(itemId);
        if (item == null) return false;
        if (count(seller, item) < amount) return false;
        if (room(warehouse, new ItemStack(item), amount) < amount) return false;
        if (payout.available(cashbox) < total) return false;

        List<ItemStack> cashSnapshot = snapshot(cashbox);
        List<ItemStack> stockSnapshot = snapshot(warehouse);
        List<ItemStack> sellerSnapshot = snapshot(seller);
        int taken = 0;
        int inserted = 0;
        try {
            taken = take(seller, item, amount);
            if (taken != amount) throw new IllegalStateException("Kingdom market: the seller changed during the trade");
            inserted = put(warehouse, new ItemStack(item, amount));
            if (inserted != amount) throw new IllegalStateException("Kingdom market: the warehouse refused the goods");
            if (!payout.pay(cashbox, total, seller)) throw new IllegalStateException("Kingdom market: the till refused to pay");
        } catch (RuntimeException failure) {
            restore(cashbox, cashSnapshot);
            restore(warehouse, stockSnapshot);
            restore(seller, sellerSnapshot);
            return false;
        }
        market.list(itemId, amount);
        market.record(new KingdomMarketData.Operation(day, actor, itemId, amount, unitPrice, total, true));
        data.setDirty();
        return true;
    }

    /** Moves goods from a personal bag into a real chest. */
    public static int deliver(Container target, Container source, String itemId, int amount) {
        if (target == null || source == null || itemId == null || amount <= 0) return 0;
        Item item = itemOf(itemId);
        if (item == null) return 0;
        int free = Math.min(amount, room(target, new ItemStack(item), amount));
        if (free <= 0) return 0;
        int moved = take(source, item, free);
        if (moved <= 0) return 0;
        ItemStack payload = new ItemStack(item, moved);
        int inserted = put(target, payload);
        if (inserted < moved && !payload.isEmpty()) put(source, payload);
        return inserted;
    }

    /** The real money of a player: the coins of the wallet leave for the cashbox. */
    public static Payment playerPayment(ServerPlayer player) {
        return new Payment() {
            @Override public long available() {
                return KingdomCurrency.balance(player);
            }
            @Override public boolean pay(Container cashbox, long amount) {
                return KingdomPhysicalCash.deposit(player, cashbox, amount);
            }
        };
    }

    /** The real money of a market that pays a player from its cashbox. */
    public static Payout playerPayout(ServerPlayer player) {
        return new Payout() {
            @Override public long available(Container cashbox) {
                return KingdomPhysicalCash.value(cashbox);
            }
            @Override public boolean pay(Container cashbox, long amount, Container recipient) {
                return KingdomPhysicalCash.withdraw(player, cashbox, amount);
            }
        };
    }

    /** The real money of a resident: the coins of the wage purse leave for the cashbox. */
    public static Payment pursePayment(KingdomNpcData.Worker worker) {
        return new Payment() {
            @Override public long available() {
                return KingdomNpcCareerPolicy.physicalSavings(worker);
            }
            @Override public boolean pay(Container cashbox, long amount) {
                return payFromPurse(worker, cashbox, amount);
            }
        };
    }

    /**
     * Buys goods of a market with the real coins of the wage purse of a resident.
     *
     * <p>The resident must really stand at the market: the goods land in the
     * real personal bag of the resident and the coins in the real cashbox.
     */
    public static boolean buyForNpc(MinecraftServer server, ServerLevel level, Villager npc,
                                    KingdomNpcData.Worker worker, KingdomMarketData.Market market,
                                    String itemId, int amount) {
        if (server == null || level == null || npc == null || worker == null || market == null) return false;
        if (!market.dimension.equals(level.dimension().location().toString())) return false;
        if (!market.dimension.equals(worker.dimension)) return false;
        if (!npc.isAlive() || !npc.getUUID().equals(worker.entityId)) return false;
        Container cashbox = cashbox(level, market);
        Container warehouse = warehouse(level, market);
        Container bag = KingdomResidentInventory.personal(npc);
        if (cashbox == null || warehouse == null || bag == null) return false;
        if (npc.distanceToSqr(market.pos.getX() + 0.5, market.pos.getY() + 0.5,
                market.pos.getZ() + 0.5) > 36.0) return false;
        long day = Math.max(0, level.getDayTime() / 24000L);
        boolean bought = buyFromMarket(KingdomMarketData.get(server), market, cashbox, warehouse, itemId,
                amount, market.priceCopper, pursePayment(worker), bag, worker.entityId, day);
        if (bought) {
            KingdomResidentInventory.syncToWorker(worker, bag);
            KingdomNpcData.get(server).setDirty();
        }
        return bought;
    }

    // --- the binding of the real containers ---------------------------------

    /** Starts the binding of the warehouse and the cashbox of a market. */
    public static void beginBinding(ServerPlayer player, BlockPos pos) {
        if (player == null || pos == null) return;
        var market = market(player.serverLevel(), pos);
        if (market == null) {
            player.sendSystemMessage(Component.literal("[Рынок] Рынок не зарегистрирован."));
            return;
        }
        if (market.owner != null && !market.owner.equals(player.getUUID()) && !player.hasPermissions(2)) {
            player.sendSystemMessage(Component.literal("[Рынок] Это рынок другого владельца."));
            return;
        }
        SESSIONS.computeIfAbsent(player.getServer(), ignored -> new HashMap<>())
                .put(player.getUUID(), new Binding(market.id, 0));
        player.sendSystemMessage(Component.literal(
                "[Рынок] Привязка склада: ПКМ по сундуку с товарами пустой рукой."));
    }

    /** Binds the container that the player clicked during a binding session. */
    public static boolean bindContainer(ServerPlayer player, BlockPos pos) {
        if (player == null || pos == null) return false;
        var sessions = SESSIONS.get(player.getServer());
        if (sessions == null) return false;
        Binding binding = sessions.get(player.getUUID());
        if (binding == null) return false;
        var data = KingdomMarketData.get(player.getServer());
        var market = data.market(binding.marketId());
        if (market == null) {
            sessions.remove(player.getUUID());
            return false;
        }
        if (!market.dimension.equals(player.serverLevel().dimension().location().toString())) {
            player.sendSystemMessage(Component.literal("[Рынок] Рынок находится в другом измерении."));
            return true;
        }
        if (KingdomContainerAccess.resolve(player.serverLevel(), pos) == null) {
            player.sendSystemMessage(Component.literal("[Рынок] Нужен обычный сундук, бочка или ящик."));
            return true;
        }
        if (binding.stage() == 0) {
            if (pos.equals(market.cashbox)) {
                player.sendSystemMessage(Component.literal("[Рынок] Это уже касса: сначала привяжите другой склад."));
                return true;
            }
            market.warehouse = pos.immutable();
            sessions.put(player.getUUID(), new Binding(binding.marketId(), 1));
            data.setDirty();
            player.sendSystemMessage(Component.literal("[Рынок] Склад товаров привязан. Теперь ПКМ по сундуку с кассой."));
        } else {
            if (pos.equals(market.warehouse)) {
                player.sendSystemMessage(Component.literal("[Рынок] Это уже склад: касса должна быть другой."));
                return true;
            }
            market.cashbox = pos.immutable();
            sessions.remove(player.getUUID());
            data.setDirty();
            player.sendSystemMessage(Component.literal("[Рынок] Касса привязана. Рынок готов к торговле."));
        }
        return true;
    }

    // --- the real money of a resident ---------------------------------------

    /** Moves exact coins of the wage purse of a resident into a real cashbox. */
    private static boolean payFromPurse(KingdomNpcData.Worker worker, Container cashbox, long amount) {
        if (worker == null || cashbox == null || amount <= 0 || amount > 1_000_000L) return false;
        long goldValue = MoneyDenomination.GOLD.copperValue();
        long silverValue = MoneyDenomination.SILVER.copperValue();
        long copperValue = MoneyDenomination.COPPER.copperValue();
        long gold = 0, silver = 0, copper = 0;
        for (ItemStack stack : worker.wagePurse) {
            if (stack == null || stack.isEmpty()) continue;
            long value = KingdomCurrency.value(stack);
            if (value == goldValue) gold += stack.getCount();
            else if (value == silverValue) silver += stack.getCount();
            else if (value == copperValue) copper += stack.getCount();
        }
        long maxGold = Math.min(gold, amount / goldValue);
        long[] selection = null;
        for (long g = maxGold; g >= 0 && selection == null; g--) {
            long afterGold = amount - g * goldValue;
            long maxSilver = Math.min(silver, afterGold / silverValue);
            long minSilver = afterGold <= copper ? 0 : (afterGold - copper + silverValue - 1) / silverValue;
            if (minSilver > maxSilver) continue;
            long s = maxSilver, c = afterGold - s * silverValue;
            if (c <= copper) selection = new long[]{g, s, c};
        }
        if (selection == null) return false;
        List<ItemStack> cashSnapshot = snapshot(cashbox);
        for (int kind = 0; kind < selection.length; kind++) {
            long need = selection[kind];
            if (need <= 0) continue;
            Item coin = coinItem(kind);
            if (coin == null) {
                restore(cashbox, cashSnapshot);
                return false;
            }
            long left = need;
            while (left > 0) {
                int put = (int) Math.min(left, coin.getMaxStackSize());
                ItemStack part = new ItemStack(coin, put);
                if (putAll(cashbox, part) != put) {
                    restore(cashbox, cashSnapshot);
                    return false;
                }
                left -= put;
            }
        }
        for (int kind = 0; kind < selection.length; kind++) {
            if (selection[kind] <= 0) continue;
            if (!takeFromPurse(worker, coinItem(kind), selection[kind])) {
                restore(cashbox, cashSnapshot);
                return false;
            }
        }
        cashbox.setChanged();
        return true;
    }

    private static Item coinItem(int kind) {
        return switch (kind) {
            case 0 -> KingdomCurrency.GOLD.get();
            case 1 -> KingdomCurrency.SILVER.get();
            default -> KingdomCurrency.COPPER.get();
        };
    }

    private static boolean takeFromPurse(KingdomNpcData.Worker worker, Item coin, long count) {
        if (worker == null || coin == null || count <= 0) return false;
        long left = count;
        for (int index = 0; index < worker.wagePurse.size() && left > 0; index++) {
            ItemStack stack = worker.wagePurse.get(index);
            if (stack == null || stack.isEmpty() || !stack.is(coin)) continue;
            int take = (int) Math.min(left, stack.getCount());
            stack.shrink(take);
            left -= take;
        }
        worker.wagePurse.removeIf(ItemStack::isEmpty);
        return left == 0;
    }

    // --- the containers -----------------------------------------------------

    private static Item itemOf(String itemId) {
        ResourceLocation id = ResourceLocation.tryParse(itemId);
        if (id == null || !BuiltInRegistries.ITEM.containsKey(id)) return null;
        Item item = BuiltInRegistries.ITEM.get(id);
        return item == null || item == Items.AIR ? null : item;
    }

    private static List<ItemStack> snapshot(Container container) {
        List<ItemStack> copy = new ArrayList<>(container.getContainerSize());
        for (int slot = 0; slot < container.getContainerSize(); slot++) copy.add(container.getItem(slot).copy());
        return copy;
    }

    private static void restore(Container container, List<ItemStack> copy) {
        for (int slot = 0; slot < copy.size() && slot < container.getContainerSize(); slot++)
            container.setItem(slot, copy.get(slot).copy());
        container.setChanged();
    }

    private static int count(Container container, Item item) {
        int total = 0;
        for (int slot = 0; slot < container.getContainerSize(); slot++) {
            ItemStack stack = container.getItem(slot);
            if (!stack.isEmpty() && stack.getItem() == item && !isIcon(stack)) total += stack.getCount();
        }
        return total;
    }

    /** A picture of the market is never a real good. */
    public static boolean isIcon(ItemStack stack) {
        return stack != null && !stack.isEmpty() && stack.getTag() != null
                && stack.getTag().getBoolean(ICON_TAG);
    }

    /** The slots that may hold market goods; armor and offhand never do. */
    private static int usableSlots(Container container) {
        if (container instanceof net.minecraft.world.entity.player.Inventory) return 36;
        return container.getContainerSize();
    }

    private static int room(Container container, ItemStack sample, int amount) {
        int free = 0;
        int slots = usableSlots(container);
        for (int slot = 0; slot < slots && free < amount; slot++) {
            if (!container.canPlaceItem(slot, sample)) continue;
            ItemStack existing = container.getItem(slot);
            int limit = Math.min(sample.getMaxStackSize(), container.getMaxStackSize());
            if (existing.isEmpty()) free += limit;
            else if (ItemStack.isSameItemSameTags(existing, sample)) free += Math.max(0, limit - existing.getCount());
        }
        return free;
    }

    private static int take(Container source, Item item, int amount) {
        int left = amount, taken = 0;
        int slots = usableSlots(source);
        for (int slot = 0; slot < slots && left > 0; slot++) {
            ItemStack stack = source.getItem(slot);
            if (stack.isEmpty() || stack.getItem() != item || isIcon(stack)) continue;
            if (!source.canTakeItem(source, slot, stack)) continue;
            int want = Math.min(left, stack.getCount());
            ItemStack next = stack.copy();
            next.shrink(want);
            source.setItem(slot, next);
            taken += want;
            left -= want;
        }
        if (taken > 0) source.setChanged();
        return taken;
    }

    private static int put(Container target, ItemStack payload) {
        int original = payload.getCount();
        int slots = usableSlots(target);
        for (int slot = 0; slot < slots && !payload.isEmpty(); slot++) {
            if (!target.canPlaceItem(slot, payload)) continue;
            ItemStack existing = target.getItem(slot);
            int limit = Math.min(payload.getMaxStackSize(), target.getMaxStackSize());
            if (existing.isEmpty()) {
                int amount = Math.min(payload.getCount(), limit);
                if (amount <= 0) continue;
                ItemStack part = payload.copy();
                part.setCount(amount);
                target.setItem(slot, part);
                payload.shrink(amount);
            } else if (ItemStack.isSameItemSameTags(existing, payload)) {
                int amount = Math.min(payload.getCount(), limit - existing.getCount());
                if (amount <= 0) continue;
                ItemStack next = existing.copy();
                next.setCount(existing.getCount() + amount);
                target.setItem(slot, next);
                payload.shrink(amount);
            }
        }
        target.setChanged();
        return original - payload.getCount();
    }

    /** Inserts a whole stack of coins, returns the number of coins that entered. */
    private static int putAll(Container target, ItemStack payload) {
        int original = payload.getCount();
        put(target, payload);
        return original - payload.getCount();
    }
}
