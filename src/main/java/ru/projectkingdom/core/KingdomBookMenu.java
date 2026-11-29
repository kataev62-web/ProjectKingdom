package ru.projectkingdom.core;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;

public final class KingdomBookMenu extends AbstractContainerMenu {
    private final long bankBalance;
    private final long totalCapital;
    private final String dynasty, town, nation, civicRole;

    public KingdomBookMenu(int containerId, Inventory inventory, FriendlyByteBuf buffer) {
        this(containerId, inventory, Math.max(0, buffer.readLong()), Math.max(0, buffer.readLong()),
                buffer.readUtf(128), buffer.readUtf(128), buffer.readUtf(128), buffer.readUtf(128));
    }

    public KingdomBookMenu(int containerId, Inventory inventory, long bankBalance, long totalCapital) {
        this(containerId, inventory, bankBalance, totalCapital, "Нет данных", "Нет данных", "Нет данных", "Нет данных");
    }

    public KingdomBookMenu(int containerId, Inventory inventory, long bankBalance, long totalCapital,
                           String dynasty, String town, String nation, String civicRole) {
        super(KingdomBookRegistry.PLAYER_BOOK_MENU.get(), containerId);
        this.dynasty = dynasty;
        this.town = town;
        this.nation = nation;
        this.civicRole = civicRole;
        this.bankBalance = Math.max(0, bankBalance);
        this.totalCapital = Math.max(this.bankBalance, totalCapital);
    }

    public String dynasty() { return dynasty; }
    public String town() { return town; }
    public String nation() { return nation; }
    public String civicRole() { return civicRole; }
    public long bankBalance() { return bankBalance; }
    public long totalCapital() { return totalCapital; }

    @Override public ItemStack quickMoveStack(Player player, int slot) { return ItemStack.EMPTY; }
    @Override public boolean stillValid(Player player) { return true; }
}
