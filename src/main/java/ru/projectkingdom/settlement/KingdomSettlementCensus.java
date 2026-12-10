package ru.projectkingdom.settlement;

import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import ru.projectkingdom.housing.KingdomHousingData;
import ru.projectkingdom.npc.KingdomCivicsData;
import ru.projectkingdom.npc.KingdomNpcData;
import ru.projectkingdom.npc.KingdomResidentSafety;

/**
 * The census of a settlement: one number for the Kingdom, for MCA and for the engine.
 *
 * <p>The population of a settlement is the number of its residents that live in
 * it: a resident with a real home inside the settlement and a real body in the
 * world. A villager that only passes through the settlement is registered in
 * the registry of the Kingdom and can be hired, but he does not enlarge the
 * population of the settlement: the capacity of a settlement is a real number
 * of real beds, and the population can never be larger than the capacity.
 *
 * <p>The capacity is counted from the real beds: the beds of the houses of the
 * settlement and the bunks of its taverns. Nothing is counted twice and nothing
 * is counted that does not exist.
 */
public final class KingdomSettlementCensus {
    private KingdomSettlementCensus() {}

    /** The census of one settlement. */
    public record Census(UUID townId, String name, int population, int capacity,
                          int housed, int freePlaces, int tavernBeds, int tavernOccupied) {
        public Census {
            name = name == null ? "" : name;
            population = Math.max(0, population);
            capacity = Math.max(0, capacity);
            housed = Math.max(0, Math.min(housed, population));
            freePlaces = Math.max(0, freePlaces);
            tavernBeds = Math.max(0, tavernBeds);
            tavernOccupied = Math.max(0, Math.min(tavernOccupied, tavernBeds));
        }
    }

    /** The census of a settlement of the Kingdom. */
    public static Census of(MinecraftServer server, UUID townId) {
        if (server == null || townId == null) return new Census(null, "", 0, 0, 0, 0, 0, 0);
        var civics = KingdomCivicsData.get(server);
        var town = civics.townById(townId);
        String name = town == null ? "" : town.name();
        var residents = residents(server, townId);
        int population = residents.size();
        int capacity = capacity(server, townId);
        int housed = Math.min(population, capacity);
        int tavernBeds = KingdomTavernImmigration.tavernCapacity(server, townId);
        int tavernOccupied = KingdomTavernImmigration.tavernOccupants(server, townId);
        return new Census(townId, name, population, capacity, housed,
                Math.max(0, capacity - population), tavernBeds, tavernOccupied);
    }

    /**
     * The residents of a settlement that live in it.
     *
     * <p>A resident with a real home inside the settlement and a real body in
     * the world. A villager that only passes through the settlement is
     * registered in the registry of the Kingdom, but he does not live there.
     */
    public static java.util.Map<UUID, String> residents(MinecraftServer server, UUID townId) {
        if (server == null || townId == null) return new java.util.LinkedHashMap<>();
        return residents(KingdomNpcData.get(server).all(), townId,
                worker -> KingdomResidentSafety.countsAsPresent(server, worker));
    }

    /**
     * The residents of a settlement that live in it.
     *
     * <p>A resident with a real home inside the settlement and a real body in
     * the world. A villager that only passes through the settlement is
     * registered in the registry of the Kingdom, but he does not live there.
     */
    public static java.util.Map<UUID, String> residents(
            java.util.Collection<KingdomNpcData.Worker> workers, UUID townId,
            java.util.function.Predicate<KingdomNpcData.Worker> present) {
        java.util.Map<UUID, String> result = new java.util.LinkedHashMap<>();
        if (workers == null || townId == null) return result;
        for (var worker : workers) {
            if (worker == null || worker.entityId == null) continue;
            if (!townId.toString().equals(worker.settlement)) continue;
            // A resident without a home does not live in the settlement yet.
            if (!worker.hasHome) continue;
            if (present != null && !present.test(worker)) continue;
            result.put(worker.entityId, worker.name == null || worker.name.isBlank()
                    ? "Житель" : worker.name);
        }
        return result;
    }

    /** The number of residents of a settlement. */
    public static int population(MinecraftServer server, UUID townId) {
        return of(server, townId).population();
    }

    /** The number of free beds of a settlement. */
    public static int freePlaces(MinecraftServer server, UUID townId) {
        return of(server, townId).freePlaces();
    }

    /**
     * The real capacity of a settlement: its real beds.
     *
     * <p>A bed of the settlement is counted once: a bed of a house of the
     * Kingdom, a bunk of a tavern of the Kingdom, or the bed of a resident
     * that lives in a house of MCA. The last one is a real bed of the
     * settlement as well: a resident that lives there occupies a real place,
     * and the population of a settlement can never be larger than its number
     * of real beds.
     */
    public static int capacity(MinecraftServer server, UUID townId) {
        if (server == null || townId == null) return 0;
        java.util.Set<Long> beds = new java.util.HashSet<>();
        for (var home : KingdomHousingData.get(server).ofTown(townId.toString()))
            for (var bed : home.beds())
                beds.add(net.minecraft.core.BlockPos.asLong(bed.getX(), bed.getY(), bed.getZ()));
        for (var bed : KingdomTavernImmigration.tavernBeds(server, townId))
            beds.add(net.minecraft.core.BlockPos.asLong(bed.getX(), bed.getY(), bed.getZ()));
        // The bed of a resident that the Kingdom does not manage itself: the
        // bed of his house of MCA is a real bed of the settlement.
        for (var worker : KingdomNpcData.get(server).all()) {
            if (worker == null || !worker.hasHome) continue;
            if (!townId.toString().equals(worker.settlement)) continue;
            beds.add(net.minecraft.core.BlockPos.asLong(worker.homeX, worker.homeY, worker.homeZ));
        }
        return beds.size();
    }
}
