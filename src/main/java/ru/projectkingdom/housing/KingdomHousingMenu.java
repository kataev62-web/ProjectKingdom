package ru.projectkingdom.housing;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.network.NetworkHooks;
import ru.projectkingdom.npc.KingdomNpcData;

/**
 * The desk of a house: the owner sees the household, the free places, the rent
 * and the term and decides who lives there.
 *
 * <p>The menu is a server menu: every action is executed on the server and
 * every value it shows is the value of the durable record of the house. The
 * action slots are the buttons of the desk, the client sends a click of the
 * slot and the server performs the action.
 */
public final class KingdomHousingMenu extends AbstractContainerMenu {
    /** Settle a homeless adult resident of the settlement into a free place. */
    public static final int ACTION_SETTLE = 0;
    /** One more place in the house. */
    public static final int ACTION_CAPACITY_UP = 1;
    /** One place less in the house. */
    public static final int ACTION_CAPACITY_DOWN = 2;
    /** A higher rent. */
    public static final int ACTION_PRICE_UP = 3;
    /** A lower rent. */
    public static final int ACTION_PRICE_DOWN = 4;
    /** Another term of the rent. */
    public static final int ACTION_TERM = 5;
    /** The resident of the house leaves. */
    public static final int ACTION_EVICT = 6;
    /** The number of the actions of the desk. */
    public static final int ACTION_COUNT = 7;

    private final UUID homeId;
    private final BlockPos pos;
    private final String dimension;
    private final String ownerName;
    private final List<String> residents;
    private final int capacity;
    private final int free;
    private final long price;
    private final int days;
    private final long expiresAt;

    /** An action of the desk: the click of the slot is the request of the owner. */
    private static final class ActionSlot extends Slot {
        private ActionSlot(int index) { super(new SimpleContainer(1), 0, -1000, -1000); }
        @Override public boolean mayPickup(Player player) { return false; }
        @Override public boolean mayPlace(ItemStack stack) { return false; }
    }

    /** The client side menu: the same values as the server sends with the screen. */
    public KingdomHousingMenu(int id, Inventory inventory, FriendlyByteBuf data) {
        super(KingdomHousingRegistry.MENU.get(), id);
        this.homeId = data.readUUID();
        this.pos = data.readBlockPos();
        this.dimension = data.readUtf(80);
        this.ownerName = data.readUtf(80);
        this.capacity = data.readInt();
        this.free = data.readInt();
        this.price = data.readLong();
        this.days = data.readInt();
        this.expiresAt = data.readLong();
        int count = data.readInt();
        List<String> names = new ArrayList<>();
        for (int i = 0; i < count; i++) names.add(data.readUtf(80));
        this.residents = List.copyOf(names);
        addActions();
    }

    /** The server side menu: the values of the durable record of the house. */
    private KingdomHousingMenu(int id, Inventory inventory, KingdomHousingData.Home home,
                               String ownerName, List<String> residents) {
        super(KingdomHousingRegistry.MENU.get(), id);
        this.homeId = home.id();
        this.pos = home.pos().immutable();
        this.dimension = home.dimension();
        this.ownerName = ownerName;
        this.residents = List.copyOf(residents);
        this.capacity = home.capacity();
        this.free = KingdomHousingService.freeSlots(home);
        this.price = home.priceCopper();
        this.days = home.days();
        this.expiresAt = home.expiresAt();
        addActions();
    }

    private void addActions() {
        for (int index = 0; index < ACTION_COUNT; index++) addSlot(new ActionSlot(index));
    }

    public UUID homeId() { return homeId; }
    public BlockPos pos() { return pos; }
    public String dimension() { return dimension; }
    public String ownerName() { return ownerName; }
    public List<String> residents() { return residents; }
    public int capacity() { return capacity; }
    public int freeSlots() { return free; }
    public long price() { return price; }
    public int days() { return days; }
    public long expiresAt() { return expiresAt; }

    /** The desk of the house is opened by the owner of the house. */
    public static void open(ServerPlayer player, KingdomHousingBlockEntity house) {
        if (player == null || house == null) return;
        var level = player.serverLevel();
        if (!level.hasChunkAt(house.getBlockPos())) return;
        if (house.getBlockPos().distSqr(player.blockPosition()) > 64) return;
        var home = KingdomHousingData.get(player.getServer()).home(house.homeId());
        if (home == null) return;
        openRecord(player, KingdomHousingService.refresh(player.getServer(), level, home));
    }

    /** The desk of a known house. */
    public static void openRecord(ServerPlayer player, KingdomHousingData.Home home) {
        if (player == null || home == null) return;
        var server = player.getServer();
        var level = player.serverLevel();
        if (!level.hasChunkAt(home.pos())) return;
        final var record = KingdomHousingService.refresh(server, level, home);
        final var names = residentNames(server, record);
        final var owner = ownerName(server, record, player);
        NetworkHooks.openScreen(player, new MenuProvider() {
            @Override public Component getDisplayName() { return Component.literal("Kingdom — Жилой дом"); }
            @Override public AbstractContainerMenu createMenu(int id, Inventory inventory, Player ignored) {
                return new KingdomHousingMenu(id, inventory, record, owner, names);
            }
        }, buf -> {
            buf.writeUUID(record.id());
            buf.writeBlockPos(record.pos());
            buf.writeUtf(record.dimension(), 80);
            buf.writeUtf(owner, 80);
            buf.writeInt(record.capacity());
            buf.writeInt(KingdomHousingService.freeSlots(record));
            buf.writeLong(record.priceCopper());
            buf.writeInt(record.days());
            buf.writeLong(record.expiresAt());
            buf.writeInt(names.size());
            for (var name : names) buf.writeUtf(name, 80);
        });
    }

    /** The names of the residents of the house. */
    public static List<String> residentNames(MinecraftServer server, KingdomHousingData.Home home) {
        List<String> names = new ArrayList<>();
        if (server == null || home == null) return names;
        for (var resident : home.residents()) {
            var worker = KingdomHousingService.workerById(server, resident.id());
            names.add(worker == null ? "житель" : worker.name);
        }
        return names;
    }

    /** The name of the owner of the house as the player sees it. */
    public static String ownerName(MinecraftServer server, KingdomHousingData.Home home, Player player) {
        if (home == null || home.owner() == null) return "неизвестный владелец";
        if (player != null && home.owner().equals(player.getUUID())) return player.getName().getString();
        return "другой владелец";
    }

    @Override public ItemStack quickMoveStack(Player player, int index) { return ItemStack.EMPTY; }

    @Override public boolean stillValid(Player player) {
        if (!(player instanceof ServerPlayer server) || !player.isAlive()) return false;
        var level = server.serverLevel();
        if (!level.hasChunkAt(pos) || pos.distSqr(player.blockPosition()) > 64) return false;
        return KingdomHousingData.get(server.getServer()).home(homeId) != null;
    }

    /** The action of the desk, executed on the server. */
    @Override public void clicked(int slotId, int button, ClickType type, Player player) {
        if (slotId < 0 || slotId >= ACTION_COUNT) return;
        if (type != ClickType.PICKUP) return;
        if (!(player instanceof ServerPlayer server)) return;
        var level = server.serverLevel();
        var home = KingdomHousingData.get(server.getServer()).home(homeId);
        if (home == null || !level.hasChunkAt(pos) || pos.distSqr(server.blockPosition()) > 64) {
            server.closeContainer();
            return;
        }
        var outcome = apply(server.getServer(), level, home, slotId, server);
        server.sendSystemMessage(Component.literal("[Kingdom] " + outcome.message()));
        // The desk is opened again, the owner sees the new state of the house.
        var updated = KingdomHousingData.get(server.getServer()).home(homeId);
        if (updated != null) openRecord(server, updated);
    }

    /** The action of the owner and the action of the resident of the house. */
    private static KingdomHousingService.Outcome apply(MinecraftServer server, ServerLevel level,
                                                        KingdomHousingData.Home home, int action,
                                                        ServerPlayer player) {
        boolean owner = home.owner() != null && home.owner().equals(player.getUUID());
        switch (action) {
            case ACTION_SETTLE: {
                if (!owner) return KingdomHousingService.Outcome.fail("Только владелец поселит жильца.");
                return settleNext(server, level, home);
            }
            case ACTION_CAPACITY_UP: {
                if (!owner) return KingdomHousingService.Outcome.fail("Только владелец меняет вместимость дома.");
                int capacity = Math.min(KingdomHousingData.MAX_CAPACITY, home.capacity() + 1);
                if (capacity == home.capacity())
                    return KingdomHousingService.Outcome.fail("Больше мест в доме не положить.");
                KingdomHousingService.apply(server, level, home.withCapacity(capacity));
                return KingdomHousingService.Outcome.ok("Вместимость дома: " + capacity + ".");
            }
            case ACTION_CAPACITY_DOWN: {
                if (!owner) return KingdomHousingService.Outcome.fail("Только владелец меняет вместимость дома.");
                int capacity = Math.max(1, home.capacity() - 1);
                if (capacity == home.capacity())
                    return KingdomHousingService.Outcome.fail("В доме должно остаться хотя бы одно место.");
                KingdomHousingService.apply(server, level, home.withCapacity(capacity));
                return KingdomHousingService.Outcome.ok("Вместимость дома: " + capacity + ".");
            }
            case ACTION_PRICE_UP: {
                if (!owner) return KingdomHousingService.Outcome.fail("Только владелец меняет аренду.");
                long price = Math.min(1_000_000L, home.priceCopper() + 5L);
                KingdomHousingService.apply(server, level, home.withPrice(price));
                return KingdomHousingService.Outcome.ok("Аренда: " + price + " мед.");
            }
            case ACTION_PRICE_DOWN: {
                if (!owner) return KingdomHousingService.Outcome.fail("Только владелец меняет аренду.");
                long price = Math.max(0L, home.priceCopper() - 5L);
                KingdomHousingService.apply(server, level, home.withPrice(price));
                return KingdomHousingService.Outcome.ok("Аренда: " + price + " мед.");
            }
            case ACTION_TERM: {
                if (!owner) return KingdomHousingService.Outcome.fail("Только владелец меняет срок аренды.");
                int days = home.days() == 1 ? 7 : home.days() == 7 ? 30 : 1;
                KingdomHousingService.apply(server, level, home.withDays(days));
                return KingdomHousingService.Outcome.ok("Срок аренды: " + days + " дн.");
            }
            case ACTION_EVICT: {
                if (!owner) return KingdomHousingService.Outcome.fail("Только владелец выселяет жильца.");
                if (home.residents().isEmpty())
                    return KingdomHousingService.Outcome.fail("В доме никто не живёт.");
                var worker = KingdomHousingService.workerById(server, home.residents().get(0).id());
                if (worker == null) return KingdomHousingService.Outcome.fail("Житель не найден.");
                var villager = villager(level, worker);
                return KingdomHousingService.release(server, level, home, villager, worker);
            }
            default: return KingdomHousingService.Outcome.fail("Неизвестное действие.");
        }
    }

    /** A homeless adult resident of the settlement takes a free place of the house. */
    private static KingdomHousingService.Outcome settleNext(MinecraftServer server, ServerLevel level,
                                                            KingdomHousingData.Home home) {
        for (var worker : KingdomNpcData.get(server).all()) {
            if (worker.hasHome || worker.ageYears < 18) continue;
            if (!home.dimension().equals(worker.dimension)) continue;
            if (!home.townId().equals(worker.settlement)) continue;
            var villager = villager(level, worker);
            if (villager == null) continue;
            int slot = KingdomHousingService.freeSlotOf(home, worker.entityId);
            if (slot < 0) continue;
            return KingdomHousingService.settle(server, level, home, slot, villager, worker);
        }
        return KingdomHousingService.Outcome.fail("Нет бездомного взрослого жителя поселения.");
    }

    /** The real entity of a resident, null when it is not loaded. */
    private static Villager villager(ServerLevel level, KingdomNpcData.Worker worker) {
        if (level == null || worker == null) return null;
        return level.getEntity(worker.entityId) instanceof Villager villager ? villager : null;
    }
}
