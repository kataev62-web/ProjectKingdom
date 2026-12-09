package ru.projectkingdom.npc;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import ru.projectkingdom.economy.MintPlan;
import ru.projectkingdom.economy.MoneyDenomination;

/**
 * Server mint state: recipes, the administration emission volume and the emission journal.
 *
 * <p>The mint is the only source of new money in Project Kingdom. It burns real metal and
 * produces real coin items; every other subsystem only moves existing value. Nothing here is
 * derived from a world scan - the journal and the aggregate counters are the administrative
 * statistics of money circulation, so no chunk or container is ever walked per tick.
 */
public final class KingdomMintData extends SavedData {
    private static final String KEY = "kingdom_mint_v1";
    /** Bounded journal: an administrator needs history, not an unbounded log. */
    private static final int JOURNAL_LIMIT = 512;
    /** One ingot of a metal mints this many coins of the same metal's own denomination. */
    public static final long DEFAULT_COINS_PER_INGOT = 100L;
    public static final long DEFAULT_DAILY_CAP = 100_000L;

    public enum Metal { COPPER, SILVER, GOLD;
        public String id() { return name().toLowerCase(java.util.Locale.ROOT); }
        public static Metal byId(String id) {
            if (id == null) return null;
            for (Metal metal : values()) if (metal.id().equals(id)) return metal;
            return null;
        }
    }

    /** One recorded emission: real metal burnt and real coins produced. */
    public record JournalEntry(long day, UUID operator, Map<Metal, Long> consumedIngots,
                                Map<MoneyDenomination, Long> mintedCoins, long mintedValueCopper) {
        public JournalEntry {
            EnumMap<MoneyDenomination, Long> coins = new EnumMap<>(MoneyDenomination.class);
            coins.putAll(mintedCoins);
            mintedCoins = java.util.Collections.unmodifiableMap(coins);
            consumedIngots = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(consumedIngots));
        }
    }

    /** One recorded purchase of real metal from a player or an enterprise (§4). */
    public record PurchaseEntry(long day, UUID operator, Metal metal, long ingots,
                                 long paidCopper, String seller) {
        public PurchaseEntry {
            metal = metal == null ? Metal.COPPER : metal;
            seller = seller == null ? "" : seller;
        }
    }

    private final Map<Metal, Long> coinsPerIngot = new LinkedHashMap<>();
    private final Map<Metal, Long> dailyCap = new LinkedHashMap<>();
    /** Copper the mint pays for one ingot of a metal. Zero disables the purchase. */
    private final Map<Metal, Long> purchasePrice = new LinkedHashMap<>();
    private long cap = DEFAULT_DAILY_CAP;
    private long day = -1;
    private long mintedToday;
    private final List<JournalEntry> journal = new ArrayList<>();
    private final List<PurchaseEntry> purchases = new ArrayList<>();
    private long totalMintedValue;
    private long totalConsumedIngots;
    private long totalPurchasedIngots;
    private long totalPurchasedCopper;
    /** The bound Avalon treasury: "dimension|x|y|z" or empty. */
    private String treasuryLocation = "";
    /** The last used source container, so the administration can repeat a mint. */
    private String sourceLocation = "";

    public KingdomMintData() {
        for (Metal metal : Metal.values()) {
            coinsPerIngot.put(metal, DEFAULT_COINS_PER_INGOT);
            dailyCap.put(metal, DEFAULT_DAILY_CAP);
            purchasePrice.put(metal, 0L);
        }
    }

    public static KingdomMintData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(KingdomMintData::load, KingdomMintData::new, KEY);
    }

    /** Coins one ingot of the given metal produces for its own denomination. */
    public long coinsPerIngot(Metal metal) {
        return coinsPerIngot.getOrDefault(metal, DEFAULT_COINS_PER_INGOT);
    }

    /** The administration sets the metal consumption coefficient. Zero disables that metal. */
    public boolean setCoinsPerIngot(Metal metal, long coins) {
        if (metal == null || coins < 0 || coins > 1_000_000) return false;
        coinsPerIngot.put(metal, coins);
        setDirty();
        return true;
    }

    /** The administration sets how much copper value may be minted per day. */
    public boolean setDailyCap(long copper) {
        if (copper < 0 || copper > 1_000_000_000L) return false;
        cap = copper;
        setDirty();
        return true;
    }

    /** The administration sets how much copper the mint pays for one ingot of a metal. */
    public boolean setPurchasePrice(Metal metal, long copper) {
        if (metal == null || copper < 0 || copper > 1_000_000L) return false;
        purchasePrice.put(metal, copper);
        setDirty();
        return true;
    }

    /** The copper the mint pays for one ingot of the given metal. Zero means not enabled. */
    public long purchasePrice(Metal metal) {
        return purchasePrice.getOrDefault(metal, 0L);
    }

    public long dailyCap() { return cap; }

    public long mintedToday() { return mintedToday; }

    public long totalMintedValue() { return totalMintedValue; }

    public long totalConsumedIngots() { return totalConsumedIngots; }

    public List<JournalEntry> journal() {
        return java.util.Collections.unmodifiableList(journal);
    }

    /** The bounded journal of metal purchases. */
    public List<PurchaseEntry> purchases() {
        return java.util.Collections.unmodifiableList(purchases);
    }

    public long totalPurchasedIngots() { return totalPurchasedIngots; }

    public long totalPurchasedCopper() { return totalPurchasedCopper; }

    /** Books one completed purchase of real metal. */
    public void recordPurchase(long gameDay, UUID operator, Metal metal, long ingots,
                                long paidCopper, String seller) {
        beginDay(gameDay);
        totalPurchasedIngots = Math.addExact(totalPurchasedIngots, ingots);
        totalPurchasedCopper = Math.addExact(totalPurchasedCopper, paidCopper);
        purchases.add(new PurchaseEntry(gameDay, operator, metal, ingots, paidCopper, seller));
        while (purchases.size() > JOURNAL_LIMIT) purchases.remove(0);
        setDirty();
    }

    /** Rolls the daily counter over. Past days keep their journal entry forever. */
    public void beginDay(long gameDay) {
        if (gameDay < 0) return;
        if (day == gameDay) return;
        day = gameDay;
        mintedToday = 0;
        setDirty();
    }

    /** Remaining emission volume for the current day. */
    public long remainingToday() {
        return cap <= mintedToday ? 0 : cap - mintedToday;
    }

    /** The administration binds the container that receives the minted coins. */
    public boolean bindTreasury(net.minecraft.server.level.ServerLevel level, net.minecraft.core.BlockPos pos) {
        if (level == null || pos == null) return false;
        treasuryLocation = location(level, pos);
        setDirty();
        return true;
    }

    /** The administration binds the container the metal is taken from. */
    public boolean bindSource(net.minecraft.server.level.ServerLevel level, net.minecraft.core.BlockPos pos) {
        if (level == null || pos == null) return false;
        sourceLocation = location(level, pos);
        setDirty();
        return true;
    }

    public String treasuryLocation() {
        return treasuryLocation;
    }

    public String sourceLocation() {
        return sourceLocation;
    }

    /** Parses a stored container location back into its parts. */
    public static net.minecraft.core.BlockPos parsePos(String location) {
        if (location == null || location.isEmpty()) return null;
        String[] parts = location.split("\\|");
        if (parts.length != 4) return null;
        try {
            return new net.minecraft.core.BlockPos(
                    Integer.parseInt(parts[1]), Integer.parseInt(parts[2]), Integer.parseInt(parts[3]));
        } catch (NumberFormatException malformed) {
            return null;
        }
    }

    /** The dimension of a stored container location, or null. */
    public static String parseDimension(String location) {
        if (location == null || location.isEmpty()) return null;
        String[] parts = location.split("\\|");
        return parts.length == 4 ? parts[0] : null;
    }

    private static String location(net.minecraft.server.level.ServerLevel level, net.minecraft.core.BlockPos pos) {
        return level.dimension().location() + "|" + pos.getX() + "|" + pos.getY() + "|" + pos.getZ();
    }

    /**
     * Books one completed mint. The caller has already moved real metal and real coins;
     * this only records the emission so the administration can audit money circulation.
     */
    public void record(long gameDay, UUID operator, Map<Metal, Long> consumedIngots,
                       Map<MoneyDenomination, Long> mintedCoins, long mintedValue) {
        beginDay(gameDay);
        mintedToday = Math.addExact(mintedToday, mintedValue);
        totalMintedValue = Math.addExact(totalMintedValue, mintedValue);
        for (Long ingots : consumedIngots.values()) {
            totalConsumedIngots = Math.addExact(totalConsumedIngots, ingots);
        }
        journal.add(new JournalEntry(gameDay, operator, consumedIngots, mintedCoins, mintedValue));
        while (journal.size() > JOURNAL_LIMIT) journal.remove(0);
        setDirty();
    }

    /** Administrative statistics without any world scan. */
    public Map<MoneyDenomination, Long> mintedTodayByDenomination() {        EnumMap<MoneyDenomination, Long> result = new EnumMap<>(MoneyDenomination.class);
        for (JournalEntry entry : journal) {
            if (entry.day() != day) continue;
            for (Map.Entry<MoneyDenomination, Long> coin : entry.mintedCoins().entrySet()) {
                result.merge(coin.getKey(), coin.getValue(), (a, b) -> Math.addExact(a, b));
            }
        }
        return result;
    }

    /** Builds the planner input for the configured recipes. */
    public Map<String, MintPlan.MetalRecipe> recipes() {
        LinkedHashMap<String, MintPlan.MetalRecipe> result = new LinkedHashMap<>();
        for (Metal metal : Metal.values()) {
            long batch = coinsPerIngot.getOrDefault(metal, DEFAULT_COINS_PER_INGOT);
            EnumMap<MoneyDenomination, Long> single = new EnumMap<>(MoneyDenomination.class);
            if (batch > 0) single.put(denominationOf(metal), batch);
            result.put(metal.id(), new MintPlan.MetalRecipe(single));
        }
        return result;
    }

    public static MoneyDenomination denominationOf(Metal metal) {
        return switch (metal) {
            case COPPER -> MoneyDenomination.COPPER;
            case SILVER -> MoneyDenomination.SILVER;
            case GOLD -> MoneyDenomination.GOLD;
        };
    }

    static KingdomMintData load(CompoundTag root) {
        KingdomMintData data = new KingdomMintData();
        CompoundTag recipes = root.getCompound("Recipes");
        for (Metal metal : Metal.values()) {
            if (recipes.contains(metal.id())) {
                data.coinsPerIngot.put(metal, Math.max(0, recipes.getLong(metal.id())));
            }
        }
        if (root.contains("Cap")) data.cap = Math.max(0, root.getLong("Cap"));
        CompoundTag prices = root.getCompound("PurchasePrices");
        for (Metal metal : Metal.values()) {
            if (prices.contains(metal.id())) {
                data.purchasePrice.put(metal, Math.max(0, prices.getLong(metal.id())));
            }
        }
        data.day = root.getLong("Day");
        data.mintedToday = Math.max(0, root.getLong("MintedToday"));
        data.totalMintedValue = Math.max(0, root.getLong("TotalMintedValue"));
        data.totalConsumedIngots = Math.max(0, root.getLong("TotalConsumedIngots"));
        data.totalPurchasedIngots = Math.max(0, root.getLong("TotalPurchasedIngots"));
        data.totalPurchasedCopper = Math.max(0, root.getLong("TotalPurchasedCopper"));
        data.treasuryLocation = root.getString("Treasury");
        data.sourceLocation = root.getString("Source");
        for (Tag tag : root.getList("Journal", Tag.TAG_COMPOUND)) {
            CompoundTag entry = (CompoundTag) tag;
            EnumMap<MoneyDenomination, Long> coins = new EnumMap<>(MoneyDenomination.class);
            CompoundTag coinTag = entry.getCompound("Coins");
            for (MoneyDenomination denomination : MoneyDenomination.values()) {
                if (coinTag.contains(denomination.name())) {
                    coins.put(denomination, Math.max(0, coinTag.getLong(denomination.name())));
                }
            }
            LinkedHashMap<Metal, Long> ingots = new LinkedHashMap<>();
            CompoundTag ingotTag = entry.getCompound("Ingots");
            for (Metal metal : Metal.values()) {
                if (ingotTag.contains(metal.name())) {
                    ingots.put(metal, Math.max(0, ingotTag.getLong(metal.name())));
                }
            }
            UUID operator = entry.hasUUID("Operator") ? entry.getUUID("Operator") : null;
            data.journal.add(new JournalEntry(Math.max(0, entry.getLong("Day")), operator, ingots, coins,
                    Math.max(0, entry.getLong("Value"))));
        }
        for (Tag tag : root.getList("Purchases", Tag.TAG_COMPOUND)) {
            CompoundTag entry = (CompoundTag) tag;
            UUID operator = entry.hasUUID("Operator") ? entry.getUUID("Operator") : null;
            data.purchases.add(new PurchaseEntry(Math.max(0, entry.getLong("Day")), operator,
                    Metal.byId(entry.getString("Metal")), Math.max(0, entry.getLong("Ingots")),
                    Math.max(0, entry.getLong("Paid")), entry.getString("Seller")));
        }
        return data;
    }

    @Override public CompoundTag save(CompoundTag root) {
        CompoundTag recipes = new CompoundTag();
        for (Map.Entry<Metal, Long> entry : coinsPerIngot.entrySet()) {
            recipes.putLong(entry.getKey().id(), entry.getValue());
        }
        root.put("Recipes", recipes);
        CompoundTag prices = new CompoundTag();
        for (Map.Entry<Metal, Long> entry : purchasePrice.entrySet()) {
            prices.putLong(entry.getKey().id(), entry.getValue());
        }
        root.put("PurchasePrices", prices);
        root.putLong("Cap", cap);
        root.putLong("Day", day);
        root.putLong("MintedToday", mintedToday);
        root.putLong("TotalMintedValue", totalMintedValue);
        root.putLong("TotalConsumedIngots", totalConsumedIngots);
        root.putLong("TotalPurchasedIngots", totalPurchasedIngots);
        root.putLong("TotalPurchasedCopper", totalPurchasedCopper);
        root.putString("Treasury", treasuryLocation);
        root.putString("Source", sourceLocation);
        ListTag list = new ListTag();
        for (JournalEntry entry : journal) {
            CompoundTag tag = new CompoundTag();
            tag.putLong("Day", entry.day());
            if (entry.operator() != null) tag.putUUID("Operator", entry.operator());
            CompoundTag coins = new CompoundTag();
            for (Map.Entry<MoneyDenomination, Long> coin : entry.mintedCoins().entrySet()) {
                coins.putLong(coin.getKey().name(), coin.getValue());
            }
            tag.put("Coins", coins);
            CompoundTag ingots = new CompoundTag();
            for (Map.Entry<Metal, Long> ingot : entry.consumedIngots().entrySet()) {
                ingots.putLong(ingot.getKey().name(), ingot.getValue());
            }
            tag.put("Ingots", ingots);
            tag.putLong("Value", entry.mintedValueCopper());
            list.add(tag);
        }
        root.put("Journal", list);
        ListTag bought = new ListTag();
        for (PurchaseEntry entry : purchases) {
            CompoundTag tag = new CompoundTag();
            tag.putLong("Day", entry.day());
            if (entry.operator() != null) tag.putUUID("Operator", entry.operator());
            tag.putString("Metal", entry.metal().id());
            tag.putLong("Ingots", entry.ingots());
            tag.putLong("Paid", entry.paidCopper());
            tag.putString("Seller", entry.seller());
            bought.add(tag);
        }
        root.put("Purchases", bought);
        return root;
    }
}
