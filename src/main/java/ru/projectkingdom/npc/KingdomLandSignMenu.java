package ru.projectkingdom.npc;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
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
 * <p>A sign is bound to one concrete parcel of a city. The desk shows the
 * borders of that parcel, its area, the price and the real status taken from
 * the civic registry. The owner of the parcel offers it for lease, a tenant
 * pays the price at the city bank and receives the lease rights, the tenant
 * prolongs the contract. The city may also rent the parcel to one of its
 * resident NPCs.
 *
 * <p>The money really moves. The price of a lease is deposited into the vault of the city
 * bank before the contract is written, and the rent of a city parcel becomes city revenue.
 * A tenant without a bank nearby is told to come to the bank instead of getting a lease for
 * free.
 */
public final class KingdomLandSignMenu extends ChestMenu {
    /** The prices the owner can ask for. */
    private static final long[] PRICE_CHOICES = {25, 50, 100, 250, 500, 1000, 2500, 5000, 10000};
    private static final long LEASE_DURATION = 7L * 24 * 60 * 60 * 1000;
    private final ServerPlayer viewer;
    private final SimpleContainer grid;
    private final KingdomLandSignBindings.Binding binding;
    private final List<UUID> residentNpcs = new ArrayList<>();
    private int priceIndex = 2;

    private KingdomLandSignMenu(int id, Inventory inv, ServerPlayer player,
                                KingdomLandSignBindings.Binding binding, SimpleContainer container) {
        super(MenuType.GENERIC_9x3, id, inv, container, 3);
        this.grid = container;
        this.viewer = player;
        this.binding = binding;
        redraw();
    }

    /**
     * Opens the land desk of the parcel the sign is bound to.
     *
     * @return false when the bound parcel no longer belongs to a city
     */
    public static boolean open(ServerPlayer player, KingdomLandSignBindings.Binding binding) {
        if (player == null || binding == null) return false;
        var civics = KingdomCivicsData.get(player.getServer());
        if (civics.plot(binding.dimension(), binding.chunkX(), binding.chunkZ()) == null) {
            player.sendSystemMessage(Component.literal("[Земля] Участок больше не принадлежит городу. Табличка остаётся обычной табличкой."));
            return false;
        }
        player.openMenu(new SimpleMenuProvider(
                (id, inv, p) -> new KingdomLandSignMenu(id, inv, player, binding, new SimpleContainer(27)),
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
        KingdomLandSignHandler.refreshSign(viewer,binding);
        grid.clearContent();
        var civics = KingdomCivicsData.get(viewer.getServer());
        var plot = civics.plot(binding.dimension(), binding.chunkX(), binding.chunkZ());
        var offer = civics.leaseOffer(binding.dimension(), binding.chunkX(), binding.chunkZ());
        var contract = civics.leaseContract(binding.dimension(), binding.chunkX(), binding.chunkZ());
        UUID owner = civics.plotOwner(binding.dimension(), binding.chunkX(), binding.chunkZ());
        boolean isOwner = viewer.getUUID().equals(owner);
        long price = PRICE_CHOICES[priceIndex];
        var reservation=civics.leaseReservation(binding.dimension(),binding.chunkX(),binding.chunkZ(),System.currentTimeMillis());

        item(4, Items.MAP, "Участок: чанк " + binding.chunkX() + ", " + binding.chunkZ());
        item(3, Items.PAPER, "Границы: X " + binding.minBlockX() + "…" + binding.maxBlockX()
                + ", Z " + binding.minBlockZ() + "…" + binding.maxBlockZ());
        item(5, Items.PAPER, "Площадь: " + binding.area() + " м² (16×16 блоков)");
        item(10, Items.LEATHER, "Цена аренды: " + (offer!=null?offer.priceCopper():contract!=null?contract.paidCopper():price) + " медных");
        item(12, Items.HOPPER, "Следующая цена: " + PRICE_CHOICES[(priceIndex + 1) % PRICE_CHOICES.length]);
        if (isOwner && offer == null && contract == null) {
            item(19, Items.OAK_SIGN, "Предложить участок в аренду за " + price + " медных");
        }
        if (offer != null) {
            item(20, Items.OAK_SIGN, "Зарезервировать за " + offer.priceCopper() + " медных (оплата в банке)");
        }
        boolean tenant = contract != null && viewer.getUUID().equals(contract.tenant());
        if (contract != null && (tenant || viewer.getUUID().equals(contract.landlord()))) {
            long remaining = Math.max(0, contract.expiresAt() - System.currentTimeMillis());
            item(13, Items.WRITABLE_BOOK, Component.translatable("screen.kingdomnpc.land.contract", contract.paidCopper(), remaining / 3600000L));
        }
        if (tenant && civics.canRenewLease(viewer.getUUID(), binding.dimension(), binding.chunkX(), binding.chunkZ(), System.currentTimeMillis())) {
            item(21, Items.OAK_SIGN, "Продлить аренду за " + contract.paidCopper() + " медных (оплата в банке)");
        }
        var debt = civics.leaseDebt(binding.dimension(), binding.chunkX(), binding.chunkZ());
        if (debt != null && (viewer.getUUID().equals(debt.tenant()) || viewer.getUUID().equals(debt.landlord())))
            item(14, Items.PAPER, Component.translatable("screen.kingdomnpc.land.debt", debt.copper()));
        String status = plot == null ? "Участок не принадлежит городу"
                : contract != null ? "Сдан в аренду: " + KingdomIdentityNames.name(viewer.getServer(), contract.tenant())
                : reservation != null ? "Зарезервирован до оплаты: "+KingdomIdentityNames.name(viewer.getServer(),reservation.tenant())
                : offer != null ? "Есть предложение аренды за " + offer.priceCopper() + " медных"
                : "Свободен";
        item(15, Items.BOOK, "Статус: " + status);
        item(16, Items.PAPER, owner == null ? "Владелец: город" : "Владелец: " + KingdomIdentityNames.name(viewer.getServer(), owner));
        item(22, Items.BARRIER, Component.translatable("screen.kingdomnpc.land.reservation_unavailable"));
        item(26, Items.BARRIER, "Закрыть");
        residentNpcs.clear();
        var town = plot == null ? null : civics.townById(plot.town());
        if (town != null && contract == null) {
            for (UUID member : civics.townMembers(town.id(), 0, 32)) {
                if (!KingdomNpcLandLease.isResidentNpc(viewer, town.id(), member)) continue;
                residentNpcs.add(member);
                if (residentNpcs.size() >= 3) break;
            }
        }
        for (int i = 0; i < residentNpcs.size(); i++) {
            UUID npc = residentNpcs.get(i);
            item(23 + i, Items.VILLAGER_SPAWN_EGG,
                    "Сдать участок в аренду NPC: " + KingdomIdentityNames.name(viewer.getServer(), npc));
        }
    }

    @Override public void clicked(int slot, int button, ClickType type, Player player) {
        if (!(player instanceof ServerPlayer server) || server != viewer || !stillValid(server)) return;
        if (type != ClickType.PICKUP || button != 0 || slot < 0 || slot >= 27) return;
        if (slot == 26) {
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
            if (civics.offerLease(server.getUUID(), binding.dimension(), binding.chunkX(), binding.chunkZ(), price, LEASE_DURATION))
                server.sendSystemMessage(Component.literal("[Земля] Табличка объявляет аренду за " + price + " медных."));
            else
                server.sendSystemMessage(Component.literal("[Земля] Табличку нельзя объявить: участок занят или вы им не владеете."));
            redraw();
            return;
        }
        if (slot == 20 || slot == 21) {
            boolean renewal = slot == 21;
            if(!renewal){
                boolean reserved=civics.reserveLease(server.getUUID(),binding.dimension(),binding.chunkX(),binding.chunkZ(),System.currentTimeMillis());
                server.sendSystemMessage(Component.literal(reserved
                        ? "[Земля] Участок "+binding.label()+" зарезервирован на сутки. Оплатите аренду в разделе банка «Аренда»."
                        : "[Земля] Участок занят или зарезервирован другим арендатором."));
                redraw();return;
            }
            var bank = KingdomBankData.get(server.getServer());
            if (!bank.atBranch(server)) {
                server.sendSystemMessage(Component.literal("[Земля] Оплата аренды проходит через городской банк. "
                        + "Подойдите к банку своего города с монетами."));
                return;
            }
            if (bank.payLeaseCash(server, binding.dimension(), binding.chunkX(), binding.chunkZ(), renewal)) {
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
        if (slot >= 23 && slot <= 25 && slot - 23 < residentNpcs.size()) {
            UUID npc = residentNpcs.get(slot - 23);
            var plot = civics.plot(binding.dimension(), binding.chunkX(), binding.chunkZ());
            UUID townId = plot == null ? null : plot.town();
            if (townId == null) {
                server.sendSystemMessage(Component.literal("[Земля] Участок не принадлежит городу."));
                return;
            }
            if (KingdomNpcLandLease.leaseToResident(server, townId, binding.dimension(),
                    binding.chunkX(), binding.chunkZ(), npc))
                server.sendSystemMessage(Component.literal("[Земля] Участок арендован жителем "
                        + KingdomIdentityNames.name(server.getServer(), npc) + "."));
            else
                server.sendSystemMessage(Component.literal("[Земля] " + KingdomNpcLandLease.refusal(server, townId, npc)));
            redraw();
            return;
        }
        if (slot == 22)
            server.sendSystemMessage(Component.translatable("screen.kingdomnpc.land.reservation_unavailable"));
    }

    @Override public ItemStack quickMoveStack(Player player, int slot) { return ItemStack.EMPTY; }
    @Override public boolean stillValid(Player player) {
        if (player != viewer || !player.isAlive()) return false;
        if (!player.level().dimension().location().toString().equals(binding.dimension())) return false;
        return (player.blockPosition().getX() >> 4) == binding.chunkX()
                && (player.blockPosition().getZ() >> 4) == binding.chunkZ();
    }
}
