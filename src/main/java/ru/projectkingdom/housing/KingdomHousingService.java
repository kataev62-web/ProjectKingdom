package ru.projectkingdom.housing;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.ItemStack;
import ru.projectkingdom.npc.KingdomNpcData;
import ru.projectkingdom.npc.KingdomPhysicalCash;
import ru.projectkingdom.npc.KingdomResidentHome;
import ru.projectkingdom.npc.KingdomResidentHomeStorage;
import ru.projectkingdom.npc.KingdomResidentInventory;

/**
 * The residential service of the kingdom.
 *
 * <p>A place in a house is a real place: a bed of the house, a personal chest
 * of the resident and a paid rent term. Nothing is invented: the bed is a
 * real bed block, the chest is a real chest block and the rent is a transfer
 * of real coins from the belongings of the resident into the chest of the
 * house.
 *
 * <p>The second occupant of the same place is impossible, a move carries the
 * belongings of the resident and the common chest of the house is never the
 * personal chest of a resident.
 */
public final class KingdomHousingService {
    public static final long DEFAULT_PRICE_COPPER = 20L;
    public static final int DEFAULT_DAYS = 7;
    public static final int DEFAULT_CAPACITY = 1;
    public static final int MAX_CAPACITY = KingdomHousingData.MAX_CAPACITY;
    /** The search radius of a personal chest around the bed of a resident. */
    public static final int CHEST_SEARCH_RADIUS = 4;
    /** The search radius of the beds and of the common chest of a house. */
    public static final int HOUSE_SCAN_RADIUS = 5;
    /** A millisecond day, the same measure as the rental contracts. */
    public static final long DAY = KingdomHousingData.DAY;

    /** The result of a housing action with a message for the owner. */
    public record Outcome(boolean ok, String message) {
        public static Outcome ok(String message) { return new Outcome(true, message); }
        public static Outcome fail(String message) { return new Outcome(false, message); }
    }

    private KingdomHousingService() {}

    // --- pure rules, testable without a running server --------------------

    /** The number of places of a house that are still free. */
    public static int freeSlots(KingdomHousingData.Home home) {
        if (home == null) return 0;
        int free = 0;
        for (int slot = 0; slot < home.capacity(); slot++) {
            if (home.residentBySlot(slot) != null) continue;
            if (home.beds().size() <= slot || home.beds().get(slot) == null) continue;
            free++;
        }
        return free;
    }

    /** Whether a resident may take the given place of a house. */
    public static boolean canOccupy(KingdomHousingData.Home home, UUID resident, int slot) {
        if (home == null || resident == null) return false;
        if (slot < 0 || slot >= home.capacity()) return false;
        if (home.beds().size() <= slot || home.beds().get(slot) == null) return false;
        var existing = home.resident(resident);
        if (existing != null) return existing.slot() == slot;
        return home.residentBySlot(slot) == null;
    }

    /** The end of a paid term of the given number of days. */
    public static long rentExpiry(long now, int days) {
        return now + (long) days * DAY;
    }

    /** The number of days of a term that the kingdom allows. */
    public static boolean validDays(int days) {
        return days == 1 || days == 7 || days == 30;
    }

    /** The rent of a house that the kingdom allows. */
    public static boolean validPrice(long price) {
        return price >= 0 && price <= 1_000_000L;
    }

    /**
     * Whether the coins of a resident can pay the rent of a house.
     *
     * <p>Nothing is minted: the resident owns at least the exact price. An
     * unreadable purse (a negative value) never pays.
     */
    public static boolean canPayRent(long owned, long price) {
        if (price <= 0) return true;
        if (owned < 0) return false;
        return owned >= price;
    }

    // --- the beds and the common chest of a house -------------------------

    /**
     * The real beds of a house.
     *
     * <p>Only a bed block of the world is a bed, the places are sorted by the
     * distance to the house and the number of places of a house is limited.
     */
    public static List<BlockPos> discoverBeds(ServerLevel level, BlockPos pos) {
        List<BlockPos> beds = new ArrayList<>();
        if (level == null || pos == null) return beds;
        for (int dx = -HOUSE_SCAN_RADIUS; dx <= HOUSE_SCAN_RADIUS; dx++)
            for (int dz = -HOUSE_SCAN_RADIUS; dz <= HOUSE_SCAN_RADIUS; dz++)
                for (int dy = -2; dy <= 2; dy++) {
                    var candidate = pos.offset(dx, dy, dz);
                    if (!level.hasChunkAt(candidate)) continue;
                    if (!ru.projectkingdom.settlement.KingdomTavernImmigration
                            .isSleepingPlace(level.getBlockState(candidate))) continue;
                    beds.add(candidate.immutable());
                }
        beds.sort((a, b) -> Double.compare(a.distSqr(pos), b.distSqr(pos)));
        return beds.size() > MAX_CAPACITY ? new ArrayList<>(beds.subList(0, MAX_CAPACITY)) : beds;
    }

    /** The common chest of a house: a real single chest that is nobody's property. */
    public static BlockPos discoverChest(ServerLevel level, BlockPos pos, BlockPos excluded) {
        if (level == null || pos == null) return null;
        var storage = KingdomResidentHomeStorage.get(level.getServer());
        for (int radius = 1; radius <= HOUSE_SCAN_RADIUS; radius++)
            for (int dx = -radius; dx <= radius; dx++)
                for (int dz = -radius; dz <= radius; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != radius) continue;
                    for (int dy = -2; dy <= 2; dy++) {
                        var candidate = pos.offset(dx, dy, dz).immutable();
                        if (excluded != null && excluded.equals(candidate)) continue;
                        if (KingdomResidentHomeStorage.chest(level, candidate) == null) continue;
                        if (isTakenChest(storage, candidate, null)) continue;
                        return candidate;
                    }
                }
        return null;
    }

    /**
     * The record of a house is refreshed with the real world around it.
     *
     * <p>The beds of a house never change their place once they are found,
     * a broken bed is refused at the moment of the settlement.
     */
    public static KingdomHousingData.Home refresh(MinecraftServer server, ServerLevel level,
                                                   KingdomHousingData.Home home) {
        if (server == null || home == null) return home;
        var updated = home;
        if (staleBeds(level, home)) updated = updated.withBeds(discoverBeds(level, home.pos()));
        var chest = home.chest();
        if (chest == null || level == null || KingdomResidentHomeStorage.chest(level, chest) == null)
            updated = updated.withChest(discoverChest(level, home.pos(), null));
        if (!updated.equals(home)) apply(server, level, updated);
        return updated;
    }

    /**
     * Whether the saved beds of a house must be looked up again.
     *
     * <p>A bed that was broken or moved is not a bed any more: the house looks
     * for its beds again, otherwise the settlement of a resident would fail
     * forever on a bed that no longer exists.
     */
    public static boolean staleBeds(ServerLevel level, KingdomHousingData.Home home) {
        if (home == null) return false;
        if (home.beds().isEmpty()) return true;
        if (level == null) return false;
        for (var bed : home.beds()) {
            if (bed == null) return true;
            if (!level.hasChunkAt(bed)) continue;
            if (!ru.projectkingdom.settlement.KingdomTavernImmigration.isSleepingPlace(level.getBlockState(bed)))
                return true;
        }
        return false;
    }

    /** Writes the record of a house into the durable data and into the block. */
    public static void apply(MinecraftServer server, ServerLevel level, KingdomHousingData.Home home) {
        if (server == null || home == null) return;
        KingdomHousingData.get(server).put(home);
        if (level != null && level.hasChunkAt(home.pos())) {
            var entity = level.getBlockEntity(home.pos());
            if (entity instanceof KingdomHousingBlockEntity house) house.apply(home);
        }
    }

    // --- the search of a place --------------------------------------------

    /**
     * A free place of a house of the settlement of the resident.
     *
     * <p>The house of the family is the first choice: a family lives together
     * when the capacity of the house allows it. A house of another settlement
     * is never used.
     */
    public static KingdomHousingData.Home findPlace(MinecraftServer server, String dimension,
                                                     String townId, String family, UUID resident) {
        if (server == null || dimension == null || resident == null) return null;
        if (townId == null || townId.isEmpty()) return null;
        var data = KingdomHousingData.get(server);
        KingdomHousingData.Home familyHome = null;
        KingdomHousingData.Home townHome = null;
        for (var home : data.homes()) {
            if (!home.dimension().equals(dimension)) continue;
            if (!townId.equals(townOf(server, home))) continue;
            if (home.resident(resident) != null) continue;
            if (freeSlots(home) <= 0) continue;
            if (freeSlotOf(home, resident) < 0) continue;
            if (family != null && !family.isEmpty() && hostsFamily(server, home, family)) {
                if (familyHome == null) familyHome = home;
            } else if (townHome == null) townHome = home;
        }
        return familyHome != null ? familyHome : townHome;
    }

    /**
     * The settlement of a house.
     *
     * <p>A house registers the settlement it was built in. A house that stands
     * outside the borders of a settlement still belongs to the settlement of
     * its own position: it must not stay invisible for the residents.
     */
    public static String townOf(MinecraftServer server, KingdomHousingData.Home home) {
        if (home == null) return null;
        if (home.townId() != null && !home.townId().isEmpty()) return home.townId();
        var level = levelOf(server, home.dimension());
        if (level == null) return null;
        var town = ru.projectkingdom.npc.KingdomCivicsData.get(server).townAt(level, home.pos());
        return town == null ? null : town.id().toString();
    }

    /** The level of a dimension of the server, or null. */
    public static ServerLevel levelOf(MinecraftServer server, String dimension) {
        if (server == null || dimension == null) return null;
        var key = net.minecraft.resources.ResourceKey.create(
                net.minecraft.core.registries.Registries.DIMENSION,
                new net.minecraft.resources.ResourceLocation(dimension));
        return server.getLevel(key);
    }

    /** Whether a house of the kingdom already hosts a member of the family. */
    public static boolean hostsFamily(MinecraftServer server, KingdomHousingData.Home home,
                                      String family) {
        if (server == null || home == null || family == null || family.isEmpty()) return false;
        if (home.capacity() <= 1) return false;
        for (var resident : home.residents()) {
            var worker = workerById(server, resident.id());
            if (worker != null && family.equals(worker.familyName)) return true;
        }
        return false;
    }

    /** The record of a resident of the kingdom. */
    public static KingdomNpcData.Worker workerById(MinecraftServer server, UUID id) {
        if (server == null || id == null) return null;
        for (var worker : KingdomNpcData.get(server).all())
            if (id.equals(worker.entityId)) return worker;
        return null;
    }

    /** The first free place of a house, or -1. */
    public static int freeSlotOf(KingdomHousingData.Home home, UUID resident) {
        if (home == null) return -1;
        for (int slot = 0; slot < home.capacity(); slot++)
            if (canOccupy(home, resident, slot)) return slot;
        return -1;
    }

    // --- the settlement of a resident --------------------------------------

    /**
     * Settles a resident in a house: a free place, a real bed, a personal
     * chest and a paid rent with real coins.
     */
    public static Outcome settle(MinecraftServer server, ServerLevel level,
                                  KingdomHousingData.Home home, int slot,
                                  Villager resident, KingdomNpcData.Worker worker) {
        if (home == null) return Outcome.fail("Дом не найден.");
        if (resident == null || worker == null) return Outcome.fail("Житель не найден.");
        String dimension = level.dimension().location().toString();
        if (!home.dimension().equals(dimension))
            return Outcome.fail("Дом находится в другом измерении.");
        home = refresh(server, level, home);
        if (!canOccupy(home, worker.entityId, slot))
            return Outcome.fail("Место уже занято или в доме нет кровати.");
        BlockPos bed = home.beds().get(slot);
        if (bed == null || !level.hasChunkAt(bed)) return Outcome.fail("Кровать не загружена.");

        // The previous place of the resident survives a refused settlement: a
        // resident of the tavern keeps his bunk and stops repeating the same
        // line of the chat.
        var previous = KingdomResidentHome.Previous.of(worker, resident);

        var bedResult = KingdomResidentHome.assignBed(level, resident, worker, bed);
        if (!bedResult.assigned()) return Outcome.fail(bedResult.message());

        // A real bed is enough for a home of a resident: the personal chest is
        // bound when a free chest stands near the bed. The common chest of the
        // house and the chest of an enterprise are never the chest of a
        // resident, their place near the bed does not stop the settlement.
        var chest = findPersonalChest(level, home, bed, worker.entityId);
        var storage = KingdomResidentHomeStorage.get(server);
        var previousBinding = storage.binding(worker.entityId);
        if (chest != null && !storage.bindHousing(worker.entityId, worker.employer, dimension, bed, chest))
            chest = null; // the chest near the bed belongs to another resident already

        long now = System.currentTimeMillis();
        var paid = payRent(server, level, home, resident, worker, now);
        if (!paid.ok()) {
            storage.unbind(worker.entityId);
            KingdomResidentHome.restore(worker, resident, previous);
            return paid;
        }

        long expiry = rentExpiry(now, home.days());
        var updated = home.withResident(new KingdomHousingData.Resident(worker.entityId, slot, expiry))
                .withExpiry(expiry);
        apply(server, level, updated);
        // A move frees the place of the resident in his former house and
        // carries his belongings to the new personal chest: nothing is lost.
        releaseFormerHome(server, level, worker, home);
        if (chest != null && previousBinding != null && !previousBinding.chest().equals(chest))
            moveGoods(level, previousBinding.chest(), chest);
        KingdomNpcData.get(server).setDirty();
        return Outcome.ok("Житель поселился: место " + (slot + 1) + ", аренда оплачена ("
                + home.priceCopper() + " мед. за " + home.days() + " дн.)."
                + (chest == null ? " Личного сундука рядом с кроватью нет." : ""));
    }

    /**
     * The place of the resident in his former house is free again.
     *
     * <p>The bed of the former house returns to the house: the capacity of a
     * house is never lost by a move. A null current house releases the place of
     * the resident in every house of the kingdom.
     */
    public static void releaseFormerHome(MinecraftServer server, ServerLevel level,
                                         KingdomNpcData.Worker worker, KingdomHousingData.Home current) {
        if (server == null || worker == null) return;
        for (var home : KingdomHousingData.get(server).homes()) {
            if (current != null && home.id().equals(current.id())) continue;
            if (home.resident(worker.entityId) == null) continue;
            apply(server, level, home.withoutResident(worker.entityId));
        }
    }

    /**
     * The belongings of a resident move to his new personal chest.
     *
     * <p>Nothing is lost: a chest that is full keeps the rest of the goods.
     */
    static void moveGoods(ServerLevel level, BlockPos from, BlockPos to) {
        if (level == null || from == null || to == null || from.equals(to)) return;
        var source = KingdomResidentHomeStorage.chest(level, from);
        var target = KingdomResidentHomeStorage.chest(level, to);
        if (source == null || target == null || source == target) return;
        for (int slot = 0; slot < source.getContainerSize(); slot++) {
            var stack = source.getItem(slot);
            if (stack.isEmpty()) continue;
            boolean moved = false;
            for (int targetSlot = 0; targetSlot < target.getContainerSize(); targetSlot++) {
                if (!target.getItem(targetSlot).isEmpty()) continue;
                target.setItem(targetSlot, stack.copy());
                source.removeItem(slot, stack.getCount());
                moved = true;
                break;
            }
            if (!moved) break;
        }
        source.setChanged();
        target.setChanged();
    }

    /**
     * The rent of a house with real coins of the resident.
     *
     * <p>The coins leave the belongings of the resident and arrive in the
     * chest of the house. Nothing is minted: an exact amount of existing coins
     * must be present.
     */
    public static Outcome payRent(MinecraftServer server, ServerLevel level,
                                  KingdomHousingData.Home home, Villager resident,
                                  KingdomNpcData.Worker worker, long now) {
        if (home == null || worker == null) return Outcome.fail("Дом не найден.");
        long price = home.priceCopper();
        if (price <= 0) return Outcome.ok("Аренда бесплатна.");
        var target = KingdomResidentHomeStorage.chest(level, home.chest());
        if (target == null) return Outcome.fail("У дома нет общего сундука для аренды.");

        // The coins of the resident: the personal inventory first, the wage
        // purse of the resident second.
        var personal = resident == null ? null : KingdomResidentInventory.personal(resident);
        if (personal != null && personal != target
                && canPayRent(KingdomPhysicalCash.value(personal), price)
                && KingdomPhysicalCash.move(personal, target, price)) {
            KingdomResidentInventory.syncToWorker(worker, personal);
            KingdomNpcData.get(server).setDirty();
            return Outcome.ok("Аренда оплачена: " + price + " мед.");
        }
        var purse = wagePurse(worker);
        if (purse != null && canPayRent(KingdomPhysicalCash.value(purse), price)
                && KingdomPhysicalCash.move(purse, target, price)) {
            worker.wagePurse.clear();
            for (int slot = 0; slot < purse.getContainerSize(); slot++) {
                var stack = purse.getItem(slot);
                if (!stack.isEmpty()) worker.wagePurse.add(stack.copy());
            }
            KingdomNpcData.get(server).setDirty();
            return Outcome.ok("Аренда оплачена: " + price + " мед.");
        }
        return Outcome.fail("У жителя нет точной суммы монет для аренды (" + price + " мед.).");
    }

    /** The real coins of the wage purse of a resident, as a real container. */
    private static SimpleContainer wagePurse(KingdomNpcData.Worker worker) {
        var purse = new SimpleContainer(Math.max(36, worker.wagePurse.size()));
        int slot = 0;
        for (var stack : worker.wagePurse) {
            if (stack == null || stack.isEmpty()) continue;
            if (slot >= purse.getContainerSize()) break;
            purse.setItem(slot++, stack.copy());
        }
        return purse;
    }

    /**
     * A free personal chest near the bed of a resident.
     *
     * <p>The common chest of the house is never used as the personal chest of
     * a resident and a chest of another resident is never taken twice.
     */
    public static BlockPos findPersonalChest(ServerLevel level, KingdomHousingData.Home home,
                                              BlockPos bed, UUID resident) {
        if (level == null || bed == null) return null;
        var storage = KingdomResidentHomeStorage.get(level.getServer());
        for (int radius = 1; radius <= CHEST_SEARCH_RADIUS; radius++)
            for (int dx = -radius; dx <= radius; dx++)
                for (int dy = -1; dy <= 1; dy++)
                    for (int dz = -radius; dz <= radius; dz++) {
                        if (Math.max(Math.abs(dx), Math.abs(dz)) != radius) continue;
                        var pos = bed.offset(dx, dy, dz).immutable();
                        if (home != null && home.chest() != null && home.chest().equals(pos)) continue;
                        if (KingdomResidentHomeStorage.chest(level, pos) == null) continue;
                        if (isTakenChest(storage, pos, resident)) continue;
                        return pos;
                    }
        return null;
    }

    /** Whether a chest is already the personal chest of another resident. */
    public static boolean isTakenChest(KingdomResidentHomeStorage storage, BlockPos chest, UUID resident) {
        if (storage == null || chest == null) return false;
        for (var binding : storage.bindings()) {
            if (resident != null && binding.resident().equals(resident)) continue;
            if (binding.chest().equals(chest)) return true;
        }
        return false;
    }

    // --- the release of a place -------------------------------------------

    /**
     * A resident leaves the house: the place is free, the personal chest of
     * the resident is released and the belongings stay in the chest.
     */
    public static Outcome release(MinecraftServer server, ServerLevel level,
                                  KingdomHousingData.Home home, Villager resident,
                                  KingdomNpcData.Worker worker) {
        if (home == null || worker == null) return Outcome.fail("Дом не найден.");
        if (home.resident(worker.entityId) == null)
            return Outcome.fail("Житель не живёт в этом доме.");
        var storage = KingdomResidentHomeStorage.get(server);
        storage.unbind(worker.entityId);
        KingdomResidentHome.forgetBed(worker, resident);
        apply(server, level, home.withoutResident(worker.entityId));
        KingdomNpcData.get(server).setDirty();
        return Outcome.ok("Житель выехал, место освобождено.");
    }

    // --- the move of a resident -------------------------------------------

    /**
     * A resident moves into another house and takes the belongings along.
     *
     * <p>The new place is settled with a real bed, a new personal chest and
     * a new paid term. The items of the old personal chest are moved into the
     * new one; an item that does not fit stays in the old chest.
     */
    public static Outcome move(MinecraftServer server, ServerLevel level,
                               KingdomHousingData.Home from, KingdomHousingData.Home to,
                               Villager resident, KingdomNpcData.Worker worker) {
        if (from == null || to == null || worker == null) return Outcome.fail("Дом не найден.");
        int slot = freeSlotOf(to, worker.entityId);
        if (slot < 0) return Outcome.fail("В новом доме нет свободных мест с кроватью.");
        var storage = KingdomResidentHomeStorage.get(server);
        var previous = storage.binding(worker.entityId);

        var settled = settle(server, level, to, slot, resident, worker);
        if (!settled.ok()) return settled;

        if (previous != null) {
            var oldChest = KingdomResidentHomeStorage.chest(level, previous.chest());
            var current = storage.binding(worker.entityId);
            var newChest = current == null ? null
                    : KingdomResidentHomeStorage.chest(level, current.chest());
            if (oldChest != null && newChest != null && oldChest != newChest)
                transferItems(oldChest, newChest);
        }
        apply(server, level, from.withoutResident(worker.entityId));
        KingdomNpcData.get(server).setDirty();
        return Outcome.ok("Житель переехал, вещи перенесены.");
    }

    /** Moves the items of a chest into another chest, an item that does not fit stays. */
    public static int transferItems(Container from, Container to) {
        if (from == null || to == null) return 0;
        int moved = 0;
        for (int slot = 0; slot < from.getContainerSize(); slot++) {
            var stack = from.getItem(slot);
            if (stack.isEmpty()) continue;
            var copy = stack.copy();
            int before = copy.getCount();
            KingdomResidentInventory.insert(to, copy);
            int inserted = before - copy.getCount();
            if (inserted <= 0) continue;
            moved += inserted;
            var left = stack.copy();
            left.setCount(stack.getCount() - inserted);
            if (left.isEmpty()) from.removeItem(slot, inserted);
            else from.setItem(slot, left);
        }
        if (moved > 0) from.setChanged();
        return moved;
    }
}
