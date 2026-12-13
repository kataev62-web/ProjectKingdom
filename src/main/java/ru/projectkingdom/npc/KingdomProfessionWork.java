package ru.projectkingdom.npc;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.AxeItem;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.SwordItem;
import ru.projectkingdom.enterprise.EnterpriseKind;

/**
 * Dispatcher of the professions of the third stage of Kingdom NPC.
 *
 * <p>Every executor works only with real world objects: real chests, real
 * devices, real animals and real coins. Nothing here invents goods, money,
 * food or experience, and no executor may run outside the contract of the
 * real employer.
 */
public final class KingdomProfessionWork {
    private KingdomProfessionWork() {}

    /** Routes the resident to the executor of its own profession. */
    public static boolean tick(ServerLevel level, Villager npc, KingdomNpcData.Worker w) {
        if (level == null || npc == null || w == null) return false;
        return switch (w.job == null ? "" : w.job) {
            case "hunter" -> KingdomHunterWork.tick(level, npc, w);
            case "fisher" -> KingdomFisherWork.tick(level, npc, w);
            case "charcoal_burner" -> KingdomCharcoalBurnerWork.tick(level, npc, w);
            case "smelter" -> KingdomSmelterWork.tick(level, npc, w);
            case "merchant" -> KingdomMerchantWork.tick(level, npc, w);
            case "warehouse" -> KingdomWarehouseWork.tick(level, npc, w);
            case "innkeeper" -> KingdomInnkeeperWork.tick(level, npc, w);
            case "guard" -> KingdomGuardWork.tick(level, npc, w);
            case "medic" -> KingdomMedicWork.tick(level, npc, w);
            case "priest" -> KingdomPriestWork.tick(level, npc, w);
            default -> false;
        };
    }

    /**
     * A real contract of the real employer, the real shift authority and the
     * real work window. A profession without a live contract never acts.
     *
     * @param kind the enterprise kind the profession belongs to, or null when
     *             the profession serves any kind of the employer.
     */
    static boolean engaged(ServerLevel level, KingdomNpcData.Worker w, EnterpriseKind kind) {
        if (level == null || w == null || w.employer == null || w.contractPaused) return false;
        if (w.ageYears < 18) return false;
        if (!w.dimension.equals(level.dimension().location().toString())) return false;
        if (!KingdomNpcDuty.autonomousOrder(w.order)) return false;
        if (!"CONTINUE_ASSIGNED_JOB".equals(w.autonomousIntent)) return false;
        if (!NpcLife.ableToWork(w.ageYears, w.hunger, w.energy, w.contractPaused)) return false;
        UUID company;
        try { company = UUID.fromString(w.workplaceId); }
        catch (IllegalArgumentException ex) { return false; }
        var firms = KingdomEnterpriseData.get(level.getServer());
        var firm = firms.find(company);
        if (firm == null || !firm.owner().equals(w.employer)) return false;
        if (kind != null && firms.kind(company) != kind) return false;
        var binding = firms.core(company);
        if (binding == null || !binding.active()) return false;
        var contract = KingdomEnterprisePayrollData.get(level.getServer()).contract(company, w.entityId);
        return contract != null && contract.active();
    }

    /** The enterprise of the resident, null when it is not bound. */
    static UUID enterprise(KingdomNpcData.Worker w) {
        if (w == null) return null;
        try { return UUID.fromString(w.workplaceId); }
        catch (IllegalArgumentException ex) { return null; }
    }

    /** The real raw warehouse of the worker, null when it is not bound or not usable. */
    static Container source(ServerLevel level, KingdomNpcData.Worker w) {
        return chest(level, w, w.hasSource, w.sourceX, w.sourceY, w.sourceZ, "raw");
    }

    /** The real finished warehouse of the worker, null when it is not bound or not usable. */
    static Container destination(ServerLevel level, KingdomNpcData.Worker w) {
        return chest(level, w, w.hasDestination, w.destX, w.destY, w.destZ, "finished");
    }

    private static Container chest(ServerLevel level, KingdomNpcData.Worker w, boolean bound,
                                  int x, int y, int z, String role) {
        if (!bound || w == null || w.employer == null) return null;
        BlockPos pos = new BlockPos(x, y, z);
        if (!level.hasChunkAt(pos)) return null;
        if (!KingdomTerritories.get(level.getServer()).usable(level, pos, w.employer, role)) return null;
        if (!(level.getBlockEntity(pos) instanceof Container container)) return null;
        return container;
    }

    /**
     * Puts the real carried goods into the real finished warehouse.
     *
     * <p>Only the goods of the enterprise reach the storage of the employer:
     * the personal belongings of the resident — his food, his drink, his
     * money, his weapons, his clothes and his own tools — stay with him, and
     * so do the things that MCA gave to his villager.
     *
     * @param keep the items that stay in the bag of the resident, may be null.
     * @return true when at least one real item changed its place.
     */
    static boolean deliver(ServerLevel level, Villager npc, KingdomNpcData.Worker w,
                           Container finished, java.util.function.Predicate<ItemStack> keep) {
        if (finished == null || w == null) return false;
        boolean moved = deliverTo(finished, w, keep);
        if (moved) {
            finished.setChanged();
            KingdomNpcData.get(level.getServer()).setDirty();
        }
        return moved;
    }

    /**
     * The real goods of the enterprise really move into the real storage.
     *
     * <p>Only the goods that the enterprise itself handed over move: the
     * personal belongings of the resident and the things that MCA gave to his
     * villager stay in his bag.
     *
     * @return true when at least one real item changed its place.
     */
    static boolean deliverTo(Container finished, KingdomNpcData.Worker w,
                              java.util.function.Predicate<ItemStack> keep) {
        if (finished == null || w == null || w.fieldInventory.isEmpty()) return false;
        List<KingdomNpcCargo> cargo = cargo(w);
        if (cargo.isEmpty()) return false;
        boolean moved = false;
        for (int index = 0; index < w.fieldInventory.size(); ) {
            ItemStack stack = w.fieldInventory.get(index);
            if (stack == null || stack.isEmpty()) { index++; continue; }
            // The private life of the resident is never the cargo of the
            // enterprise, so it never reaches the storage of the employer.
            if (keep != null && keep.test(stack)) { index++; continue; }
            int allowed = cargoAmount(cargo, stack);
            if (allowed <= 0) { index++; continue; }
            ItemStack part = stack.copyWithCount(Math.min(allowed, stack.getCount()));
            int inserted = KingdomResidentInventory.insertCount(finished, part);
            if (inserted <= 0) { index++; continue; }
            consumeCargo(cargo, stack, inserted);
            stack.shrink(inserted);
            moved = true;
            if (stack.isEmpty()) w.fieldInventory.remove(index); else index++;
        }
        return moved;
    }

    /** The tools of the resident are not goods of the enterprise. */
    static boolean tool(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        return stack.getItem() instanceof SwordItem || stack.getItem() instanceof AxeItem
                || stack.getItem() instanceof BowItem || stack.getItem() instanceof CrossbowItem;
    }

    /**
     * The goods of the enterprise that the resident really carries.
     *
     * <p>The working view of a resident holds his own belongings and the goods
     * of his employer at the same time: MCA gives its villagers ladders,
     * planks and seeds of their own. Only the goods that the enterprise
     * itself handed over are the cargo of the enterprise, and only they reach
     * the storage of the employer.
     *
     * <p>The record lives in the save file of the resident: the restart of the
     * server neither loses the goods of the enterprise nor turns them into the
     * belongings of the resident.</p>
     */

    /**
     * Marks the goods of the enterprise that the resident carries in his bag.
     *
     * <p>The personal belongings of the resident are never cargo: they stay
     * with him and they never reach the storage of an employer.
     */
    public static void markCargo(KingdomNpcData.Worker w, ItemStack stack) {
        if (w == null || stack == null || stack.isEmpty()) return;
        markCargo(w, KingdomResidentInventory.itemId(stack), stack.getCount());
    }

    /**
     * Marks the goods of the enterprise that the resident carries in his bag.
     *
     * <p>The good is named by its real identifier: nothing is created and the
     * count is the count of the goods that really left the enterprise.
     */
    public static void markCargo(KingdomNpcData.Worker w, String itemId, int count) {
        if (w == null || itemId == null || itemId.isBlank() || count <= 0) return;
        w.enterpriseCargo.add(new KingdomNpcCargo(itemId, count));
    }

    /**
     * The goods of the enterprise that the resident really handed over.
     * The ledger never grows: a delivered good is no longer carried.
     */
    public static void consumeCargo(KingdomNpcData.Worker w, ItemStack stack, int count) {
        if (w == null || stack == null || stack.isEmpty() || count <= 0) return;
        consumeCargo(w, KingdomResidentInventory.itemId(stack), count);
    }

    /** The goods of the enterprise that the resident really handed over. */
    public static void consumeCargo(KingdomNpcData.Worker w, String itemId, int count) {
        if (w == null || itemId == null || itemId.isBlank() || count <= 0) return;
        int left = count;
        for (int i = 0; i < w.enterpriseCargo.size() && left > 0; i++) {
            KingdomNpcCargo held = w.enterpriseCargo.get(i);
            if (held == null || !held.itemId().equals(itemId)) continue;
            int take = Math.min(left, held.count());
            left -= take;
            if (held.count() - take <= 0) w.enterpriseCargo.remove(i--);
            else w.enterpriseCargo.set(i, new KingdomNpcCargo(itemId, held.count() - take));
        }
    }

    /** Forgets the goods of the enterprise of the resident. */
    public static void clearCargo(KingdomNpcData.Worker w) {
        if (w == null) return;
        w.enterpriseCargo.clear();
    }

    /** The goods of the enterprise that the resident still carries. */
    static List<KingdomNpcCargo> cargo(KingdomNpcData.Worker w) {
        if (w == null) return List.of();
        return w.enterpriseCargo;
    }

    /**
     * Whether the enterprise of the resident really owns this item in his bag.
     *
     * <p>The belongings that MCA gave to the villager are not the goods of the
     * enterprise: they stay with the resident and they never reach the storage
     * of his employer.
     */
    public static boolean isCargo(KingdomNpcData.Worker w, ItemStack stack) {
        if (w == null || stack == null || stack.isEmpty()) return false;
        if (KingdomResidentInventory.isPersonalBelonging(stack)) return false;
        return cargoAmount(cargo(w), stack) > 0;
    }
    /** The amount of one item that the enterprise of the resident really owns. */
    private static int cargoAmount(List<KingdomNpcCargo> cargo, ItemStack stack) {
        String id = KingdomResidentInventory.itemId(stack);
        int total = 0;
        for (KingdomNpcCargo held : cargo) {
            if (held == null) continue;
            if (!held.itemId().equals(id)) continue;
            total += held.count();
        }
        return total;
    }

    /** The goods of the enterprise that really left the bag of the resident. */
    private static void consumeCargo(List<KingdomNpcCargo> cargo, ItemStack stack, int amount) {
        String id = KingdomResidentInventory.itemId(stack);
        int left = amount;
        for (int index = 0; index < cargo.size() && left > 0; index++) {
            KingdomNpcCargo held = cargo.get(index);
            if (held == null) continue;
            if (!held.itemId().equals(id)) continue;
            int take = Math.min(left, held.count());
            if (held.count() - take <= 0) cargo.remove(index--);
            else cargo.set(index, new KingdomNpcCargo(held.itemId(), held.count() - take));
            left -= take;
        }
    }

    /**
     * Whether the bag of the resident carries the goods of his enterprise.
     *
     * <p>The tools of the resident stay with him and never block his work,
     * and a bag that holds only a bow or a sword is not a cargo.
     */
    static boolean hasDeliverable(KingdomNpcData.Worker w) {
        if (w == null) return false;
        List<KingdomNpcCargo> cargo = cargo(w);
        if (cargo.isEmpty()) return false;
        for (KingdomNpcCargo held : cargo) {
            if (held == null) continue;
            for (ItemStack stack : w.fieldInventory) {
                if (stack == null || stack.isEmpty()) continue;
                if (!held.itemId().equals(KingdomResidentInventory.itemId(stack))) continue;
                return true;
            }
        }
        return false;
    }
    /**
     * A real place next to the target where the resident can stand.
     *
     * <p>The core of an enterprise, the market and the chests are solid
     * blocks: a resident must not be sent into the middle of them, because
     * the pathfinder of the world cannot reach such a point and the
     * professional would stand still forever.
     */
    static BlockPos approach(ServerLevel level, BlockPos target) {
        if (level == null || target == null) return target;
        if (standable(level, target)) return target;
        for (net.minecraft.core.Direction direction
                : net.minecraft.core.Direction.Plane.HORIZONTAL) {
            BlockPos side = target.relative(direction);
            if (standable(level, side)) return side;
        }
        return target;
    }

    /** Whether the resident can really stand on this place. */
    private static boolean standable(ServerLevel level, BlockPos pos) {
        if (!level.hasChunkAt(pos)) return false;
        if (!level.getBlockState(pos).getCollisionShape(level, pos).isEmpty()) return false;
        BlockPos below = pos.below();
        return !level.getBlockState(below).getCollisionShape(level, below).isEmpty();
    }

    /**
     * Borrows a real tool of the employer from the real raw warehouse.
     *
     * @return true when the resident holds the wanted tool.
     */
    static boolean borrowTool(ServerLevel level, Villager npc, KingdomNpcData.Worker w,
                              Container raw, java.util.function.Predicate<ItemStack> want) {
        if (!w.fieldTool.isEmpty() && want.test(w.fieldTool)) return true;
        if (raw == null) return false;
        for (int slot = 0; slot < raw.getContainerSize(); slot++) {
            ItemStack stock = raw.getItem(slot);
            if (stock.isEmpty() || !want.test(stock) || !raw.canTakeItem(raw, slot, stock)) continue;
            if (!w.fieldTool.isEmpty()) {
                NpcFieldWork.put(w, w.fieldTool);
                w.fieldTool = ItemStack.EMPTY;
            }
            w.fieldTool = KingdomResidentInventory.markEnterpriseTool(raw.removeItem(slot, 1));
            raw.setChanged();
            KingdomNpcData.get(level.getServer()).setDirty();
            return !w.fieldTool.isEmpty();
        }
        return false;
    }

    /** The animal that the resident is striking right now. */
    private static final java.util.Map<UUID, KingdomNpcData.Worker> CATCHES = new java.util.HashMap<>();

    /** Remembers the resident that struck the animal. */
    static void markCatch(UUID entity, KingdomNpcData.Worker w) {
        if (entity != null && w != null) CATCHES.put(entity, w);
    }

    /** Forgets the animal that was struck. */
    static void releaseCatch(UUID entity) {
        if (entity != null) CATCHES.remove(entity);
    }

    /**
     * The real native drops of the carcass move into the bag of the resident.
     *
     * <p>Called by the registered Kingdom NPC Forge listener. Nothing is
     * created here: the stacks are the ones the native loot table produced.
     */
    public static void onRealDrops(net.minecraftforge.event.entity.living.LivingDropsEvent event) {
        if (event == null || event.isCanceled()) return;
        KingdomNpcData.Worker worker = CATCHES.get(event.getEntity().getUUID());
        if (worker == null) return;
        var iterator = event.getDrops().iterator();
        while (iterator.hasNext()) {
            var entity = iterator.next();
            ItemStack stack = entity.getItem();
            if (stack.isEmpty() || !NpcFieldWork.canFit(worker, java.util.List.of(stack))) continue;
            // The real catch of the hunt is the cargo of the enterprise.
            markCargo(worker, stack);
            NpcFieldWork.put(worker, stack.copy());
            worker.fieldHarvested += stack.getCount();
            iterator.remove(); // This exact real drop moved, it was not copied.
        }
    }

    /** The damage of the resident: a real weapon raises it, bare hands do not. */
    static float damage(Villager npc) {
        Container bag = npc == null ? null : KingdomResidentInventory.personal(npc);
        if (bag != null) {
            for (int slot = 0; slot < bag.getContainerSize(); slot++) {
                ItemStack stack = bag.getItem(slot);
                if (stack.isEmpty()) continue;
                if (stack.getItem() instanceof SwordItem) return 6.0f;
                if (stack.getItem() instanceof AxeItem) return 5.0f;
            }
        }
        return 3.0f;
    }
}
