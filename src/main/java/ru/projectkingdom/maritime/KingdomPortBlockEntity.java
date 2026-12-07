package ru.projectkingdom.maritime;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.NonNullList;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.network.NetworkHooks;

/** Durable 27-slot physical cargo warehouse and its player owner. */
public final class KingdomPortBlockEntity extends BlockEntity implements Container, MenuProvider {
    private final NonNullList<ItemStack> items = NonNullList.withSize(27, ItemStack.EMPTY);
    private UUID owner;
    private String name = "Порт";

    public KingdomPortBlockEntity(BlockPos pos, BlockState state) {
        super(KingdomPortRegistry.ENTITY.get(), pos, state);
    }
    @Override public void onLoad() {
        super.onLoad();
        if (level instanceof ServerLevel server) KingdomMaritimeEvents.linkNearbyCurrentsHarbor(server, worldPosition, this);
    }
    public UUID owner() { return owner; }
    public String portName() { return name; }
    public String key() { return level == null ? "" : level.dimension().location() + "|" + worldPosition.asLong(); }
    public boolean bind(UUID player) {
        if (player == null || owner != null) return false;
        owner = player; setChanged(); return true;
    }
    public boolean rename(String value, Player actor) {
        if (!canManage(actor) || value == null || value.isBlank()) return false;
        name = value.strip().substring(0, Math.min(40, value.strip().length())); setChanged(); return true;
    }
    public boolean canManage(Player player) { return player != null && owner != null && owner.equals(player.getUUID()); }
    public void open(ServerPlayer player) {
        if (!canManage(player) || !stillValid(player)) return;
        NetworkHooks.openScreen(player, this, worldPosition);
    }
    @Override public Component getDisplayName() { return Component.literal("Порт — " + name); }
    @Override public AbstractContainerMenu createMenu(int id, Inventory inventory, Player player) {
        return canManage(player) ? ChestMenu.threeRows(id, inventory, this) : null;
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
        return level != null && canManage(player) && level.getBlockEntity(worldPosition) == this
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
        tag.putString("PortName", name);
        net.minecraft.world.ContainerHelper.saveAllItems(tag, items);
    }
    @Override public void load(CompoundTag tag) {
        super.load(tag);
        owner = tag.hasUUID("Owner") ? tag.getUUID("Owner") : null;
        name = tag.getString("PortName"); if (name.isBlank()) name = "Порт";
        net.minecraft.world.ContainerHelper.loadAllItems(tag, items);
    }
}
