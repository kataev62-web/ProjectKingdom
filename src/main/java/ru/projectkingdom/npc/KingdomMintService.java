package ru.projectkingdom.npc;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import ru.projectkingdom.economy.MetalPurchase;
import ru.projectkingdom.economy.MintPlan;
import ru.projectkingdom.economy.MoneyDenomination;

/**
 * Server-thread execution of one mint run.
 *
 * <p>Real metal leaves the source container before real coins appear in the treasury. The
 * emission is planned as a whole before a single item moves, so a failed insertion can never
 * leave burnt metal without coins.
 *
 * <p>TerraFirmaCraft is integrated by registry id only ({@code tfc:ingot/<metal>}). The mod is
 * never referenced at compile time and the mint simply finds no metal when TFC is absent.
 */
public final class KingdomMintService {
    private KingdomMintService() {}
    private static final long MAX_VALUE = 1_000_000L;
    private static final String TFC_NAMESPACE = "tfc";
    private static final String INGOT_PATH = "ingot/";

    public enum Status {
        MINTED, NO_METAL, CAP_EXCEEDED, NO_TREASURY, TREASURY_FULL, NO_ROOM,
        NOT_ADMIN, INVALID_INPUT, OVERFLOW
    }

    /** The result of one metal purchase from a player or an enterprise (§4). */
    public enum PurchaseStatus {
        BOUGHT, NOT_ADMIN, NO_PRICE, NO_METAL, NO_FUNDS, NO_ROOM, INVALID_INPUT
    }

    /** The administration runs the mint. Operators alone are not enough. */
    public static boolean isServerAdmin(ServerPlayer player) {
        return player != null && player.hasPermissions(4)
                && KingdomServerAdminData.get(player.getServer()).enabled(player.getUUID());
    }

    /**
     * The metal id of a TerraFirmaCraft ingot, or {@code null} for anything else.
     * Only registry ids are read, so no third-party class is loaded or linked.
     */
    public static String metalId(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return null;
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        if (id == null || !TFC_NAMESPACE.equals(id.getNamespace())) return null;
        String path = id.getPath();
        if (!path.startsWith(INGOT_PATH)) return null;
        String metal = path.substring(INGOT_PATH.length());
        return metal.isEmpty() ? null : metal;
    }

    /** Counts real ingots of every mintable metal in one container. */
    public static Map<String, Long> countIngots(Container source) {
        LinkedHashMap<String, Long> result = new LinkedHashMap<>();
        if (source == null) return result;
        for (int slot = 0; slot < source.getContainerSize(); slot++) {
            ItemStack stack = source.getItem(slot);
            String metal = metalId(stack);
            if (metal == null) continue;
            result.merge(metal, (long) stack.getCount(), (a, b) -> a + b);
        }
        return result;
    }

    /**
     * The container the player is looking at, or null when there is none.
     * Only an already loaded block is resolved, so the mint never loads a chunk on its own.
     */
    public static Container targeted(ServerPlayer player) {
        if (player == null) return null;
        var hit = player.pick(5.0, 0.0F, false);
        if (!(hit instanceof net.minecraft.world.phys.BlockHitResult block)) return null;
        return KingdomContainerAccess.resolve(player.serverLevel(), block.getBlockPos());
    }

    /**
     * The bound Avalon treasury that receives the minted coins. A container is only used when
     * its chunk is already loaded, so the mint never loads chunks behind the player's back.
     */
    public static Container treasury(ServerPlayer player) {
        if (player == null) return null;
        KingdomMintData data = KingdomMintData.get(player.getServer());
        String location = data.treasuryLocation();
        if (location == null || location.isEmpty()) return null;
        String dimension = KingdomMintData.parseDimension(location);
        var pos = KingdomMintData.parsePos(location);
        if (dimension == null || pos == null) return null;
        for (var level : player.getServer().getAllLevels()) {
            if (!level.dimension().location().toString().equals(dimension)) continue;
            if (!level.hasChunkAt(pos)) return null;
            return KingdomContainerAccess.resolve(level, pos);
        }
        return null;
    }

    /**
     * The bound container with the real metal that the mint burns.
     *
     * <p>The source and the treasury are two different containers: the coins of the
     * treasury must never fall back into the chest of the raw metal.
     */
    public static Container source(ServerPlayer player) {
        if (player == null) return null;
        KingdomMintData data = KingdomMintData.get(player.getServer());
        String location = data.sourceLocation();
        if (location == null || location.isEmpty()) return null;
        String dimension = KingdomMintData.parseDimension(location);
        var pos = KingdomMintData.parsePos(location);
        if (dimension == null || pos == null) return null;
        for (var level : player.getServer().getAllLevels()) {
            if (!level.dimension().location().toString().equals(dimension)) continue;
            if (!level.hasChunkAt(pos)) return null;
            return KingdomContainerAccess.resolve(level, pos);
        }
        return null;
    }

    /**
     * Burns real metal and mints real coins into the treasury.
     *
     * @param metalSource container holding the real ingots to burn
     * @param treasury    container that receives the minted coins
     */
    public static Status mint(ServerPlayer operator, Container metalSource, Container treasury) {
        if (operator == null || metalSource == null || treasury == null) return Status.INVALID_INPUT;
        if (!isServerAdmin(operator)) return Status.NOT_ADMIN;

        KingdomMintData data = KingdomMintData.get(operator.getServer());
        long day = operator.serverLevel().getDayTime() / 24000L;
        data.beginDay(day);

        Map<String, Long> available = countIngots(metalSource);
        boolean anyMetal = false;
        for (Long count : available.values()) if (count > 0) { anyMetal = true; break; }
        if (!anyMetal) return Status.NO_METAL;

        MintPlan.Result plan = MintPlan.plan(available, data.recipes(), data.dailyCap(), data.mintedToday());
        if (!plan.committed()) {
            return switch (plan.reason()) {
                case CAP_EXCEEDED -> Status.CAP_EXCEEDED;
                case OVERFLOW -> Status.OVERFLOW;
                case NO_METAL -> Status.NO_METAL;
                default -> Status.INVALID_INPUT;
            };
        }
        if (plan.mintedValueCopper() > MAX_VALUE) return Status.OVERFLOW;

        // Plan the coin insertion BEFORE any metal moves.
        List<ItemStack> coins = planCoinInsert(treasury, plan.mintedCoins());
        if (coins == null) return Status.TREASURY_FULL;

        // Burn whole ingots.
        Map<String, Long> burnt = new LinkedHashMap<>();
        for (Map.Entry<String, Long> entry : plan.consumedIngots().entrySet()) {
            long remaining = entry.getValue();
            for (int slot = 0; slot < metalSource.getContainerSize() && remaining > 0; slot++) {
                ItemStack stack = metalSource.getItem(slot);
                if (!entry.getKey().equals(metalId(stack))) continue;
                int take = (int) Math.min(remaining, stack.getCount());
                stack.shrink(take);
                remaining -= take;
                if (stack.isEmpty()) metalSource.setItem(slot, ItemStack.EMPTY);
            }
            if (remaining > 0) return Status.NO_ROOM;
            burnt.put(entry.getKey(), entry.getValue());
        }
        metalSource.setChanged();

        // Mint the coins into the treasury.
        applyCoins(treasury, coins);

        EnumMap<MoneyDenomination, Long> minted = new EnumMap<>(MoneyDenomination.class);
        minted.putAll(plan.mintedCoins());
        LinkedHashMap<KingdomMintData.Metal, Long> consumed = new LinkedHashMap<>();
        for (Map.Entry<String, Long> entry : burnt.entrySet()) {
            KingdomMintData.Metal metal = KingdomMintData.Metal.byId(entry.getKey());
            if (metal != null) consumed.put(metal, entry.getValue());
        }
        data.record(day, operator.getUUID(), consumed, minted, plan.mintedValueCopper());
        // The reserve of the sovereign in the bank network follows the real coins.
        KingdomBankBridge.syncSovereign(operator.getServer());
        KingdomServerAdminData.get(operator.getServer())
                .record(operator.getUUID(), "mint " + plan.mintedValueCopper() + " copper");
        return Status.MINTED;
    }

    /**
     * Buys real metal from a player or an enterprise (§4).
     *
     * <p>The mint pays out of its own real treasury and takes only the metal that is physically
     * present at the seller. No money is created: the payment moves existing coins out of the
     * treasury into the seller's container, and the metal moves the other way.
     *
     * <p>The whole purchase is decided before a single item moves, and a purchase is never
     * partial. If the payment cannot be executed, the metal is put back untouched.
     *
     * @param seller      container that holds the metal of the seller
     * @param treasury    container with the real coins of the mint
     * @param sellerLabel name of the seller for the journal
     */
    public static PurchaseStatus buy(ServerPlayer operator, Container seller, Container treasury,
                                     KingdomMintData.Metal metal, long wantedIngots, String sellerLabel) {
        if (operator == null || seller == null || treasury == null || metal == null) {
            return PurchaseStatus.INVALID_INPUT;
        }
        if (seller == treasury) return PurchaseStatus.INVALID_INPUT;
        if (!isServerAdmin(operator)) return PurchaseStatus.NOT_ADMIN;

        KingdomMintData data = KingdomMintData.get(operator.getServer());
        long price = data.purchasePrice(metal);
        long available = 0;
        for (int slot = 0; slot < seller.getContainerSize(); slot++) {
            ItemStack stack = seller.getItem(slot);
            if (!metal.id().equals(metalId(stack))) continue;
            available += stack.getCount();
        }
        long treasuryValue = KingdomPhysicalCash.value(treasury);
        if (treasuryValue < 0) return PurchaseStatus.NO_FUNDS;

        MetalPurchase.Plan plan = MetalPurchase.plan(available, wantedIngots, price, treasuryValue);
        if (!plan.committed()) {
            return switch (plan.reason()) {
                case NO_PRICE -> PurchaseStatus.NO_PRICE;
                case NO_METAL -> PurchaseStatus.NO_METAL;
                case NO_FUNDS -> PurchaseStatus.NO_FUNDS;
                default -> PurchaseStatus.INVALID_INPUT;
            };
        }
        // The payment must be executable before the metal leaves the seller.
        if (!KingdomPhysicalCash.canMove(treasury, seller, plan.paymentCopper())) {
            return PurchaseStatus.NO_ROOM;
        }

        List<ItemStack> taken = new ArrayList<>();
        long remaining = plan.ingots();
        for (int slot = 0; slot < seller.getContainerSize() && remaining > 0; slot++) {
            ItemStack stack = seller.getItem(slot);
            if (!metal.id().equals(metalId(stack))) continue;
            int take = (int) Math.min(remaining, stack.getCount());
            ItemStack piece = stack.copy();
            piece.setCount(take);
            stack.shrink(take);
            if (stack.isEmpty()) seller.setItem(slot, ItemStack.EMPTY);
            taken.add(piece);
            remaining -= take;
        }
        if (remaining > 0) {
            restore(seller, taken);
            return PurchaseStatus.NO_METAL;
        }
        seller.setChanged();

        if (!KingdomPhysicalCash.move(treasury, seller, plan.paymentCopper())) {
            restore(seller, taken);
            return PurchaseStatus.NO_ROOM;
        }

        long day = operator.serverLevel().getDayTime() / 24000L;
        data.recordPurchase(day, operator.getUUID(), metal, plan.ingots(), plan.paymentCopper(), sellerLabel);
        // The reserve of the sovereign in the bank network follows the real coins.
        KingdomBankBridge.syncSovereign(operator.getServer());
        KingdomServerAdminData.get(operator.getServer()).record(operator.getUUID(),
                "mint purchase " + plan.ingots() + " " + metal.id() + " for " + plan.paymentCopper() + " copper");
        return PurchaseStatus.BOUGHT;
    }

    /** Puts removed metal back into the seller's container when the payment did not happen. */
    private static void restore(Container seller, List<ItemStack> taken) {
        for (ItemStack piece : taken) {
            int left = piece.getCount();
            for (int slot = 0; slot < seller.getContainerSize() && left > 0; slot++) {
                ItemStack present = seller.getItem(slot);
                if (!present.is(piece.getItem())) continue;
                int room = Math.min(present.getMaxStackSize(), seller.getMaxStackSize()) - present.getCount();
                if (room <= 0) continue;
                int move = Math.min(room, left);
                present.grow(move);
                left -= move;
            }
            for (int slot = 0; slot < seller.getContainerSize() && left > 0; slot++) {
                if (!seller.getItem(slot).isEmpty()) continue;
                ItemStack rest = piece.copy();
                rest.setCount(left);
                seller.setItem(slot, rest);
                left = 0;
            }
        }
        seller.setChanged();
    }

    /** Plans how the minted coins fit into the treasury. Returns null when there is no room. */
    private static List<ItemStack> planCoinInsert(Container treasury, Map<MoneyDenomination, Long> minted) {
        List<ItemStack> slots = new ArrayList<>(treasury.getContainerSize());
        for (int slot = 0; slot < treasury.getContainerSize(); slot++) slots.add(treasury.getItem(slot).copy());
        for (Map.Entry<MoneyDenomination, Long> entry : minted.entrySet()) {
            long remaining = entry.getValue();
            if (remaining <= 0) continue;
            Item coin = KingdomCurrency.coin(entry.getKey());
            for (int slot = 0; slot < slots.size() && remaining > 0; slot++) {
                ItemStack present = slots.get(slot);
                if (!present.is(coin)) continue;
                int available = Math.min(present.getMaxStackSize(), treasury.getMaxStackSize()) - present.getCount();
                if (available <= 0) continue;
                int move = (int) Math.min(remaining, available);
                ItemStack candidate = present.copy();
                candidate.grow(move);
                if (!treasury.canPlaceItem(slot, candidate)) continue;
                present.grow(move);
                remaining -= move;
            }
            for (int slot = 0; slot < slots.size() && remaining > 0; slot++) {
                if (!slots.get(slot).isEmpty()) continue;
                ItemStack single = new ItemStack(coin);
                int move = (int) Math.min(remaining, Math.min(single.getMaxStackSize(), treasury.getMaxStackSize()));
                if (move <= 0) return null;
                single.setCount(move);
                if (!treasury.canPlaceItem(slot, single)) continue;
                slots.set(slot, single);
                remaining -= move;
            }
            if (remaining > 0) return null;
        }
        return slots;
    }

    private static void applyCoins(Container treasury, List<ItemStack> slots) {
        boolean changed = false;
        for (int slot = 0; slot < slots.size(); slot++) {
            if (ItemStack.matches(treasury.getItem(slot), slots.get(slot))) continue;
            treasury.setItem(slot, slots.get(slot));
            changed = true;
        }
        if (changed) treasury.setChanged();
    }

    public static String message(Status status) {
        return switch (status) {
            case MINTED -> "Монетный двор Avalon отчеканил монеты из настоящего металла и передал их в казну.";
            case NO_METAL -> "В источнике нет настоящих слитков TFC. Монеты не создаются.";
            case CAP_EXCEEDED -> "Дневной лимит выпуска исчерпан. Дождитесь следующего дня или измените лимит администрацией.";
            case NO_TREASURY -> "Казна монетного двора не привязана. Привяжите контейнер казны.";
            case TREASURY_FULL -> "В казне нет места для новых монет. Освободите слоты.";
            case NO_ROOM -> "Не хватило места в источнике слитков. Операция отменена, металл не сожжён.";
            case NOT_ADMIN -> "Чеканить монеты может только администрация сервера.";
            case INVALID_INPUT -> "Неверные параметры монетного двора.";
            case OVERFLOW -> "Слишком большой объём выпуска. Разделите операцию на части.";
        };
    }

    public static String message(PurchaseStatus status) {
        return switch (status) {
            case BOUGHT -> "Монетный двор Avalon закупил металл и оплатил его из настоящей казны.";
            case NOT_ADMIN -> "Закупать металл может только администрация сервера.";
            case NO_PRICE -> "Цена закупки этого металла не задана администрацией. Закупка не выполняется.";
            case NO_METAL -> "У продавца нет нужного количества металла. Сделка не выполняется.";
            case NO_FUNDS -> "В казне монетного двора не хватает средств на закупку. Сделка не выполняется.";
            case NO_ROOM -> "Оплату невозможно провести: в контейнере продавца нет места, либо в казне нет монет нужного номинала.";
            case INVALID_INPUT -> "Неверные параметры закупки металла.";
        };
    }
}
