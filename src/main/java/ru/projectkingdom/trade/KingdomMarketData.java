package ru.projectkingdom.trade;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

/**
 * The durable registry of the markets.
 *
 * <p>A market is a real place: it has an owner, a real goods warehouse, a real
 * cashbox, a price per unit, a listing of the goods and the history of its
 * operations. The registry survives a restart, so a market never loses its
 * owner, its price or its history.
 */
public final class KingdomMarketData extends SavedData {
    public static final String KEY = "kingdom_market_v1";
    public static final int MAX_MARKETS = 128;
    public static final int MAX_HISTORY = 64;

    /** One recorded operation of a market. */
    public record Operation(long day, UUID actor, String itemId, int amount,
                            long unitPrice, long totalCopper, boolean sale) {}

    /** A market with its owner, its real warehouse, its real cashbox and its listing. */
    public static final class Market {
        public final UUID id;
        public final String dimension;
        public final BlockPos pos;
        public UUID owner;
        public BlockPos warehouse;
        public BlockPos cashbox;
        public long priceCopper = 1L;
        public final Map<String, Integer> goods = new LinkedHashMap<>();
        public final List<Operation> history = new ArrayList<>();

        public Market(UUID id, String dimension, BlockPos pos, UUID owner) {
            this.id = id;
            this.dimension = dimension;
            this.pos = pos.immutable();
            this.owner = owner;
        }

        /** The declared amount of a good on the market. */
        public int listed(String itemId) {
            if (itemId == null) return 0;
            return goods.getOrDefault(itemId, 0);
        }

        public void list(String itemId, int amount) {
            if (itemId == null || amount <= 0) return;
            goods.merge(itemId, amount, Integer::sum);
        }

        public void unlist(String itemId, int amount) {
            if (itemId == null || amount <= 0) return;
            int left = goods.getOrDefault(itemId, 0) - amount;
            if (left > 0) goods.put(itemId, left); else goods.remove(itemId);
        }

        public void record(Operation operation) {
            if (operation == null) return;
            history.add(operation);
            while (history.size() > MAX_HISTORY) history.remove(0);
        }
    }

    private final Map<String, Market> markets = new LinkedHashMap<>();

    private static String key(String dimension, BlockPos pos) {
        return dimension + ":" + pos.asLong();
    }

    public static KingdomMarketData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(
                KingdomMarketData::load, KingdomMarketData::new, KEY);
    }

    /** Registers a market at a real place, or returns the market that is already there. */
    public Market create(String dimension, BlockPos pos, UUID owner) {
        if (dimension == null || dimension.isBlank() || pos == null || owner == null) return null;
        Market existing = markets.get(key(dimension, pos));
        if (existing != null) return existing;
        if (markets.size() >= MAX_MARKETS) return null;
        Market market = new Market(UUID.randomUUID(), dimension, pos.immutable(), owner);
        markets.put(key(dimension, pos), market);
        setDirty();
        return market;
    }

    public Market market(UUID id) {
        if (id == null) return null;
        for (Market market : markets.values()) if (market.id.equals(id)) return market;
        return null;
    }

    public Market marketAt(String dimension, BlockPos pos) {
        if (dimension == null || pos == null) return null;
        return markets.get(key(dimension, pos));
    }

    public List<Market> all() {
        return List.copyOf(markets.values());
    }

    public boolean remove(UUID id) {
        if (id == null) return false;
        for (var entry : markets.entrySet()) {
            if (!entry.getValue().id.equals(id)) continue;
            markets.remove(entry.getKey());
            setDirty();
            return true;
        }
        return false;
    }

    static KingdomMarketData load(CompoundTag root) {
        KingdomMarketData data = new KingdomMarketData();
        ListTag list = root.getList("Markets", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag tag = list.getCompound(i);
            if (!tag.hasUUID("Id") || !tag.hasUUID("Owner")) continue;
            String dimension = tag.getString("Dimension");
            if (dimension.isBlank()) continue;
            BlockPos pos = new BlockPos(tag.getInt("X"), tag.getInt("Y"), tag.getInt("Z"));
            Market market = data.restore(tag.getUUID("Id"), dimension, pos, tag.getUUID("Owner"));
            if (market == null) continue;
            market.priceCopper = Math.max(1L, tag.getLong("Price"));
            if (tag.contains("Warehouse")) market.warehouse = BlockPos.of(tag.getLong("Warehouse"));
            if (tag.contains("Cashbox")) market.cashbox = BlockPos.of(tag.getLong("Cashbox"));
            CompoundTag goods = tag.getCompound("Goods");
            for (String item : goods.getAllKeys()) {
                int amount = goods.getInt(item);
                if (amount > 0) market.goods.put(item, amount);
            }
            ListTag history = tag.getList("History", Tag.TAG_COMPOUND);
            for (int h = 0; h < history.size(); h++) {
                CompoundTag entry = history.getCompound(h);
                if (!entry.hasUUID("Actor")) continue;
                market.history.add(new Operation(entry.getLong("Day"), entry.getUUID("Actor"),
                        entry.getString("Item"), entry.getInt("Amount"), entry.getLong("UnitPrice"),
                        entry.getLong("Total"), entry.getBoolean("Sale")));
            }
            while (market.history.size() > MAX_HISTORY) market.history.remove(0);
        }
        return data;
    }

    private Market restore(UUID id, String dimension, BlockPos pos, UUID owner) {
        if (id == null || dimension == null || dimension.isBlank() || pos == null || owner == null) return null;
        if (markets.size() >= MAX_MARKETS) return null;
        Market market = new Market(id, dimension, pos.immutable(), owner);
        markets.put(key(dimension, pos), market);
        return market;
    }

    @Override public CompoundTag save(CompoundTag root) {
        ListTag list = new ListTag();
        for (Market market : markets.values()) {
            CompoundTag tag = new CompoundTag();
            tag.putUUID("Id", market.id);
            tag.putUUID("Owner", market.owner);
            tag.putString("Dimension", market.dimension);
            tag.putInt("X", market.pos.getX());
            tag.putInt("Y", market.pos.getY());
            tag.putInt("Z", market.pos.getZ());
            tag.putLong("Price", market.priceCopper);
            if (market.warehouse != null) tag.putLong("Warehouse", market.warehouse.asLong());
            if (market.cashbox != null) tag.putLong("Cashbox", market.cashbox.asLong());
            CompoundTag goods = new CompoundTag();
            market.goods.forEach(goods::putInt);
            tag.put("Goods", goods);
            ListTag history = new ListTag();
            for (Operation operation : market.history) {
                CompoundTag entry = new CompoundTag();
                entry.putLong("Day", operation.day());
                entry.putUUID("Actor", operation.actor());
                entry.putString("Item", operation.itemId());
                entry.putInt("Amount", operation.amount());
                entry.putLong("UnitPrice", operation.unitPrice());
                entry.putLong("Total", operation.totalCopper());
                entry.putBoolean("Sale", operation.sale());
                history.add(entry);
            }
            tag.put("History", history);
            list.add(tag);
        }
        root.put("Markets", list);
        return root;
    }
}
