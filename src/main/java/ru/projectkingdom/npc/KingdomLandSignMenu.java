package ru.projectkingdom.npc;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * The land desk of a sign.
 *
 * <p>A sign in a plot opens the real actions of that plot: the owner of the plot offers it
 * for lease, a tenant pays the price at the city bank and receives the lease rights, the
 * tenant prolongs the contract. Purchase reservations are not available.
 *
 * <p>The money really moves. The price of a lease is deposited into the vault of the city
 * bank before the contract is written, and the landlord receives a backed receipt there. A
 * tenant without a bank nearby is told to come to the bank instead of getting a lease for
 * free.
 */
public final class KingdomLandSignMenu extends ChestMenu {
    /** The prices the owner can ask for. */
    private static final long[] PRICE_CHOICES = {25, 50, 100, 250, 500, 1000, 2500, 5000, 10000};
    private static final long LEASE_DURATION = 7L * 24 * 60 * 60 * 1000;
    private final ServerPlayer viewer;
    private final SimpleContainer grid;
    private final String dimension;
    private final int chunkX, chunkZ;
    private int priceIndex = 2;

    private KingdomLandSignMenu(int id, Inventory inv, ServerPlayer player, String dimension,
                                int x, int z, SimpleContainer container) {
        super(MenuType.GENERIC_9x3, id, inv, container, 3);
        this.grid = container;
        this.viewer = player;
        this.dimension = dimension;
        this.chunkX = x;
        this.chunkZ = z;
        redraw();
    }

    /**
     * Opens the land desk of the sign the player is looking at.
     *
     * @return false when the chunk holds no plot of a city
     */
    public static boolean open(ServerPlayer player, String dimension, int x, int z) {
        if (player == null || dimension == null) return false;
        var civics = KingdomCivicsData.get(player.getServer());
        if (civics.plot(dimension, x, z) == null) return false;
        player.openMenu(new SimpleMenuProvider(
                (id, inv, p) -> new KingdomLandSignMenu(id, inv, player, dimension, x, z, new SimpleContainer(27)),
                Component.literal("Kingdom | Земельная табличка")));
        return true;
    }

    private void item(int slot, Item type, String label) {
        item(slot, type, Component.literal(label));
    }

    private void item(int slot, Item type, Component label) {
        ItemStack stack = new ItemStack(type);
        stack.setHoverName(label);
        grid.setItem(slot, stack);
    }

    private void redraw() {
        grid.clearContent();
        var civics = KingdomCivicsData.get(viewer.getServer());
        var plot = civics.plot(dimension, chunkX, chunkZ);
        var offer = civics.leaseOffer(dimension, chunkX, chunkZ);
        var contract = civics.leaseContract(dimension, chunkX, chunkZ);
        boolean owner = viewer.getUUID().equals(civics.plotOwner(dimension, chunkX, chunkZ));
        long price = PRICE_CHOICES[priceIndex];

        item(10, Items.LEATHER, "Цена аренды: " + price + " медных");
        item(12, Items.HOPPER, "Следующая цена: " + PRICE_CHOICES[(priceIndex + 1) % PRICE_CHOICES.length]);
        if (owner && offer == null && contract == null) {
            item(19, Items.OAK_SIGN, "Предложить участок в аренду за " + price + " медных");
        }
        if (offer != null) {
            item(20, Items.OAK_SIGN, "Принять аренду за " + offer.priceCopper() + " медных (оплата в банке)");
        }
        boolean tenant = contract != null && viewer.getUUID().equals(contract.tenant());
        if (contract != null && (tenant || viewer.getUUID().equals(contract.landlord()))) {
            long remaining = Math.max(0, contract.expiresAt() - System.currentTimeMillis());
            item(13, Items.WRITABLE_BOOK, Component.translatable("screen.kingdomnpc.land.contract", contract.paidCopper(), remaining / 3600000L));
        }
        if (tenant && civics.canRenewLease(viewer.getUUID(), dimension, chunkX, chunkZ, System.currentTimeMillis())) {
            item(21, Items.OAK_SIGN, "Продлить аренду за " + contract.paidCopper() + " медных (оплата в банке)");
        }
        var debt = civics.leaseDebt(dimension, chunkX, chunkZ);
        if (debt != null && (viewer.getUUID().equals(debt.tenant()) || viewer.getUUID().equals(debt.landlord())))
            item(14, Items.PAPER, Component.translatable("screen.kingdomnpc.land.debt", debt.copper()));
        item(22, Items.BARRIER, Component.translatable("screen.kingdomnpc.land.reservation_unavailable"));
        item(25, Items.BARRIER, "Закрыть");
        String state = plot == null ? "Участок не принадлежит городу"
                : offer != null ? "Есть предложение аренды"
                : contract != null ? "Действующий договор аренды" : "Участок свободен";
        item(4, Items.MAP, "Чанк " + chunkX + ", " + chunkZ + " | " + state);
    }

    @Override public void clicked(int slot, int button, ClickType type, Player player) {
        if (!(player instanceof ServerPlayer server) || server != viewer || !stillValid(server)) return;
        if (type != ClickType.PICKUP || button != 0 || slot < 0 || slot >= 27) return;
        if (slot == 25) {
            server.closeContainer();
            return;
        }
        if (slot == 12) {
            priceIndex = (priceIndex + 1) % PRICE_CHOICES.length;
            redraw();
            return;
        }
        if (slot == 10) {
            priceIndex = (priceIndex + PRICE_CHOICES.length - 1) % PRICE_CHOICES.length;
            redraw();
            return;
        }
        var civics = KingdomCivicsData.get(server.getServer());
        if (slot == 19) {
            long price = PRICE_CHOICES[priceIndex];
            if (civics.offerLease(server.getUUID(), dimension, chunkX, chunkZ, price, LEASE_DURATION))
                server.sendSystemMessage(Component.literal("[Земля] Табличка объявляет аренду за " + price + " медных."));
            else
                server.sendSystemMessage(Component.literal("[Земля] Табличку нельзя объявить: участок занят или вы им не владеете."));
            redraw();
            return;
        }
        if (slot == 20 || slot == 21) {
            boolean renewal = slot == 21;
            var bank = KingdomBankData.get(server.getServer());
            if (!bank.atBranch(server)) {
                server.sendSystemMessage(Component.literal("[Земля] Оплата аренды проходит через городской банк. "
                        + "Подойдите к банку своего города с монетами."));
                return;
            }
            if (bank.payLeaseCash(server, dimension, chunkX, chunkZ, renewal)) {
                server.sendSystemMessage(Component.literal(renewal
                        ? "[Земля] Аренда продлена, права на участок подтверждены."
                        : "[Земля] Аренда оплачена, права на участок получены."));
                server.closeContainer();
            } else {
                server.sendSystemMessage(Component.literal("[Земля] Оплата не прошла: проверьте сумму, место в кошельке "
                        + "и наличие предложения аренды."));
            }
            return;
        }
        if (slot == 22)
            server.sendSystemMessage(Component.translatable("screen.kingdomnpc.land.reservation_unavailable"));
    }

    @Override public ItemStack quickMoveStack(Player player, int slot) { return ItemStack.EMPTY; }
    @Override public boolean stillValid(Player player) {
        if (player != viewer || !player.isAlive()) return false;
        if (!player.level().dimension().location().toString().equals(dimension)) return false;
        return (player.blockPosition().getX() >> 4) == chunkX
                && (player.blockPosition().getZ() >> 4) == chunkZ;
    }
}
