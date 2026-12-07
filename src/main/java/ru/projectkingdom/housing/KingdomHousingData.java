package ru.projectkingdom.housing;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

/**
 * Persistent registry of the houses of the kingdom.
 *
 * <p>A house keeps its identity, the owner, the settlement it belongs to, the
 * number of places, the rent terms, the beds and the household chest. The
 * block entity mirrors the same values, this record is the durable truth that
 * survives a restart even when the chunk of the house is not loaded.
 */
public final class KingdomHousingData extends SavedData {
    public static final String STORAGE = "kingdom_housing_v1";
    public static final int MAX_CAPACITY = 6;
    public static final long DAY = 24L * 60L * 60L * 1000L;

    /** A resident of a house: the identity, the occupied place and the paid term. */
    public record Resident(UUID id, int slot, long paidUntil) {}

    /** One house of the kingdom. */
    public record Home(UUID id, String dimension, BlockPos pos, UUID owner, String townId,
                       int capacity, List<Resident> residents, long priceCopper, int days,
                       List<BlockPos> beds, BlockPos chest, long expiresAt) {
        public Home {
            residents = java.util.Collections.unmodifiableList(new ArrayList<>(residents));
            beds = java.util.Collections.unmodifiableList(new ArrayList<>(beds));
            if (capacity < 1) capacity = 1;
            if (capacity > MAX_CAPACITY) capacity = MAX_CAPACITY;
            if (days != 1 && days != 7 && days != 30) days = 7;
            if (priceCopper < 0) priceCopper = 0;
            if (priceCopper > 1_000_000L) priceCopper = 1_000_000L;
        }

        public Resident resident(UUID who) {
            for (var resident : residents) if (resident.id().equals(who)) return resident;
            return null;
        }

        public Resident residentBySlot(int slot) {
            for (var resident : residents) if (resident.slot() == slot) return resident;
            return null;
        }

        public Home withResident(Resident resident) {
            List<Resident> next = new ArrayList<>(residents);
            next.removeIf(existing -> existing.id().equals(resident.id()) || existing.slot() == resident.slot());
            next.add(resident);
            return new Home(id, dimension, pos, owner, townId, capacity, next, priceCopper, days,
                    beds, chest, expiresAt);
        }

        public Home withoutResident(UUID who) {
            List<Resident> next = new ArrayList<>(residents);
            next.removeIf(existing -> existing.id().equals(who));
            return new Home(id, dimension, pos, owner, townId, capacity, next, priceCopper, days,
                    beds, chest, expiresAt);
        }

        public Home withCapacity(int value) {
            return new Home(id, dimension, pos, owner, townId, value, residents, priceCopper, days,
                    beds, chest, expiresAt);
        }

        public Home withPrice(long value) {
            return new Home(id, dimension, pos, owner, townId, capacity, residents, value, days,
                    beds, chest, expiresAt);
        }

        public Home withDays(int value) {
            return new Home(id, dimension, pos, owner, townId, capacity, residents, priceCopper, value,
                    beds, chest, expiresAt);
        }

        public Home withBeds(List<BlockPos> value) {
            return new Home(id, dimension, pos, owner, townId, capacity, residents, priceCopper, days,
                    value, chest, expiresAt);
        }

        public Home withBed(int slot, BlockPos bed) {
            List<BlockPos> next = new ArrayList<>(beds);
            while (next.size() <= slot) next.add(null);
            next.set(slot, bed);
            return withBeds(next);
        }

        public Home withChest(BlockPos value) {
            return new Home(id, dimension, pos, owner, townId, capacity, residents, priceCopper, days,
                    beds, value, expiresAt);
        }

        public Home withExpiry(long value) {
            return new Home(id, dimension, pos, owner, townId, capacity, residents, priceCopper, days,
                    beds, chest, value);
        }
    }

    private final Map<UUID, Home> homes = new LinkedHashMap<>();

    public static KingdomHousingData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(
                KingdomHousingData::load, KingdomHousingData::new, STORAGE);
    }

    public Collection<Home> homes() { return List.copyOf(homes.values()); }

    public Home home(UUID id) { return id == null ? null : homes.get(id); }

    public Home at(String dimension, BlockPos pos) {
        for (var home : homes.values())
            if (home.dimension().equals(dimension) && home.pos().equals(pos)) return home;
        return null;
    }

    /** The houses of one settlement, the places of a town. */
    public List<Home> ofTown(String townId) {
        List<Home> result = new ArrayList<>();
        if (townId == null) return result;
        for (var home : homes.values()) if (townId.equals(home.townId())) result.add(home);
        return result;
    }

    public Home put(Home home) {
        if (home == null) return null;
        homes.put(home.id(), home);
        setDirty();
        return home;
    }

    public boolean remove(UUID id) {
        if (id == null || !homes.containsKey(id)) return false;
        homes.remove(id);
        setDirty();
        return true;
    }

    public static KingdomHousingData load(CompoundTag root) {
        var data = new KingdomHousingData();
        for (var raw : root.getList("Homes", Tag.TAG_COMPOUND)) {
            var tag = (CompoundTag) raw;
            if (!tag.hasUUID("Id") || !tag.hasUUID("Owner")) continue;
            try {
                var id = tag.getUUID("Id");
                var beds = new ArrayList<BlockPos>();
                var bedTags = tag.getList("Beds", Tag.TAG_COMPOUND);
                for (int i = 0; i < bedTags.size(); i++) {
                    var bed = bedTags.getCompound(i);
                    beds.add(bed.contains("Pos", Tag.TAG_LONG) ? BlockPos.of(bed.getLong("Pos")) : null);
                }
                var residents = new ArrayList<Resident>();
                for (var rawResident : tag.getList("Residents", Tag.TAG_COMPOUND)) {
                    var resident = (CompoundTag) rawResident;
                    if (!resident.hasUUID("Id")) continue;
                    residents.add(new Resident(resident.getUUID("Id"), resident.getInt("Slot"),
                            resident.getLong("PaidUntil")));
                }
                var home = new Home(id, tag.getString("Dimension"),
                        BlockPos.of(tag.getLong("Pos")), tag.getUUID("Owner"), tag.getString("Town"),
                        tag.getInt("Capacity"), residents, tag.getLong("Price"), tag.getInt("Days"),
                        beds, tag.contains("Chest", Tag.TAG_LONG) ? BlockPos.of(tag.getLong("Chest")) : null,
                        tag.getLong("Expires"));
                data.homes.put(home.id(), home);
            } catch (IllegalArgumentException ignored) {
                // A malformed house is skipped, never invented.
            }
        }
        return data;
    }

    @Override public CompoundTag save(CompoundTag root) {
        var list = new ListTag();
        for (var home : homes.values()) {
            var tag = new CompoundTag();
            tag.putUUID("Id", home.id());
            tag.putString("Dimension", home.dimension());
            tag.putLong("Pos", home.pos().asLong());
            tag.putUUID("Owner", home.owner());
            tag.putString("Town", home.townId());
            tag.putInt("Capacity", home.capacity());
            tag.putLong("Price", home.priceCopper());
            tag.putInt("Days", home.days());
            tag.putLong("Expires", home.expiresAt());
            if (home.chest() != null) tag.putLong("Chest", home.chest().asLong());
            var bedTags = new ListTag();
            for (var bed : home.beds()) {
                var bedTag = new CompoundTag();
                if (bed != null) bedTag.putLong("Pos", bed.asLong());
                bedTags.add(bedTag);
            }
            tag.put("Beds", bedTags);
            var residentTags = new ListTag();
            for (var resident : home.residents()) {
                var residentTag = new CompoundTag();
                residentTag.putUUID("Id", resident.id());
                residentTag.putInt("Slot", resident.slot());
                residentTag.putLong("PaidUntil", resident.paidUntil());
                residentTags.add(residentTag);
            }
            tag.put("Residents", residentTags);
            list.add(tag);
        }
        root.put("Homes", list);
        return root;
    }
}
