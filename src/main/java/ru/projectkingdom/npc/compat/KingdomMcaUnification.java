package ru.projectkingdom.npc.compat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import ru.projectkingdom.administration.AdministrativeKind;
import ru.projectkingdom.administration.KingdomAdministrationData;
import ru.projectkingdom.enterprise.EnterpriseKind;
import ru.projectkingdom.maritime.KingdomMaritimeData;
import ru.projectkingdom.npc.KingdomCivicsData;
import ru.projectkingdom.npc.KingdomEnterpriseData;
import ru.projectkingdom.npc.KingdomMcaAdapter;
import ru.projectkingdom.npc.KingdomNpcData;
import ru.projectkingdom.property.KingdomRentalsData;
import ru.projectkingdom.settlement.KingdomSettlementCensus;

/**
 * One settlement: the Kingdom.
 *
 * <p>The village of MCA is not a second settlement: it is the alias of the
 * legal town of the Kingdom that stands on the same ground. The Kingdom owns
 * the name, the population, the capacity and the borders of the settlement, and
 * MCA receives them: the blueprint of MCA shows the town hall, the houses, the
 * taverns, the enterprises, the banks, the markets, the warehouses, the ports
 * and the plots of the town, and the same population that the town hall shows.
 *
 * <p>The population of MCA is never counted by MCA: the registry of the Kingdom
 * is the only source of the residents. A villager of MCA that only passes
 * through the town is registered in the Kingdom, but he does not enlarge the
 * population of the settlement and he never takes a place of a real bed.
 */
public final class KingdomMcaUnification {
    private KingdomMcaUnification() {}

    /** The interval of the synchronisation, in ticks. */
    private static final int INTERVAL = 100;
    /** The numbers of the buildings of the Kingdom are negative: MCA never uses them. */
    private static final int KINGDOM_BUILDING_ID = -1;

    /** One building of the Kingdom for the blueprint of MCA. */
    public record Shape(String type, int minX, int minY, int minZ,
                         int maxX, int maxY, int maxZ) {
        /** Whether the shape is a plot of the settlement and not a building. */
        public boolean plot() { return type.startsWith("kingdom_plot_"); }
    }

    /** The synchronisation of the settlements of MCA with the towns of the Kingdom. */
    public static void tick(MinecraftServer server) {
        if (server == null) return;
        if (server.getTickCount() % INTERVAL != 0) return;
        if (!KingdomMcaAdapter.available()) return;
        try {
            if (!KingdomMcaBuildingTypes.ensure()) return;
            synchronize(server);
        } catch (RuntimeException failure) {
            LogUtils.getLogger().warn("[Kingdom] The unification with MCA failed: " + failure);
        }
    }

    /** The synchronisation of every settlement of MCA of the server. */
    public static void synchronize(MinecraftServer server) {
        if (server == null) return;
        var civics = KingdomCivicsData.get(server);
        for (ServerLevel level : server.getAllLevels()) {
            Object manager = KingdomMcaReflect.villageManager(level);
            if (manager == null) continue;
            for (Object village : KingdomMcaReflect.villages(manager)) {
                UUID town = townOf(server, civics, level, village);
                if (town == null) continue;
                apply(server, level, civics, village, town);
            }
        }
    }

    /**
     * The town of the Kingdom that a village of MCA stands on.
     *
     * <p>The residents decide: a village of MCA that holds residents of a town
     * of the Kingdom is the alias of that town. The territory of MCA is often
     * smaller than the town itself: the houses of MCA stand here and there,
     * and the village of MCA is nevertheless the same settlement.
     *
     * <p>A village of MCA that touches the ground of a town is its alias as
     * well. A village of MCA far away from every town is the business of MCA
     * alone.
     */
    public static UUID townOf(MinecraftServer server, KingdomCivicsData civics,
                              ServerLevel level, Object village) {
        if (civics == null || level == null || village == null) return null;
        UUID byResident = townOfResidents(server, village);
        if (byResident != null) return byResident;
        String dimension = level.dimension().location().toString();
        int[] box = KingdomMcaReflect.box(village);
        UUID found = null;
        for (var plot : civics.mapPlots(dimension)) {
            if (plot.town() == null) continue;
            int minX = plot.x() * 16, maxX = minX + 15;
            int minZ = plot.z() * 16, maxZ = minZ + 15;
            boolean overlaps = maxX >= box[0] && minX <= box[3] && maxZ >= box[2] && minZ <= box[5];
            if (!overlaps) continue;
            if (found == null) found = plot.town();
            else if (!found.equals(plot.town())) return null;
        }
        if (found != null) return found;
        // A village without a single plot may still stand on the ground of a
        // town: the center of the village decides.
        var center = civics.townAt(level, KingdomMcaReflect.center(village));
        return center == null ? null : center.id();
    }

    /**
     * The town of the residents of a village of MCA.
     *
     * <p>A resident of the Kingdom carries the identity of his settlement: the
     * village of MCA that holds him is the alias of that settlement. A village
     * with residents of two different towns stays the business of MCA.
     */
    private static UUID townOfResidents(MinecraftServer server, Object village) {
        if (server == null) return null;
        var registry = KingdomNpcData.get(server);
        Map<UUID, Integer> counts = new java.util.HashMap<>();
        for (var entry : KingdomMcaReflect.residentHomes(village).entrySet()) {
            var worker = registry.findByEntity(entry.getKey());
            if (worker == null || worker.settlement == null || worker.settlement.isEmpty()) continue;
            UUID town;
            try {
                town = UUID.fromString(worker.settlement);
            } catch (IllegalArgumentException notATown) {
                continue;
            }
            counts.merge(town, 1, Integer::sum);
        }
        // The town of the greater part of the residents wins: a passer-by of
        // another town never turns the village of MCA into a second settlement.
        UUID found = null;
        int best = 0;
        boolean tie = false;
        for (var entry : counts.entrySet()) {
            if (entry.getValue() > best) { best = entry.getValue(); found = entry.getKey(); tie = false; }
            else if (entry.getValue() == best) tie = true;
        }
        return tie ? null : found;
    }

    /** Writes the data of the town of the Kingdom into the village of MCA. */
    private static void apply(MinecraftServer server, ServerLevel level, KingdomCivicsData civics,
                              Object village, UUID town) {
        var record = civics.townById(town);
        if (record == null) return;
        // One settlement, one name.
        KingdomMcaReflect.setVillageName(village, record.name());
        // One settlement, one population: the census of the Kingdom.
        var residents = KingdomSettlementCensus.residents(server, town);
        var registry = KingdomNpcData.get(server);
        Map<UUID, String> names = KingdomMcaReflect.residentNames(village);
        Map<UUID, Long> homes = KingdomMcaReflect.residentHomes(village);
        // The population of MCA is the population of the Kingdom: a resident of
        // MCA that does not live in the town leaves the list of the village, and
        // a resident of the Kingdom that lives in the town enters it.
        names.keySet().removeIf(uuid -> !residents.containsKey(uuid));
        homes.keySet().removeIf(uuid -> !residents.containsKey(uuid));
        names.putAll(residents);
        for (var resident : residents.keySet()) {
            var worker = registry.findByEntity(resident);
            if (worker != null && worker.hasHome)
                homes.put(resident, BlockPos.asLong(worker.homeX, worker.homeY, worker.homeZ));
        }
        // One settlement, one capacity: the real beds of the town.
        var census = KingdomSettlementCensus.of(server, town);
        KingdomMcaReflect.setBeds(village, census.capacity());
        // One settlement, one catalogue of buildings.
        var shapes = shapes(server, level, civics, town);
        // One settlement, one territory: the ground of the town and the
        // height of its own buildings. The plots lie in the same height, so
        // the scale of the blueprint of MCA stays the scale of the town.
        int[] territory = territory(civics, level, town);
        if (territory != null) {
            int minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE;
            for (var shape : shapes)
                if (!shape.plot()) {
                    minY = Math.min(minY, shape.minY());
                    maxY = Math.max(maxY, shape.maxY());
                }
            if (minY > maxY) { minY = 0; maxY = 255; }
            else {
                minY = Math.max(0, minY - 8);
                maxY = Math.min(255, maxY + 8);
            }
            KingdomMcaReflect.setBox(village, territory[0], minY, territory[2],
                    territory[3], maxY, territory[5]);
        }
        buildings(village, shapes);
        KingdomMcaReflect.markDirty(village);
    }

    /** The territory of a town in a dimension: the chunks of its plots. */
    public static int[] territory(KingdomCivicsData civics, ServerLevel level, UUID town) {
        if (civics == null || level == null || town == null) return null;
        String dimension = level.dimension().location().toString();
        int minX = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        boolean any = false;
        for (var plot : civics.mapPlots(dimension)) {
            if (plot.town() == null || !plot.town().equals(town)) continue;
            any = true;
            minX = Math.min(minX, plot.x() * 16);
            maxX = Math.max(maxX, plot.x() * 16 + 15);
            minZ = Math.min(minZ, plot.z() * 16);
            maxZ = Math.max(maxZ, plot.z() * 16 + 15);
        }
        if (!any) return null;
        return new int[]{minX, 0, minZ, maxX, 255, maxZ};
    }

    // -------------------------------------------------------------- здания

    /** The buildings of a town of the Kingdom for the blueprint of MCA. */
    public static List<Shape> shapes(MinecraftServer server, ServerLevel level,
                                     KingdomCivicsData civics, UUID town) {
        List<Shape> shapes = new ArrayList<>();
        if (server == null || level == null || civics == null || town == null) return shapes;
        String dimension = level.dimension().location().toString();
        // The administrative buildings of the town.
        for (var core : KingdomAdministrationData.get(server).cores(town)) {
            if (!dimension.equals(core.dimension())) continue;
            BlockPos pos = BlockPos.of(core.packedPos());
            shapes.add(new Shape(administrative(core.kind()), pos.getX() - 1, pos.getY(), pos.getZ() - 1,
                    pos.getX() + 1, pos.getY(), pos.getZ() + 1));
        }
        // The enterprises of the town.
        var firms = KingdomEnterpriseData.get(server);
        for (var firm : firms.all()) {
            var binding = firms.core(firm.id());
            if (binding == null || !binding.active()) continue;
            if (!dimension.equals(binding.dimension())) continue;
            BlockPos pos = BlockPos.of(binding.packedPos());
            if (!standsInTown(civics, dimension, pos, town)) continue;
            shapes.add(new Shape(binding.kind() == EnterpriseKind.TAVERN
                    ? KingdomMcaBuildingTypes.TAVERN : KingdomMcaBuildingTypes.ENTERPRISE,
                    pos.getX() - 1, pos.getY(), pos.getZ() - 1,
                    pos.getX() + 1, pos.getY(), pos.getZ() + 1));
        }
        // The houses and the rented rooms of the town.
        var rentals = KingdomRentalsData.get(server);
        for (var building : rentals.buildings()) {
            if (!dimension.equals(building.dimension())) continue;
            var bounds = building.bounds();
            if (!standsInTown(civics, dimension,
                    new BlockPos(bounds.minX(), bounds.minY(), bounds.minZ()), town)) continue;
            boolean home = false;
            for (var room : rentals.rooms())
                if (room.buildingId().equals(building.id())
                        && room.purpose() == KingdomRentalsData.Purpose.HOME) { home = true; break; }
            shapes.add(new Shape(home ? KingdomMcaBuildingTypes.HOUSE : KingdomMcaBuildingTypes.ENTERPRISE,
                    bounds.minX(), bounds.minY(), bounds.minZ(),
                    bounds.maxX(), bounds.maxY(), bounds.maxZ()));
        }
        // The ports of the town.
        for (var entry : KingdomMaritimeData.get(server).portEntries().entrySet()) {
            var port = entry.getValue();
            if (port.town() == null || !port.town().equals(town)) continue;
            BlockPos pos = portPosition(entry.getKey());
            if (pos == null) continue;
            if (!standsInTown(civics, dimension, pos, town)) continue;
            shapes.add(new Shape(KingdomMcaBuildingTypes.PORT,
                    pos.getX() - 2, pos.getY(), pos.getZ() - 2,
                    pos.getX() + 2, pos.getY(), pos.getZ() + 2));
        }
        // The plots of the town: free, rented and public.
        for (var plot : civics.mapPlots(dimension)) {
            if (plot.town() == null || !plot.town().equals(town)) continue;
            int minX = plot.x() * 16, minZ = plot.z() * 16;
            shapes.add(new Shape(plotType(civics, dimension, plot),
                    minX, 0, minZ, minX + 15, 0, minZ + 15));
        }
        return shapes;
    }

    /** The type of an administrative building on the blueprint of MCA. */
    static String administrative(AdministrativeKind kind) {
        if (kind == null) return KingdomMcaBuildingTypes.ENTERPRISE;
        return switch (kind) {
            case TOWN_HALL -> KingdomMcaBuildingTypes.TOWN_HALL;
            case BANK, TREASURY -> KingdomMcaBuildingTypes.BANK;
            case CITY_MARKET -> KingdomMcaBuildingTypes.MARKET;
            case CENTRAL_WAREHOUSE -> KingdomMcaBuildingTypes.WAREHOUSE;
            default -> KingdomMcaBuildingTypes.ENTERPRISE;
        };
    }

    /** The type of a plot on the blueprint of MCA. */
    static String plotType(KingdomCivicsData civics, String dimension, KingdomCivicsData.Plot plot) {
        if (civics.leaseContract(dimension, plot.x(), plot.z()) != null)
            return KingdomMcaBuildingTypes.PLOT_LEASED;
        if (plot.publicUse()) return KingdomMcaBuildingTypes.PLOT_PUBLIC;
        if (plot.tenant() != null) return KingdomMcaBuildingTypes.PLOT_OWNED;
        return KingdomMcaBuildingTypes.PLOT_FREE;
    }

    /** Whether a position stands on the ground of a town. */
    private static boolean standsInTown(KingdomCivicsData civics, String dimension,
                                        BlockPos pos, UUID town) {
        var plot = civics.plot(dimension, pos.getX() >> 4, pos.getZ() >> 4);
        return plot != null && town.equals(plot.town());
    }

    /** The position of a port: the key of the port carries it. */
    private static BlockPos portPosition(String key) {
        if (key == null) return null;
        int separator = key.lastIndexOf('|');
        if (separator < 0 || separator + 1 >= key.length()) return null;
        try {
            return BlockPos.of(Long.parseLong(key.substring(separator + 1)));
        } catch (NumberFormatException absent) {
            return null;
        }
    }

    /**
     * Writes the buildings of the Kingdom into the village of MCA.
     *
     * <p>The buildings of the Kingdom carry negative numbers, so they never
     * collide with the buildings of MCA and they are replaced on every
     * synchronisation: a building of MCA never overwrites a building of the
     * Kingdom and a building of the Kingdom never destroys a building of MCA.
     */
    private static void buildings(Object village, List<Shape> shapes) {
        Map<Integer, Object> buildings = KingdomMcaReflect.buildings(village);
        if (buildings.isEmpty()) return;
        buildings.keySet().removeIf(id -> id != null && id < 0);
        int number = KINGDOM_BUILDING_ID;
        for (var shape : shapes) {
            BlockPos center = new BlockPos((shape.minX() + shape.maxX()) / 2,
                    (shape.minY() + shape.maxY()) / 2, (shape.minZ() + shape.maxZ()) / 2);
            Object building = KingdomMcaReflect.newBuilding(center);
            if (building == null) return;
            KingdomMcaReflect.buildingRect(building, shape.minX(), shape.minY(), shape.minZ(),
                    shape.maxX(), shape.maxY(), shape.maxZ());
            KingdomMcaReflect.buildingType(building, shape.type());
            KingdomMcaReflect.buildingId(building, number);
            buildings.put(number, building);
            number--;
        }
    }
}
