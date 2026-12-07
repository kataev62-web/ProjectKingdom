package ru.projectkingdom.maritime;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.NonNullList;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.Container;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.network.NetworkHooks;
import ru.projectkingdom.enterprise.EnterpriseBindingRole;
import ru.projectkingdom.enterprise.EnterpriseKind;
import ru.projectkingdom.npc.KingdomCurrency;
import ru.projectkingdom.npc.KingdomEnterpriseData;
import ru.projectkingdom.npc.KingdomCivicsData;

/** Durable 27-slot physical cargo warehouse and its player owner. */
public final class KingdomPortBlockEntity extends BlockEntity implements Container, MenuProvider {
    private final NonNullList<ItemStack> items = NonNullList.withSize(27, ItemStack.EMPTY);
    private final SimpleContainer cashbox = new SimpleContainer(9) {
        @Override public boolean canPlaceItem(int slot, ItemStack stack) {
            return stack.is(KingdomCurrency.COPPER.get()) || stack.is(KingdomCurrency.SILVER.get())
                    || stack.is(KingdomCurrency.GOLD.get());
        }
        @Override public void setChanged() { super.setChanged(); KingdomPortBlockEntity.this.setChanged(); }
    };
    private UUID owner;
    private String name = "Порт";
    private UUID enterpriseId;
    private UUID townId;
    private int farePerStack = 10;
    private int portFee = 5;
    private boolean publicPort;
    private boolean governmentPort;

    public KingdomPortBlockEntity(BlockPos pos, BlockState state) {
        super(KingdomPortRegistry.ENTITY.get(), pos, state);
    }
    @Override public void onLoad() {
        super.onLoad();
        if (level instanceof ServerLevel server) {
            ensureEnterprise(server.getServer());
            KingdomMaritimeData.get(server.getServer()).registerPort(key(), owner, publicPort, enterpriseId, townId,
                    governmentPort, farePerStack, portFee);
            KingdomMaritimeEvents.linkNearbyCurrentsHarbor(server, worldPosition, this);
        }
    }
    public UUID owner() { return owner; }
    public String portName() { return name; }
    public UUID enterpriseId() { return enterpriseId; }
    public UUID townId() { return townId; }
    public int farePerStack() { return farePerStack; }
    public int portFee() { return portFee; }
    public boolean publicPort() { return publicPort; }
    public boolean governmentPort() { return governmentPort; }
    public Container cargo() { return this; }
    /** Trusted server-only access; never put the cashbox in an ordinary cargo slot. */
    public Container cashbox() { return cashbox; }
    public String key() { return level == null ? "" : level.dimension().location() + "|" + worldPosition.asLong(); }
    public boolean bind(ServerPlayer player) {
        if (player == null || owner != null || level == null || level.isClientSide) return false;
        owner = player.getUUID();
        KingdomEnterpriseData firms = KingdomEnterpriseData.get(player.getServer());
        var firm = firms.create(owner, name, EnterpriseKind.PORT);
        if (firm == null) { owner = null; return false; }
        enterpriseId = firm.id();
        firms.bindStorage(owner, enterpriseId, EnterpriseBindingRole.RAW_STORAGE,
                level.dimension().location().toString(), worldPosition);
        var town = KingdomCivicsData.get(player.getServer()).townOf(owner);
        if (town != null) {
            townId = town.id();
            governmentPort = town.mayor().equals(owner);
            publicPort = governmentPort;
        }
        publishDirectory(); changed(); return true;
    }
    public boolean rename(String value, Player actor) {
        if (!canManage(actor) || value == null || value.isBlank()) return false;
        name = value.strip().substring(0, Math.min(40, value.strip().length()));
        if (level != null && !level.isClientSide && enterpriseId != null)
            KingdomEnterpriseData.get(level.getServer()).rename(owner, enterpriseId, name);
        publishDirectory(); changed(); return true;
    }
    public boolean canManage(Player player) {
        if (player == null || owner == null) return false;
        if (owner.equals(player.getUUID())) return true;
        return level != null && !level.isClientSide && enterpriseId != null
                && KingdomEnterpriseData.get(level.getServer()).mayManage(player.getUUID(), enterpriseId);
    }
    public boolean canView(Player player) { return canManage(player) || (publicPort && player != null); }
    public String townName() {
        if (townId == null || level == null || level.isClientSide) return townId == null ? "не привязан" : "";
        var town = KingdomCivicsData.get(level.getServer()).townById(townId);
        return town == null ? "поселение не найдено" : town.name();
    }
    public String routeSummary(Player viewer) {
        if (level == null || level.isClientSide || !(viewer instanceof ServerPlayer player)) return "";
        var data = KingdomMaritimeData.get(player.getServer());
        String dest = data.destinationForSource(key());
        if (dest != null) return "Отправление → " + describePort(dest);
        var inbound = data.incomingRoute(key());
        return inbound == null ? "маршрут не задан" : "Прибытие ← " + describePort(inbound);
    }
    private String describePort(String portKey) {
        int separator = portKey.lastIndexOf('|');
        if (separator <= 0 || level == null || level.getServer() == null) return portKey;
        try {
            var dimension = new net.minecraft.resources.ResourceLocation(portKey.substring(0, separator));
            BlockPos pos = BlockPos.of(Long.parseLong(portKey.substring(separator + 1)));
            for (ServerLevel candidate : level.getServer().getAllLevels())
                if (candidate.dimension().location().equals(dimension) && candidate.hasChunkAt(pos)
                        && candidate.getBlockEntity(pos) instanceof KingdomPortBlockEntity other)
                    return other.portName();
        } catch (RuntimeException ignored) { }
        return portKey;
    }
    private void publishDirectory() {
        if (level instanceof ServerLevel server && owner != null)
            KingdomMaritimeData.get(server.getServer()).registerPort(key(), owner, publicPort, enterpriseId, townId,
                    governmentPort, farePerStack, portFee);
    }
    private void changed() {
        setChanged();
        if (level != null && !level.isClientSide)
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
    }
    private void ensureEnterprise(MinecraftServer server) {
        if (server == null || owner == null || enterpriseId != null) return;
        var data = KingdomEnterpriseData.get(server);
        var firm = data.create(owner, name, EnterpriseKind.PORT);
        if (firm == null) return;
        enterpriseId = firm.id();
        data.bindStorage(owner, enterpriseId, EnterpriseBindingRole.RAW_STORAGE,
                level.dimension().location().toString(), worldPosition);
        changed();
    }
    public void adjustFare(ServerPlayer actor, int delta) {
        if (!canManage(actor)) return;
        farePerStack = Math.max(0, Math.min(100_000, farePerStack + delta)); publishDirectory(); changed();
    }
    public void adjustPortFee(ServerPlayer actor, int delta) {
        if (!canManage(actor)) return;
        portFee = Math.max(0, Math.min(100_000, portFee + delta)); publishDirectory(); changed();
    }
    public void togglePublic(ServerPlayer actor) {
        if (!canManage(actor)) return;
        if (governmentPort && !actor.getUUID().equals(owner)) return;
        publicPort = !publicPort; publishDirectory(); changed();
    }
    public void toggleGovernment(ServerPlayer actor) {
        if (!canManage(actor) || !actor.getUUID().equals(owner)) return;
        var town = KingdomCivicsData.get(actor.getServer()).townOf(owner);
        if (town == null || !town.mayor().equals(owner)) {
            actor.sendSystemMessage(Component.literal("[Порт] Государственный статус может установить только мэр поселения.")); return;
        }
        governmentPort = !governmentPort; townId = town.id();
        if (governmentPort) publicPort = true;
        publishDirectory(); changed();
    }
    public void bindSettlement(ServerPlayer actor) {
        if (!canManage(actor) || !actor.getUUID().equals(owner)) return;
        var town = KingdomCivicsData.get(actor.getServer()).townOf(owner);
        if (town == null) { actor.sendSystemMessage(Component.literal("[Порт] Сначала вступите в поселение.")); return; }
        townId = town.id(); governmentPort = town.mayor().equals(owner);
        if (governmentPort) publicPort = true;
        publishDirectory(); changed();
    }
    public void open(ServerPlayer player) {
        if (!canView(player) || !stillValid(player)) return;
        NetworkHooks.openScreen(player, this, buf -> {
            buf.writeBlockPos(worldPosition); buf.writeBoolean(canManage(player)); buf.writeUtf(name, 40);
            buf.writeInt(farePerStack); buf.writeInt(portFee); buf.writeBoolean(publicPort);
            buf.writeBoolean(governmentPort); buf.writeUtf(townName(), 48); buf.writeUtf(routeSummary(player), 120);
            long cash = ru.projectkingdom.npc.KingdomPhysicalCash.value(cashbox);
            buf.writeLong(Math.max(0, cash));
            var history = KingdomMaritimeData.get(player.getServer()).financeFor(key());
            int count = Math.min(7, history.size()); buf.writeVarInt(count);
            for (int i = history.size()-count; i < history.size(); i++) {
                var entry = history.get(i); buf.writeUtf(entry.type(), 48); buf.writeLong(entry.copper());
            }
        });
    }
    @Override public Component getDisplayName() { return Component.literal("Порт — " + name); }
    @Override public AbstractContainerMenu createMenu(int id, Inventory inventory, Player player) {
        return canView(player) ? new KingdomPortMenu(id, inventory, this, canManage(player)) : null;
    }
    @Override public int getContainerSize() { return items.size(); }
    @Override public boolean isEmpty() { return items.stream().allMatch(ItemStack::isEmpty); }
    @Override public ItemStack getItem(int slot) { return slot >= 0 && slot < items.size() ? items.get(slot) : ItemStack.EMPTY; }
    @Override public ItemStack removeItem(int slot, int amount) {
        if (!authorizedOpen() || slot < 0 || slot >= items.size()) return ItemStack.EMPTY;
        ItemStack result = net.minecraft.world.ContainerHelper.removeItem(items, slot, amount);
        if (!result.isEmpty()) setChanged();
        return result;
    }
    @Override public ItemStack removeItemNoUpdate(int slot) {
        return slot >= 0 && slot < items.size() ? net.minecraft.world.ContainerHelper.takeItem(items, slot) : ItemStack.EMPTY;
    }
    @Override public void setItem(int slot, ItemStack stack) {
        if (!authorizedOpen() || slot < 0 || slot >= items.size()) return;
        items.set(slot, stack.copy());
        if (items.get(slot).getCount() > getMaxStackSize()) items.get(slot).setCount(getMaxStackSize());
        setChanged();
    }
    @Override public boolean canPlaceItem(int slot, ItemStack stack) { return authorizedOpen() && slot >= 0 && slot < items.size(); }
    @Override public boolean stillValid(Player player) {
        return level != null && canView(player) && level.getBlockEntity(worldPosition) == this
                && player.distanceToSqr(worldPosition.getX()+0.5, worldPosition.getY()+0.5, worldPosition.getZ()+0.5) <= 64.0;
    }
    @Override public void clearContent() {
        if (!authorizedOpen()) return;
        for (int i = 0; i < items.size(); i++) items.set(i, ItemStack.EMPTY);
        setChanged();
    }
    private boolean authorizedOpen() { return owner != null && level != null; }
    @Override protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        if (owner != null) tag.putUUID("Owner", owner);
        if (enterpriseId != null) tag.putUUID("Enterprise", enterpriseId);
        if (townId != null) tag.putUUID("Town", townId);
        tag.putString("PortName", name);
        tag.putInt("FarePerStack", farePerStack); tag.putInt("PortFee", portFee);
        tag.putBoolean("Public", publicPort); tag.putBoolean("Government", governmentPort);
        ContainerHelper.saveAllItems(tag, items);
        net.minecraft.nbt.ListTag cash = new net.minecraft.nbt.ListTag();
        for (int slot = 0; slot < cashbox.getContainerSize(); slot++) {
            ItemStack stack = cashbox.getItem(slot);
            if (!stack.isEmpty()) {
                CompoundTag entry = new CompoundTag(); entry.putInt("Slot", slot); entry.put("Item", stack.save(new CompoundTag()));
                cash.add(entry);
            }
        }
        tag.put("PortCashbox", cash);
    }
    @Override public void load(CompoundTag tag) {
        super.load(tag);
        owner = tag.hasUUID("Owner") ? tag.getUUID("Owner") : null;
        enterpriseId = tag.hasUUID("Enterprise") ? tag.getUUID("Enterprise") : null;
        townId = tag.hasUUID("Town") ? tag.getUUID("Town") : null;
        name = tag.getString("PortName"); if (name.isBlank()) name = "Порт";
        farePerStack = Math.max(0, Math.min(100_000, tag.getInt("FarePerStack")));
        portFee = Math.max(0, Math.min(100_000, tag.getInt("PortFee")));
        publicPort = tag.getBoolean("Public"); governmentPort = tag.getBoolean("Government");
        ContainerHelper.loadAllItems(tag, items);
        net.minecraft.nbt.ListTag cash = tag.getList("PortCashbox", net.minecraft.nbt.Tag.TAG_COMPOUND);
        for (int index = 0; index < cash.size(); index++) {
            CompoundTag entry = cash.getCompound(index); int slot = entry.getInt("Slot");
            if (slot < 0 || slot >= cashbox.getContainerSize() || !entry.contains("Item", net.minecraft.nbt.Tag.TAG_COMPOUND)) continue;
            ItemStack stack = ItemStack.of(entry.getCompound("Item"));
            if (cashbox.canPlaceItem(slot, stack)) cashbox.setItem(slot, stack);
        }
    }
}
