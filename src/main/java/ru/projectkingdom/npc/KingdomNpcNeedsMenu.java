package ru.projectkingdom.npc;

import java.util.List;
import java.util.function.Predicate;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * The window of the requirements of a resident.
 *
 * <p>The window is the server chest menu: one icon for one requirement, the
 * tooltip tells what the resident needs and what the owner can do. The icons
 * are never taken: every action is checked on the server, and the owner may
 * act only on the resident of his own enterprise.
 *
 * <p>The window shows the same requirements as the sign above the resident and
 * as the state of the work cycle: one resolver, one truth.
 *
 * <p>This is the port of the window of the citizen of MineColonies: a list of
 * the requirements of the citizen with the action that closes each of them.
 * The code and the layout are our own.
 */
public final class KingdomNpcNeedsMenu extends ChestMenu {
    /** The first slot of a requirement. */
    private static final int FIRST = 9;
    /** The last slot of a requirement. */
    private static final int LAST = 17;
    /** The slot of the management of the resident. */
    private static final int MANAGEMENT = 22;
    /** The slot that closes the window. */
    private static final int CLOSE = 26;

    private final SimpleContainer display;
    private final int npcId;
    private final ServerPlayer viewer;

    public KingdomNpcNeedsMenu(int containerId, Inventory inventory, ServerPlayer viewer, int npcId) {
        this(containerId, inventory, viewer, npcId, new SimpleContainer(27));
    }

    private KingdomNpcNeedsMenu(int containerId, Inventory inventory, ServerPlayer viewer, int npcId,
                                SimpleContainer contents) {
        super(MenuType.GENERIC_9x3, containerId, inventory, contents, 3);
        this.display = contents;
        this.npcId = npcId;
        this.viewer = viewer;
        redraw();
    }

    /** Whether the window belongs to this resident. */
    public boolean isForNpc(int id) {
        return id == npcId;
    }

    private KingdomNpcData.Worker worker() {
        return KingdomNpcData.get(viewer.getServer()).workers.get(npcId);
    }

    private Villager npc() {
        KingdomNpcData.Worker w = worker();
        if (w == null) return null;
        ServerLevel level = viewer.serverLevel();
        if (!w.dimension.equals(level.dimension().location().toString())) return null;
        var entity = level.getEntity(w.entityId);
        return entity instanceof Villager villager ? villager : null;
    }

    private boolean nearby(KingdomNpcData.Worker w) {
        if (w == null) return false;
        if (!viewer.level().dimension().location().toString().equals(w.dimension)) return false;
        var entity = viewer.serverLevel().getEntity(w.entityId);
        return entity != null && entity.isAlive() && viewer.distanceToSqr(entity) <= 64;
    }

    private boolean controls(KingdomNpcData.Worker w) {
        return viewer.hasPermissions(2) || viewer.getUUID().equals(w.employer);
    }

    private void info(String message) {
        viewer.sendSystemMessage(Component.literal("[Королевство] " + message));
    }

    /** The icon of a requirement without a real item. */
    private static Item marker(KingdomNpcRequest request) {
        return switch (request.kind()) {
            case HIRE -> Items.WRITABLE_BOOK;
            case CONTRACT -> Items.GOLD_INGOT;
            case ORDER -> Items.COMPARATOR;
            case ACCESS -> Items.IRON_DOOR;
            case STORAGE -> Items.CHEST;
            case TOOL -> Items.IRON_PICKAXE;
            case MATERIAL -> Items.IRON_INGOT;
            case PRODUCT_SPACE -> Items.BARREL;
            case PATH -> Items.LEAD;
            case MINE -> Items.IRON_SHOVEL;
            case FOREST -> Items.OAK_SAPLING;
            case WORKSTATION -> Items.ANVIL;
            case FOOD -> Items.BREAD;
            case REST -> Items.RED_BED;
            case WORK -> Items.CLOCK;
        };
    }

    /** What the owner can do with this requirement. */
    private static String hint(KingdomNpcRequest request) {
        return switch (request.action()) {
            case GIVE_ITEM -> " | ЛКМ: отдать в руки работнику | ПКМ: положить на склад сырья";
            case PUT_TO_STORAGE -> " | ЛКМ: положить на склад сырья предприятия";
            case FEED -> " | ЛКМ: накормить из своего инвентаря";
            case OPEN_MANAGEMENT -> " | ЛКМ: открыть управление жителем";
            case NONE -> "";
        };
    }

    private void icon(int slot, ItemStack stack, String title) {
        if (slot < 0 || slot >= 27) return;
        ItemStack shown = stack.copy();
        shown.setHoverName(Component.literal(KingdomResidentNeedsView.tooltip(title)));
        display.setItem(slot, shown);
    }

    private void icon(int slot, Item item, String title) {
        icon(slot, new ItemStack(item), title);
    }

    private void redraw() {
        display.clearContent();
        KingdomNpcData.Worker w = worker();
        if (w == null) {
            broadcastChanges();
            return;
        }
        List<KingdomNpcRequest> requests = KingdomNpcRequests.of(viewer.serverLevel(), npc(), w);
        icon(4, Items.PLAYER_HEAD, "Житель №" + w.id + " | " + KingdomProfessionRegistry.title(w.job)
                + " | требований: " + requests.size());
        int slot = FIRST;
        for (KingdomNpcRequest request : requests) {
            if (slot > LAST) break;
            icon(slot, request.item().isEmpty() ? new ItemStack(marker(request)) : request.item(),
                    request.title() + " | " + request.detail() + hint(request));
            slot++;
        }
        icon(MANAGEMENT, Items.COMMAND_BLOCK, "УПРАВЛЕНИЕ ЖИТЕЛЕМ: договор, работа, склады и приказы");
        icon(CLOSE, Items.BARRIER, "ЗАКРЫТЬ");
        broadcastChanges();
    }

    @Override
    public void clicked(int slotId, int button, ClickType type, Player player) {
        // Never let players take the icons: every action is validated on the server.
        if (viewer.level().isClientSide || player != viewer) return;
        if (slotId < 0 || slotId >= 27 || type != ClickType.PICKUP) return;
        KingdomNpcData.Worker w = worker();
        if (w == null || !nearby(w)) {
            viewer.closeContainer();
            return;
        }
        if (slotId == CLOSE) {
            viewer.closeContainer();
            return;
        }
        if (slotId == MANAGEMENT) {
            KingdomNpcMod.openNpcManagement(viewer, npcId);
            return;
        }
        if (slotId < FIRST || slotId > LAST) return;
        List<KingdomNpcRequest> requests = KingdomNpcRequests.of(viewer.serverLevel(), npc(), w);
        int index = slotId - FIRST;
        if (index >= requests.size()) {
            redraw();
            return;
        }
        KingdomNpcRequest request = requests.get(index);
        if (!controls(w)) {
            info("Помочь работнику может только его работодатель.");
            redraw();
            return;
        }
        apply(request, w, button);
        redraw();
    }

    /** Closes one requirement. */
    private void apply(KingdomNpcRequest request, KingdomNpcData.Worker w, int button) {
        switch (request.action()) {
            case OPEN_MANAGEMENT -> KingdomNpcMod.openNpcManagement(viewer, npcId);
            case FEED -> feed(w);
            case GIVE_ITEM -> {
                if (button == 1) putToStorage(w, request);
                else give(w, request);
            }
            case PUT_TO_STORAGE -> putToStorage(w, request);
            case NONE -> info(request.detail());
        }
    }

    /** Gives the tool of the work straight into the hands of the resident. */
    private void give(KingdomNpcData.Worker w, KingdomNpcRequest request) {
        ItemStack tool = take(matching(w, request));
        if (tool.isEmpty()) {
            info("В инвентаре нет нужного инструмента.");
            return;
        }
        if (!w.fieldTool.isEmpty()) NpcFieldWork.put(w, w.fieldTool);
        w.fieldTool = KingdomResidentInventory.markEnterpriseTool(tool);
        KingdomNpcData.get(viewer.getServer()).setDirty();
        info("Работник получил: " + tool.getHoverName().getString());
    }

    /** Puts the tool of the work into the storage of the enterprise. */
    private void putToStorage(KingdomNpcData.Worker w, KingdomNpcRequest request) {
        var raw = KingdomWorkerWarehouse.raw(viewer.serverLevel(), w);
        if (!raw.ok()) {
            info(KingdomWorkerWarehouse.message(raw.problem()));
            return;
        }
        ItemStack item = take(matching(w, request));
        if (item.isEmpty()) {
            info("В инвентаре нет нужного предмета.");
            return;
        }
        int inserted = KingdomContainerAccess.insert(raw.container(), item);
        if (inserted <= 0) {
            giveBack(item);
            info("Склад сырья не принял предмет.");
            return;
        }
        raw.container().setChanged();
        info("На складе сырья: " + item.getHoverName().getString() + " x" + inserted);
    }

    /** Feeds the resident with the real food of TFC. */
    private void feed(KingdomNpcData.Worker w) {
        Villager resident = npc();
        if (resident == null) {
            info("Житель не загружен.");
            return;
        }
        ItemStack food = take(stack -> KingdomNpcNutrition.inspect(stack) != null);
        if (food.isEmpty()) {
            info("В инвентаре нет настоящей еды TFC.");
            return;
        }
        if (!KingdomNpcNutrition.eatPhysical(resident, w, food)) {
            giveBack(food);
            info("Житель не смог съесть этот предмет.");
            return;
        }
        KingdomNpcData.get(viewer.getServer()).setDirty();
        info("Житель накормлен: " + food.getHoverName().getString());
    }

    /** The item that closes the requirement of this resident. */
    private static Predicate<ItemStack> matching(KingdomNpcData.Worker w, KingdomNpcRequest request) {
        if (request.kind() != KingdomNpcRequest.Kind.TOOL) return stack -> false;
        String job = w.job == null ? "" : w.job;
        if ("lumberjack".equals(job)) return KingdomTfcForestry::usableAxe;
        if ("miner".equals(job))
            return stack -> KingdomMineTools.matches(stack, KingdomMineTools.Tool.PICKAXE)
                    || KingdomMineTools.matches(stack, KingdomMineTools.Tool.SHOVEL);
        return KingdomResidentInventory::isTool;
    }

    /** Takes one item of the kind that matches out of the inventory of the owner. */
    private ItemStack take(Predicate<ItemStack> match) {
        Inventory inventory = viewer.getInventory();
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            ItemStack stack = inventory.getItem(slot);
            if (stack.isEmpty() || !match.test(stack)) continue;
            ItemStack one = stack.copy();
            one.setCount(1);
            stack.shrink(1);
            inventory.setChanged();
            return one;
        }
        return ItemStack.EMPTY;
    }

    /** Returns an item to the owner when the resident could not take it. */
    private void giveBack(ItemStack item) {
        if (item == null || item.isEmpty()) return;
        Inventory inventory = viewer.getInventory();
        ItemStack copy = item.copy();
        // The inventory of the player takes the stack only when it has room
        // for it; the rest falls on the ground and never disappears.
        if (!inventory.add(copy)) {
            if (!copy.isEmpty()) viewer.drop(copy, false);
        }
        inventory.setChanged();
    }
}
