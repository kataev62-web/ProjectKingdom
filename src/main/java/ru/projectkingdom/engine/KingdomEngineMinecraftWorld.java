package ru.projectkingdom.engine;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.ItemStack;
import ru.projectkingdom.engine.proto.AssignWorkPlan;
import ru.projectkingdom.enterprise.EnterpriseBindingRole;
import ru.projectkingdom.npc.KingdomCurrency;
import ru.projectkingdom.npc.KingdomEnterpriseData;
import ru.projectkingdom.npc.KingdomEnterprisePayrollData;
import ru.projectkingdom.npc.KingdomNpcData;
import ru.projectkingdom.npc.KingdomPhysicalCash;
import ru.projectkingdom.npc.KingdomResidentInventory;
import ru.projectkingdom.npc.KingdomTerritories;

/**
 * The physical world seen by the Kingdom Engine.
 *
 * <p>Every method performs a real operation in the Minecraft world or refuses it. The engine can
 * therefore never obtain resources, coins or work that does not exist.</p>
 */
public final class KingdomEngineMinecraftWorld implements KingdomEngineWorld {

    private static final char SEPARATOR = '|';

    private final MinecraftServer server;

    public KingdomEngineMinecraftWorld(MinecraftServer server) {
        this.server = server;
    }

    @Override
    public boolean residentExists(String npcId) {
        return worker(npcId) != null;
    }

    @Override
    public boolean residentAlive(String npcId) {
        KingdomNpcData.Worker worker = worker(npcId);
        if (worker == null) {
            return false;
        }
        Entity entity = entity(worker.entityId);
        return entity instanceof Villager villager && villager.isAlive() && !villager.isRemoved();
    }

    @Override
    public String residentName(String npcId) {
        KingdomNpcData.Worker worker = worker(npcId);
        return worker == null ? "" : worker.name;
    }

    @Override
    public boolean residentHasTool(String npcId, String toolId) {
        if (toolId == null || toolId.isEmpty()) {
            return true;
        }
        KingdomNpcData.Worker worker = worker(npcId);
        if (worker == null) {
            return false;
        }
        Entity entity = entity(worker.entityId);
        if (!(entity instanceof Villager resident)) {
            return false;
        }
        Container personal = KingdomResidentInventory.personal(resident);
        if (personal == null) {
            return false;
        }
        for (int slot = 0; slot < personal.getContainerSize(); slot++) {
            ItemStack stack = personal.getItem(slot);
            if (stack.isEmpty()) {
                continue;
            }
            String id = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
            if (id.equals(toolId) || id.startsWith(toolId + "_")) {
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean assignWork(String npcId, String enterpriseId, String workplaceId, String kind, String taskId) {
        KingdomNpcData.Worker worker = worker(npcId);
        if (worker == null) {
            return false;
        }
        Entity entity = entity(worker.entityId);
        if (!(entity instanceof Villager resident) || !resident.isAlive()) {
            return false;
        }
        if (worker.order != null && worker.order.equals("work") && !workplaceId.isEmpty()
                && workplaceId.equals(worker.workplaceId)) {
            // The resident already works on this workplace.
            return true;
        }
        worker.order = "work";
        worker.autonomousIntent = "ON_DUTY";
        if (!workplaceId.isEmpty()) {
            worker.workplaceId = workplaceId;
        }
        if (!enterpriseId.isEmpty()) {
            worker.employer = parseUuid(enterpriseId);
        }
        if (kind != null && !kind.isEmpty()) {
            worker.smithRecipeId = "";
        }
        worker.hasWorkstation = true;
        worker.workX = (int) Math.floor(resident.getX());
        worker.workY = (int) Math.floor(resident.getY());
        worker.workZ = (int) Math.floor(resident.getZ());
        KingdomNpcData.get(server).setDirty();
        return true;
    }

    @Override
    public Map<String, Integer> deliverGoods(String carrierId, String fromStorage, String toStorage,
                                              Map<String, Integer> items) {
        Map<String, Integer> missing = new LinkedHashMap<>(items);
        KingdomNpcData.Worker worker = worker(carrierId);
        Entity entity = worker == null ? null : entity(worker.entityId);
        if (!(entity instanceof Villager resident) || !resident.isAlive()) {
            return missing;
        }
        Storage source = storage(fromStorage);
        Storage target = storage(toStorage);
        if (source == null || target == null) {
            return missing;
        }
        // The carrier works in one dimension: the goods of another dimension are
        // not his business.
        String dimension = source.level().dimension().location().toString();
        if (!dimension.equals(target.level().dimension().location().toString())
                || !dimension.equals(worker.dimension)) {
            return missing;
        }
        // The carrier must be employed: the enterprise owns the storages and the
        // route between them.
        if (worker.employer == null) {
            return missing;
        }
        KingdomTerritories access = KingdomTerritories.get(server);
        if (!access.usable(source.level(), source.pos(), worker.employer, "raw")
                || !access.usable(target.level(), target.pos(), worker.employer, "finished")) {
            return missing;
        }
        // The goods must really lie in the source storage.
        Map<String, Integer> available = new LinkedHashMap<>();
        for (Map.Entry<String, Integer> entry : items.entrySet()) {
            if (entry.getValue() <= 0) {
                missing.remove(entry.getKey());
                continue;
            }
            available.put(entry.getKey(), count(source.container(), entry.getKey()));
        }
        boolean something = false;
        for (Map.Entry<String, Integer> entry : available.entrySet()) {
            if (entry.getValue() <= 0) {
                continue;
            }
            something = true;
            missing.remove(entry.getKey());
        }
        if (!something) {
            return missing;
        }
        // The carrier brings the goods himself: the mod binds the real route and
        // the resident walks to the source, takes the goods and walks to the
        // destination. Nothing is moved between the storages by the engine.
        worker.hasSource = true;
        worker.sourceX = source.pos().getX();
        worker.sourceY = source.pos().getY();
        worker.sourceZ = source.pos().getZ();
        worker.hasDestination = true;
        worker.destX = target.pos().getX();
        worker.destY = target.pos().getY();
        worker.destZ = target.pos().getZ();
        worker.order = "haul";
        KingdomNpcData.get(server).setDirty();
        BlockPos pickup = source.pos();
        if (source.level().hasChunkAt(pickup) && resident.level() == source.level()
                && resident.distanceToSqr(pickup.getX() + 0.5, pickup.getY() + 0.5, pickup.getZ() + 0.5) > 6.25
                && resident.getNavigation().isDone()) {
            resident.getNavigation().moveTo(pickup.getX() + 0.5, pickup.getY(), pickup.getZ() + 0.5, 0.8);
        }
        return missing;
    }

    /** Counts the items of a resource that lie in a container. */
    private static int count(Container container, String resource) {
        int amount = 0;
        for (int slot = 0; slot < container.getContainerSize(); slot++) {
            ItemStack stack = container.getItem(slot);
            if (stack.isEmpty()) {
                continue;
            }
            if (BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().equals(resource)) {
                amount += stack.getCount();
            }
        }
        return amount;
    }

    @Override
    public long cashDeskValue(String enterpriseId) {
        Container till = cashDesk(enterpriseId);
        if (till == null) {
            return 0L;
        }
        return Math.max(0L, KingdomPhysicalCash.value(till));
    }

    @Override
    public boolean wageBookedByMod(String npcId) {
        KingdomNpcData.Worker worker = worker(npcId);
        if (worker == null || worker.employer == null) {
            return false;
        }
        // The ledger of the mod owns the wage of the resident: the engine must
        // not pay it a second time.
        for (KingdomEnterprisePayrollData.Employment contract
                : KingdomEnterprisePayrollData.get(server).all()) {
            if (contract.active() && contract.worker().equals(worker.entityId) && contract.owed() > 0L) {
                return true;
            }
        }
        return false;
    }

    @Override
    public long payResident(String npcId, String enterpriseId, long copper) {
        if (copper <= 0L) {
            return 0L;
        }
        Container till = cashDesk(enterpriseId);
        KingdomNpcData.Worker worker = worker(npcId);
        if (till == null || worker == null) {
            return 0L;
        }
        Entity entity = entity(worker.entityId);
        if (!(entity instanceof Villager resident)) {
            return 0L;
        }
        Container personal = KingdomResidentInventory.personal(resident);
        if (personal == null) {
            return 0L;
        }
        long remaining = copper;
        long paid = 0L;
        for (int slot = 0; slot < till.getContainerSize() && remaining > 0; slot++) {
            ItemStack stack = till.getItem(slot);
            if (stack.isEmpty()) {
                continue;
            }
            long value = KingdomCurrency.value(stack.copyWithCount(1));
            if (value <= 0L) {
                continue;
            }
            while (stack.getCount() > 0 && remaining > 0) {
                ItemStack coin = stack.copyWithCount(1);
                if (!KingdomResidentInventory.insert(personal, coin)) {
                    break;
                }
                stack.shrink(1);
                remaining -= value;
                paid += value;
            }
            till.setItem(slot, stack);
        }
        till.setChanged();
        return paid;
    }

    @Override
    public long nowMillis() {
        return System.currentTimeMillis();
    }

    private int insert(Container target, ItemStack stack) {
        if (stack.isEmpty()) {
            return 0;
        }
        int inserted = 0;
        for (int slot = 0; slot < target.getContainerSize() && inserted < stack.getCount(); slot++) {
            ItemStack existing = target.getItem(slot);
            if (!existing.isEmpty() && ItemStack.isSameItemSameTags(existing, stack)) {
                int space = existing.getMaxStackSize() - existing.getCount();
                if (space > 0) {
                    int moved = Math.min(space, stack.getCount() - inserted);
                    existing.grow(moved);
                    target.setItem(slot, existing);
                    inserted += moved;
                }
            }
        }
        for (int slot = 0; slot < target.getContainerSize() && inserted < stack.getCount(); slot++) {
            if (!target.getItem(slot).isEmpty()) {
                continue;
            }
            int moved = Math.min(stack.getCount() - inserted, stack.getMaxStackSize());
            target.setItem(slot, stack.copyWithCount(moved));
            inserted += moved;
        }
        return inserted;
    }

    private Container cashDesk(String enterpriseId) {
        UUID id = parseUuid(enterpriseId);
        if (id == null) {
            return null;
        }
        KingdomEnterpriseData data = KingdomEnterpriseData.get(server);
        KingdomEnterpriseData.StorageBinding binding = data.storageBinding(id, EnterpriseBindingRole.CASHBOX);
        if (binding == null) {
            return null;
        }
        ServerLevel level = level(binding.dimension());
        if (level == null) {
            return null;
        }
        if (level.getBlockEntity(binding.pos()) instanceof Container container) {
            return container;
        }
        return null;
    }

    /** A real container of the world together with its place. */
    private record Storage(Container container, BlockPos pos, ServerLevel level) {
    }

    /** Resolves the storage of an identifier of the engine. */
    private Storage storage(String storageId) {
        String[] parts = storageId.split("\\" + SEPARATOR);
        if (parts.length < 7) {
            return null;
        }
        String dimension = parts[3];
        ServerLevel level = level(dimension);
        if (level == null) {
            return null;
        }
        BlockPos pos = new BlockPos(
                Integer.parseInt(parts[4]),
                Integer.parseInt(parts[5]),
                Integer.parseInt(parts[6]));
        if (!level.isLoaded(pos)) {
            return null;
        }
        if (level.getBlockEntity(pos) instanceof Container container) {
            return new Storage(container, pos, level);
        }
        return null;
    }

    private KingdomNpcData.Worker worker(String npcId) {
        if (npcId == null || npcId.isEmpty()) {
            return null;
        }
        try {
            int id = Integer.parseInt(npcId);
            return KingdomNpcData.get(server).workers.get(id);
        } catch (NumberFormatException error) {
            return null;
        }
    }

    private Entity entity(UUID id) {
        if (id == null) {
            return null;
        }
        for (ServerLevel level : server.getAllLevels()) {
            Entity entity = level.getEntity(id);
            if (entity != null) {
                return entity;
            }
        }
        return null;
    }

    private ServerLevel level(String dimension) {
        for (ServerLevel level : server.getAllLevels()) {
            if (level.dimension().location().toString().equals(dimension)) {
                return level;
            }
        }
        return null;
    }

    private static UUID parseUuid(String value) {
        if (value == null || value.isEmpty()) {
            return null;
        }
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException error) {
            return null;
        }
    }

    /** Builds the identifier of a raw storage container. */
    public static String rawStorageId(String enterpriseId, String dimension, BlockPos pos) {
        List<String> parts = new ArrayList<>();
        parts.add("enterprise");
        parts.add(enterpriseId);
        parts.add("raw");
        parts.add(dimension);
        parts.add(String.valueOf(pos.getX()));
        parts.add(String.valueOf(pos.getY()));
        parts.add(String.valueOf(pos.getZ()));
        return String.join(String.valueOf(SEPARATOR), parts);
    }
}
