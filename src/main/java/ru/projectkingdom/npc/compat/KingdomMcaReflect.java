package ru.projectkingdom.npc.compat;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.google.gson.JsonObject;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

/**
 * The reflection boundary between the Kingdom and the classes of MCA.
 *
 * <p>MCA is not a compile dependency of the Kingdom: the jar of MCA relocates
 * its own classes and its method names come from another mapping. Every value
 * of MCA is therefore read and written reflectively, and a missing method only
 * means that one piece of data of MCA is not available. Nothing of MCA is ever
 * broken by the absence of a method.
 */
public final class KingdomMcaReflect {
    private KingdomMcaReflect() {}

    private static final String[] VILLAGE = {
            "forge.net.conczin.mca.server.world.data.Village",
            "forge.net.mca.server.world.data.Village" };
    private static final String[] BUILDING = {
            "forge.net.conczin.mca.server.world.data.Building",
            "forge.net.mca.server.world.data.Building" };
    private static final String[] VILLAGE_MANAGER = {
            "forge.net.conczin.mca.server.world.data.VillageManager",
            "forge.net.mca.server.world.data.VillageManager" };
    private static final String[] BUILDING_TYPES = {
            "forge.net.conczin.mca.resources.BuildingTypes",
            "forge.net.mca.resources.BuildingTypes" };
    private static final String[] BUILDING_TYPE = {
            "forge.net.conczin.mca.resources.data.BuildingType",
            "forge.net.mca.resources.data.BuildingType" };
    private static final String[] BLOCK_BOX = {
            "forge.net.conczin.mca.util.BlockBoxExtended",
            "forge.net.mca.util.BlockBoxExtended" };

    /** The first of the given classes that exists. */
    public static Class<?> find(String... names) {
        for (String name : names) {
            try {
                return Class.forName(name);
            } catch (ClassNotFoundException | LinkageError absent) {
                // The next name is the relocated variant of the same class.
            }
        }
        return null;
    }

    /** The class of the village of MCA, null when MCA is not installed. */
    public static Class<?> villageClass() { return find(VILLAGE); }

    // ---------------------------------------------------------------- данные

    /** The manager of the villages of MCA of a level. */
    public static Object villageManager(ServerLevel level) {
        Class<?> type = find(VILLAGE_MANAGER);
        if (type == null || level == null) return null;
        try {
            Method method = type.getMethod("get", ServerLevel.class);
            return method.invoke(null, level);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError absent) {
            return null;
        }
    }

    /** The villages of MCA of a level. */
    public static List<Object> villages(Object manager) {
        List<Object> result = new ArrayList<>();
        if (manager == null || !(manager instanceof Iterable<?> iterable)) return result;
        for (Object village : iterable) if (village != null) result.add(village);
        return result;
    }

    public static int villageId(Object village) {
        return number(village, "getId", 0);
    }

    public static String villageName(Object village) {
        return text(village, "getName", "");
    }

    public static void setVillageName(Object village, String name) {
        if (village == null || name == null || name.isBlank()) return;
        try {
            village.getClass().getMethod("setName", String.class).invoke(village, name);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError absent) {
            // The name of the village of MCA stays as it is.
        }
    }

    /** The residents of a village of MCA: the live map of the names. */
    @SuppressWarnings("unchecked")
    public static Map<UUID, String> residentNames(Object village) {
        Object value = field(village, "residentNames");
        return value instanceof Map<?, ?> map ? (Map<UUID, String>) map : new java.util.LinkedHashMap<>();
    }

    /** The homes of the residents of a village of MCA: the live map. */
    @SuppressWarnings("unchecked")
    public static Map<UUID, Long> residentHomes(Object village) {
        Object value = field(village, "residentHomes");
        return value instanceof Map<?, ?> map ? (Map<UUID, Long>) map : new java.util.LinkedHashMap<>();
    }

    /** The capacity of a village of MCA. */
    public static int beds(Object village) {
        Object value = field(village, "beds");
        return value instanceof Integer number ? number : 0;
    }

    /** The population of a village of MCA: the number of its residents. */
    public static int population(Object village) {
        return residentNames(village).size();
    }

    /** Writes the capacity of a village of MCA: the Kingdom owns the number. */
    public static void setBeds(Object village, int value) {
        try {
            Field beds = declared(village.getClass(), "beds");
            beds.setAccessible(true);
            beds.setInt(village, Math.max(0, value));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError absent) {
            // The capacity of the village of MCA stays as it is.
        }
    }

    /** The buildings of a village of MCA: the live map. */
    @SuppressWarnings("unchecked")
    public static Map<Integer, Object> buildings(Object village) {
        Object value = field(village, "buildings");
        return value instanceof Map<?, ?> map ? (Map<Integer, Object>) map : Map.of();
    }

    /** The borders of a village of MCA: the minimum and the maximum corner. */
    public static int[] box(Object village) {
        Object value = field(village, "box");
        if (value == null) return new int[]{0, 0, 0, 0, 0, 0};
        try {
            return new int[]{integer(value, "minX"), integer(value, "minY"), integer(value, "minZ"),
                    integer(value, "maxX"), integer(value, "maxY"), integer(value, "maxZ")};
        } catch (ReflectiveOperationException | RuntimeException | LinkageError absent) {
            return new int[]{0, 0, 0, 0, 0, 0};
        }
    }

    /** Writes the borders of a village of MCA: the borders of the Kingdom. */
    public static void setBox(Object village, int minX, int minY, int minZ,
                              int maxX, int maxY, int maxZ) {
        Class<?> type = find(BLOCK_BOX);
        if (type == null || village == null) return;
        try {
            Constructor<?> constructor = type.getConstructor(int.class, int.class, int.class,
                    int.class, int.class, int.class);
            Object box = constructor.newInstance(minX, minY, minZ, maxX, maxY, maxZ);
            Field field = declared(village.getClass(), "box");
            field.setAccessible(true);
            field.set(village, box);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError absent) {
            // The borders of the village of MCA stay as they are.
        }
    }

    /** The center of a village of MCA. */
    public static BlockPos center(Object village) {
        int[] box = box(village);
        return new BlockPos((box[0] + box[3]) / 2, (box[1] + box[4]) / 2, (box[2] + box[5]) / 2);
    }

    /** Marks the village of MCA as changed, so that it is saved. */
    public static void markDirty(Object village) {
        if (village == null) return;
        try {
            village.getClass().getMethod("markDirty").invoke(village);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError absent) {
            // The village of MCA is saved by its own tick.
        }
    }

    // -------------------------------------------------------------- здания

    /** A new building of MCA at a position. */
    public static Object newBuilding(BlockPos pos) {
        Class<?> type = find(BUILDING);
        if (type == null || pos == null) return null;
        try {
            Constructor<?> constructor = type.getConstructor(BlockPos.class);
            return constructor.newInstance(pos);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError absent) {
            return null;
        }
    }

    /** The footprint of a building of MCA. */
    public static void buildingRect(Object building, int minX, int minY, int minZ,
                                    int maxX, int maxY, int maxZ) {
        if (building == null) return;
        try {
            write(building, "pos0X", minX);
            write(building, "pos0Y", minY);
            write(building, "pos0Z", minZ);
            write(building, "pos1X", maxX);
            write(building, "pos1Y", maxY);
            write(building, "pos1Z", maxZ);
            write(building, "posX", (minX + maxX) / 2);
            write(building, "posY", (minY + maxY) / 2);
            write(building, "posZ", (minZ + maxZ) / 2);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError absent) {
            // The footprint of the building of MCA stays as it is.
        }
    }

    /** The type of a building of MCA. The type of the Kingdom is never guessed. */
    public static void buildingType(Object building, String type) {
        if (building == null || type == null) return;
        try {
            building.getClass().getMethod("setType", String.class).invoke(building, type);
            building.getClass().getMethod("setTypeForced", boolean.class).invoke(building, true);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError absent) {
            // The type of the building of MCA stays as it is.
        }
    }

    /** The number of a building of MCA. */
    public static void buildingId(Object building, int id) {
        if (building == null) return;
        try {
            building.getClass().getMethod("setId", int.class).invoke(building, id);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError absent) {
            // The number of the building of MCA stays as it is.
        }
    }

    /** The type of a building of MCA. */
    public static String buildingType(Object building) {
        if (building == null) return "";
        try {
            Object value = building.getClass().getMethod("getType").invoke(building);
            return value instanceof String type ? type : "";
        } catch (ReflectiveOperationException | RuntimeException | LinkageError absent) {
            return "";
        }
    }

    // ---------------------------------------------------------- типы зданий

    /**
     * Registers a type of building of MCA for the settlements of the Kingdom.
     *
     * <p>The type is registered in the registry of the running session and in
     * the map of the client: the answer of the server carries the registry to
     * the client, so the blueprint of MCA draws the buildings of the Kingdom
     * with their own names.
     */
    public static boolean registerBuildingType(String name, String color) {
        Class<?> registry = find(BUILDING_TYPES);
        Class<?> type = find(BUILDING_TYPE);
        if (registry == null || type == null || name == null) return false;
        try {
            Object instance = registry.getMethod("getInstance").invoke(null);
            if (instance == null) return false;
            @SuppressWarnings("unchecked")
            Map<String, Object> types = (Map<String, Object>) registry
                    .getMethod("getServerBuildingTypes").invoke(instance);
            if (types == null) return false;
            if (!types.containsKey(name)) {
                JsonObject json = new JsonObject();
                json.addProperty("color", color);
                json.addProperty("visible", false);
                json.addProperty("margin", 0);
                json.addProperty("priority", 100);
                // The beds of the houses of the Kingdom are counted by the
                // Kingdom: MCA never counts a bed of a building of the Kingdom.
                json.addProperty("noBeds", true);
                json.addProperty("icon", false);
                Constructor<?> constructor = type.getConstructor(String.class, JsonObject.class);
                types.put(name, constructor.newInstance(name, json));
            }
            registry.getMethod("setBuildingTypes", Map.class).invoke(instance, types);
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError absent) {
            return false;
        }
    }

    // ------------------------------------------------------------- помощники

    private static Object field(Object target, String name) {
        if (target == null) return null;
        try {
            Field field = declared(target.getClass(), name);
            field.setAccessible(true);
            return field.get(target);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError absent) {
            return null;
        }
    }

    private static Field declared(Class<?> type, String name) throws NoSuchFieldException {
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            try {
                return current.getDeclaredField(name);
            } catch (NoSuchFieldException absent) {
                // The field is declared in a parent class.
            }
        }
        throw new NoSuchFieldException(name);
    }

    private static void write(Object target, String name, int value)
            throws ReflectiveOperationException {
        Field field = declared(target.getClass(), name);
        field.setAccessible(true);
        field.setInt(target, value);
    }

    private static int integer(Object target, String name) throws ReflectiveOperationException {
        Field field = declared(target.getClass(), name);
        field.setAccessible(true);
        return field.getInt(target);
    }

    private static int number(Object target, String method, int fallback) {
        if (target == null) return fallback;
        try {
            return (int) target.getClass().getMethod(method).invoke(target);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError absent) {
            return fallback;
        }
    }

    private static String text(Object target, String method, String fallback) {
        if (target == null) return fallback;
        try {
            Object value = target.getClass().getMethod(method).invoke(target);
            return value instanceof String text ? text : fallback;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError absent) {
            return fallback;
        }
    }

    /** The buildings of a village of MCA as a collection. */
    public static Collection<Object> buildingValues(Object village) {
        return buildings(village).values();
    }
}
