package ru.projectkingdom.trade;

import static org.junit.jupiter.api.Assertions.*;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class KingdomMarketTest {
    @BeforeAll static void bootstrap() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }

    private static final long[] VALUES = {10_000L, 100L, 1L};

    /** The coins of the test; they are read after the bootstrap of Minecraft. */
    private static Item[] coins() {
        return new Item[]{Items.GOLD_NUGGET, Items.IRON_NUGGET, Items.COPPER_INGOT};
    }

    private static long value(ItemStack stack) {
        if (stack.is(Items.GOLD_NUGGET)) return 10_000L;
        if (stack.is(Items.IRON_NUGGET)) return 100L;
        if (stack.is(Items.COPPER_INGOT)) return 1L;
        return 0L;
    }

    private static long value(Container container) {
        long sum = 0;
        for (int slot = 0; slot < container.getContainerSize(); slot++) {
            ItemStack stack = container.getItem(slot);
            if (stack.isEmpty()) continue;
            long coin = value(stack);
            if (coin == 0) continue;
            sum += coin * stack.getCount();
        }
        return sum;
    }

    private static int count(Container container, Item item) {
        int total = 0;
        for (int slot = 0; slot < container.getContainerSize(); slot++) {
            ItemStack stack = container.getItem(slot);
            if (!stack.isEmpty() && stack.getItem() == item) total += stack.getCount();
        }
        return total;
    }

    /** Puts a stack of coins into a real container. */
    private static void insert(Container container, ItemStack stack) {
        for (int slot = 0; slot < container.getContainerSize() && !stack.isEmpty(); slot++) {
            ItemStack existing = container.getItem(slot);
            if (existing.isEmpty()) {
                ItemStack part = stack.copy();
                part.setCount(stack.getCount());
                container.setItem(slot, part);
                stack.shrink(stack.getCount());
                container.setChanged();
                return;
            }
            if (!ItemStack.isSameItemSameTags(existing, stack)) continue;
            int put = Math.min(stack.getCount(), 64 - existing.getCount());
            if (put <= 0) continue;
            ItemStack next = existing.copy();
            next.setCount(existing.getCount() + put);
            container.setItem(slot, next);
            stack.shrink(put);
        }
        container.setChanged();
    }

    /** The real purse of a buyer: real coins leave it for the real cashbox. */
    private static final class Purse implements KingdomMarketService.Payment {
        private final SimpleContainer purse;
        Purse(SimpleContainer purse) { this.purse = purse; }
        @Override public long available() { return value(purse); }
        @Override public boolean pay(Container cashbox, long amount) {
            long[] available = new long[3];
            for (int slot = 0; slot < purse.getContainerSize(); slot++) {
                ItemStack stack = purse.getItem(slot);
                if (stack.isEmpty()) continue;
                for (int kind = 0; kind < coins().length; kind++)
                    if (stack.is(coins()[kind])) available[kind] += stack.getCount();
            }
            long maxGold = Math.min(available[0], amount / VALUES[0]);
            long[] selection = null;
            for (long gold = maxGold; gold >= 0 && selection == null; gold--) {
                long afterGold = amount - gold * VALUES[0];
                long maxSilver = Math.min(available[1], afterGold / VALUES[1]);
                long minSilver = afterGold <= available[2] ? 0 : (afterGold - available[2] + VALUES[1] - 1) / VALUES[1];
                if (minSilver > maxSilver) continue;
                long silver = maxSilver, copper = afterGold - silver * VALUES[1];
                if (copper <= available[2]) selection = new long[]{gold, silver, copper};
            }
            if (selection == null) return false;
            for (int kind = 0; kind < selection.length; kind++) {
                long need = selection[kind];
                if (need <= 0) continue;
                insert(cashbox, new ItemStack(coins()[kind], (int) need));
            }
            for (int kind = 0; kind < selection.length; kind++) {
                long left = selection[kind];
                for (int slot = 0; slot < purse.getContainerSize() && left > 0; slot++) {
                    ItemStack stack = purse.getItem(slot);
                    if (!stack.is(coins()[kind])) continue;
                    int take = (int) Math.min(left, stack.getCount());
                    stack.shrink(take);
                    left -= take;
                }
            }
            purse.setChanged();
            return true;
        }
    }

    /** The real till of a market: real coins leave it for the real seller. */
    private static final class Till implements KingdomMarketService.Payout {
        @Override public long available(Container cashbox) { return value(cashbox); }
        @Override public boolean pay(Container cashbox, long amount, Container recipient) {
            if (value(cashbox) < amount) return false;
            long[] available = new long[3];
            for (int slot = 0; slot < cashbox.getContainerSize(); slot++) {
                ItemStack stack = cashbox.getItem(slot);
                if (stack.isEmpty()) continue;
                for (int kind = 0; kind < coins().length; kind++)
                    if (stack.is(coins()[kind])) available[kind] += stack.getCount();
            }
            long maxGold = Math.min(available[0], amount / VALUES[0]);
            long[] selection = null;
            for (long gold = maxGold; gold >= 0 && selection == null; gold--) {
                long afterGold = amount - gold * VALUES[0];
                long maxSilver = Math.min(available[1], afterGold / VALUES[1]);
                long minSilver = afterGold <= available[2] ? 0 : (afterGold - available[2] + VALUES[1] - 1) / VALUES[1];
                if (minSilver > maxSilver) continue;
                long silver = maxSilver, copper = afterGold - silver * VALUES[1];
                if (copper <= available[2]) selection = new long[]{gold, silver, copper};
            }
            if (selection == null) return false;
            for (int kind = 0; kind < selection.length; kind++) {
                long need = selection[kind];
                if (need <= 0) continue;
                insert(recipient, new ItemStack(coins()[kind], (int) need));
                long left = need;
                for (int slot = 0; slot < cashbox.getContainerSize() && left > 0; slot++) {
                    ItemStack stack = cashbox.getItem(slot);
                    if (!stack.is(coins()[kind])) continue;
                    int take = (int) Math.min(left, stack.getCount());
                    stack.shrink(take);
                    left -= take;
                }
            }
            cashbox.setChanged();
            return true;
        }
    }

    private static KingdomMarketData.Market market(KingdomMarketData data, long price, String item, int amount) {
        var market = data.create("minecraft:overworld", new BlockPos(10, 64, 10), UUID.randomUUID());
        market.priceCopper = price;
        market.list(item, amount);
        return market;
    }

    @Test void purchaseMovesRealCoinsAndTakesRealGoods() {
        var data = new KingdomMarketData();
        var market = market(data, 5, "minecraft:wheat", 3);
        var warehouse = new SimpleContainer(4);
        warehouse.setItem(0, new ItemStack(Items.WHEAT, 3));
        var cashbox = new SimpleContainer(4);
        var buyer = new SimpleContainer(4);
        var purse = new SimpleContainer(2);
        purse.setItem(0, new ItemStack(Items.COPPER_INGOT, 10));
        boolean bought = KingdomMarketService.buyFromMarket(data, market, cashbox, warehouse, "minecraft:wheat",
                2, 5, new Purse(purse), buyer, UUID.randomUUID(), 3);
        assertTrue(bought);
        assertEquals(10, value(cashbox));
        assertEquals(0, value(purse));
        assertEquals(1, count(warehouse, Items.WHEAT));
        assertEquals(2, count(buyer, Items.WHEAT));
        assertEquals(1, market.listed("minecraft:wheat"));
        assertEquals(1, market.history.size());
        assertEquals(10, market.history.get(0).totalCopper());
        assertEquals(2, market.history.get(0).amount());
        assertFalse(market.history.get(0).sale());
    }

    @Test void purchaseWithoutMoneyChangesNothing() {
        var data = new KingdomMarketData();
        var market = market(data, 5, "minecraft:wheat", 3);
        var warehouse = new SimpleContainer(4);
        warehouse.setItem(0, new ItemStack(Items.WHEAT, 3));
        var cashbox = new SimpleContainer(4);
        var buyer = new SimpleContainer(4);
        var purse = new SimpleContainer(2);
        purse.setItem(0, new ItemStack(Items.COPPER_INGOT, 2));
        boolean bought = KingdomMarketService.buyFromMarket(data, market, cashbox, warehouse, "minecraft:wheat",
                2, 5, new Purse(purse), buyer, UUID.randomUUID(), 3);
        assertFalse(bought);
        assertEquals(2, value(purse));
        assertEquals(0, value(cashbox));
        assertEquals(3, count(warehouse, Items.WHEAT));
        assertEquals(0, count(buyer, Items.WHEAT));
        assertEquals(3, market.listed("minecraft:wheat"));
        assertTrue(market.history.isEmpty());
    }

    @Test void emptyWarehouseCancelsThePurchase() {
        var data = new KingdomMarketData();
        var market = market(data, 5, "minecraft:wheat", 3);
        var warehouse = new SimpleContainer(4);
        var cashbox = new SimpleContainer(4);
        var buyer = new SimpleContainer(4);
        var purse = new SimpleContainer(2);
        purse.setItem(0, new ItemStack(Items.COPPER_INGOT, 50));
        assertFalse(KingdomMarketService.buyFromMarket(data, market, cashbox, warehouse, "minecraft:wheat",
                1, 5, new Purse(purse), buyer, UUID.randomUUID(), 3));
        assertEquals(50, value(purse));
        assertEquals(0, value(cashbox));
        assertEquals(3, market.listed("minecraft:wheat"));
        assertTrue(market.history.isEmpty());
    }

    @Test void saleMovesRealGoodsIntoTheWarehouseAndPaysFromTheRealTill() {
        var data = new KingdomMarketData();
        var market = market(data, 4, "minecraft:bread", 0);
        var warehouse = new SimpleContainer(4);
        var cashbox = new SimpleContainer(4);
        cashbox.setItem(0, new ItemStack(Items.COPPER_INGOT, 20));
        var seller = new SimpleContainer(4);
        seller.setItem(0, new ItemStack(Items.BREAD, 3));
        boolean sold = KingdomMarketService.sellToMarket(data, market, cashbox, warehouse, "minecraft:bread",
                2, 4, seller, new Till(), UUID.randomUUID(), 7);
        assertTrue(sold);
        assertEquals(2, count(warehouse, Items.BREAD));
        assertEquals(1, count(seller, Items.BREAD));
        assertEquals(12, value(cashbox));
        assertEquals(8, value(seller));
        assertEquals(2, market.listed("minecraft:bread"));
        assertEquals(1, market.history.size());
        assertTrue(market.history.get(0).sale());
        assertEquals(8, market.history.get(0).totalCopper());
    }

    @Test void saleWithoutMoneyInTheTillChangesNothing() {
        var data = new KingdomMarketData();
        var market = market(data, 4, "minecraft:bread", 0);
        var warehouse = new SimpleContainer(4);
        var cashbox = new SimpleContainer(4);
        var seller = new SimpleContainer(4);
        seller.setItem(0, new ItemStack(Items.BREAD, 3));
        assertFalse(KingdomMarketService.sellToMarket(data, market, cashbox, warehouse, "minecraft:bread",
                2, 4, seller, new Till(), UUID.randomUUID(), 7));
        assertEquals(0, count(warehouse, Items.BREAD));
        assertEquals(3, count(seller, Items.BREAD));
        assertEquals(0, market.listed("minecraft:bread"));
        assertTrue(market.history.isEmpty());
    }

    @Test void residentComparesPricesAndNeverBuysWithoutMoney() {
        var data = new KingdomMarketData();
        var cheap = data.create("minecraft:overworld", new BlockPos(1, 64, 1), UUID.randomUUID());
        cheap.priceCopper = 7;
        cheap.list("minecraft:iron_pickaxe", 2);
        var dear = data.create("minecraft:overworld", new BlockPos(60, 64, 60), UUID.randomUUID());
        dear.priceCopper = 20;
        dear.list("minecraft:iron_pickaxe", 5);
        var offers = KingdomMarketService.offers(data, "minecraft:iron_pickaxe", market -> true);
        assertEquals(2, offers.size());
        assertEquals(7, offers.get(0).unitPrice());
        var chosen = KingdomMarketService.chooseOffer(offers, 10);
        assertNotNull(chosen);
        assertEquals(cheap.id, chosen.marketId());
        assertNull(KingdomMarketService.chooseOffer(offers, 5));
        assertNull(KingdomMarketService.chooseOffer(offers, 0));
        var elsewhere = KingdomMarketService.offers(data, "minecraft:iron_pickaxe",
                market -> market.dimension.equals("minecraft:the_nether"));
        assertTrue(elsewhere.isEmpty());
    }

    @Test void marketKeepsItsOwnerPriceGoodsAndHistoryAfterARestart() {
        var data = new KingdomMarketData();
        var market = market(data, 12, "minecraft:bread", 4);
        market.warehouse = new BlockPos(11, 64, 10);
        market.cashbox = new BlockPos(12, 64, 10);
        market.record(new KingdomMarketData.Operation(2, UUID.randomUUID(), "minecraft:bread", 1, 12, 12, false));
        var loaded = KingdomMarketData.load(data.save(new CompoundTag()));
        var restored = loaded.market(market.id);
        assertNotNull(restored);
        assertEquals(market.owner, restored.owner);
        assertEquals(12, restored.priceCopper);
        assertEquals(4, restored.listed("minecraft:bread"));
        assertEquals(market.warehouse, restored.warehouse);
        assertEquals(market.cashbox, restored.cashbox);
        assertEquals(1, restored.history.size());
        assertEquals(12, restored.history.get(0).totalCopper());
    }

    @Test void purchaseTravelsHomeIntoThePersonalChest() {
        var bag = new SimpleContainer(4);
        bag.setItem(0, new ItemStack(Items.IRON_PICKAXE, 1));
        var chest = new SimpleContainer(4);
        int moved = KingdomMarketService.deliver(chest, bag, "minecraft:iron_pickaxe", 1);
        assertEquals(1, moved);
        assertEquals(1, count(chest, Items.IRON_PICKAXE));
        assertEquals(0, count(bag, Items.IRON_PICKAXE));
        assertEquals(0, KingdomMarketService.deliver(chest, bag, "minecraft:iron_pickaxe", 1));
    }
}
