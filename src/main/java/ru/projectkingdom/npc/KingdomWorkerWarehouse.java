package ru.projectkingdom.npc;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.ItemStack;
import ru.projectkingdom.enterprise.EnterpriseBindingRole;

/**
 * The one warehouse of every profession.
 *
 * <p>The storage of an enterprise is its own binding: every hired worker of
 * that enterprise uses the same real chest. A worker that has no binding of
 * its own keeps the personal coordinates of the old builds as a fallback.
 *
 * <p>The access to a storage is repaired on the first use: a chest that stands
 * on the land of the employer and belongs to no other enterprise is registered
 * for that employer. A chest of somebody else is never taken.
 *
 * <p>Every stop of the work has its own reason, so the worker reports the real
 * cause instead of one vague message.
 */
public final class KingdomWorkerWarehouse {
    private KingdomWorkerWarehouse() {}

    /** The real reason why a worker cannot continue. */
    public enum Problem {
        NONE, NOT_ASSIGNED, NOT_LOADED, NO_ACCESS, NO_MATERIALS, NO_ROOM, NO_PATH, UNSUPPORTED
    }

    /** One resolved storage of a worker. */
    public record Slot(Problem problem, Container container, BlockPos pos) {
        public boolean ok() { return problem == Problem.NONE; }
        public BlockPos pos() { return pos; }
    }

    /** The Russian message of a reason: the worker never hides the cause. */
    public static String message(Problem problem) {
        return switch (problem) {
            case NONE -> "";
            case NOT_ASSIGNED -> "Склад предприятия не назначен";
            case NOT_LOADED -> "Склад предприятия не загружен";
            case NO_ACCESS -> "Нет прав доступа к складу предприятия";
            case NO_MATERIALS -> "На складе нет нужных материалов";
            case NO_ROOM -> "На складе продукции нет свободного места";
            case NO_PATH -> "Нет пути к складу предприятия";
            case UNSUPPORTED -> "Склад недоступен или несовместим";
        };
    }

    /** The storage of the enterprise, or the personal one of the old builds. */
    public static BlockPos position(ServerLevel level, KingdomNpcData.Worker worker,
                                    EnterpriseBindingRole role) {
        if (level == null || worker == null) return null;
        UUID enterprise = enterprise(worker);
        if (enterprise != null) {
            var binding = KingdomEnterpriseData.get(level.getServer()).storageBinding(enterprise, role);
            // The binding of the enterprise is the only storage of its workers.
            if (binding != null && binding.dimension().equals(level.dimension().location().toString()))
                return binding.pos();
        }
        if (role == EnterpriseBindingRole.RAW_STORAGE) {
            if (!worker.hasSource) return null;
            return new BlockPos(worker.sourceX, worker.sourceY, worker.sourceZ);
        }
        if (!worker.hasDestination) return null;
        return new BlockPos(worker.destX, worker.destY, worker.destZ);
    }

    /**
     * The owner of the land where the enterprise of the worker stands.
     * The employer owns the enterprise; an independent farmer owns his farm.
     */
    public static UUID owner(ServerLevel level, KingdomNpcData.Worker worker) {
        if (worker == null) return null;
        if (worker.employer != null) return worker.employer;
        return KingdomNpcFarmOwner.workOwner(level, worker);
    }

    /** The enterprise of the worker, when the worker really belongs to one. */
    public static UUID enterprise(KingdomNpcData.Worker worker) {
        if (worker == null || worker.workplaceId == null || worker.workplaceId.isBlank()) return null;
        try { return UUID.fromString(worker.workplaceId.trim()); }
        catch (IllegalArgumentException invalid) { return null; }
    }

    /** The raw storage of the worker: the materials of the enterprise. */
    public static Slot raw(ServerLevel level, KingdomNpcData.Worker worker) {
        return resolve(level, worker, EnterpriseBindingRole.RAW_STORAGE, "raw");
    }

    /** The finished storage of the worker: the products of the enterprise. */
    public static Slot finished(ServerLevel level, KingdomNpcData.Worker worker) {
        return resolve(level, worker, EnterpriseBindingRole.FINISHED_STORAGE, "finished");
    }

    /**
     * Resolves one storage and the reason of a possible refusal.
     * The access of the worker is repaired here, so an enterprise that was set
     * up before the storage roles existed works again without a manual bind.
     */
    public static Slot resolve(ServerLevel level, KingdomNpcData.Worker worker,
                                EnterpriseBindingRole binding, String role) {
        if (level == null || worker == null) return new Slot(Problem.NOT_ASSIGNED, null, null);
        UUID owner = owner(level, worker);
        if (owner == null) return new Slot(Problem.NOT_ASSIGNED, null, null);
        BlockPos pos = position(level, worker, binding);
        if (pos == null) return new Slot(Problem.NOT_ASSIGNED, null, null);
        if (!level.hasChunkAt(pos)) return new Slot(Problem.NOT_LOADED, null, pos);
        Container container = KingdomContainerAccess.resolve(level, pos);
        if (container == null) return new Slot(Problem.UNSUPPORTED, null, pos);
        var land = KingdomTerritories.get(level.getServer());
        if (!land.ensure(level, pos, owner, role)
                || !land.usable(level, pos, owner, role))
            return new Slot(Problem.NO_ACCESS, null, pos);
        return new Slot(Problem.NONE, container, pos);
    }

    /** How many items of one kind really lie in a storage. */
    public static int count(Container container, ItemStack sample) {
        if (container == null || sample == null || sample.isEmpty()) return 0;
        int total = 0;
        for (int slot = 0; slot < container.getContainerSize(); slot++) {
            ItemStack stack = container.getItem(slot);
            if (!stack.isEmpty() && ItemStack.isSameItemSameTags(stack, sample)) total += stack.getCount();
        }
        return total;
    }

    /** Whether the storage can take one more stack of this kind. */
    public static boolean hasRoom(Container container, ItemStack sample) {
        if (container == null || sample == null || sample.isEmpty()) return false;
        if (container instanceof KingdomContainerAccess.BulkContainer) return true;
        for (int slot = 0; slot < container.getContainerSize(); slot++) {
            if (!container.canPlaceItem(slot, sample)) continue;
            ItemStack current = container.getItem(slot);
            if (current.isEmpty()) return true;
            if (ItemStack.isSameItemSameTags(current, sample)
                    && current.getCount() + sample.getCount()
                        <= Math.min(current.getMaxStackSize(), container.getMaxStackSize())) return true;
        }
        return false;
    }

    /** Whether the worker stands close enough to handle the storage. */
    public static boolean inReach(Villager npc, BlockPos pos) {
        if (npc == null || pos == null) return false;
        return npc.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5) <= 6.25;
    }

    /** Whether a physical path to the storage exists right now. */
    public static boolean reachable(Villager npc, BlockPos pos) {
        if (npc == null || pos == null) return false;
        if (inReach(npc, pos)) return true;
        // The storage itself is not a walkable cell: the approach decides.
        for (BlockPos candidate : approach(npc, pos)) {
            var path = npc.getNavigation().createPath(candidate, 0);
            if (path != null && path.canReach()) return true;
        }
        return false;
    }

    /** The cells a resident may stand on to handle the storage. */
    static java.util.List<BlockPos> approach(Villager npc, BlockPos pos) {
        var cells = new java.util.ArrayList<BlockPos>();
        for (var side : net.minecraft.core.Direction.Plane.HORIZONTAL)
            cells.add(pos.relative(side));
        cells.sort(java.util.Comparator.comparingDouble(at ->
            npc.distanceToSqr(at.getX() + .5, at.getY(), at.getZ() + .5)));
        return cells;
    }
}
