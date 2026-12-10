package ru.projectkingdom.npc.compat;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The buildings of the Kingdom on the blueprint of MCA.
 *
 * <p>MCA draws the buildings of a settlement from its own catalogue of types.
 * The Kingdom adds its own types to that catalogue: the town hall, the houses,
 * the taverns, the enterprises, the banks, the markets, the warehouses, the
 * ports and the plots of the settlement. The types are registered in the
 * running session of MCA and travel to the client with the answer of the
 * server, so the blueprint of MCA draws the real buildings of the Kingdom
 * with their Russian names.
 *
 * <p>The types are not visible in the catalogue of MCA: they cannot be built by
 * the player and they never replace a building of MCA.
 */
public final class KingdomMcaBuildingTypes {
    private KingdomMcaBuildingTypes() {}

    public static final String TOWN_HALL = "kingdom_town_hall";
    public static final String HOUSE = "kingdom_house";
    public static final String TAVERN = "kingdom_tavern";
    public static final String ENTERPRISE = "kingdom_enterprise";
    public static final String BANK = "kingdom_bank";
    public static final String MARKET = "kingdom_market";
    public static final String WAREHOUSE = "kingdom_warehouse";
    public static final String PORT = "kingdom_port";
    public static final String PLOT_FREE = "kingdom_plot_free";
    public static final String PLOT_LEASED = "kingdom_plot_leased";
    public static final String PLOT_OWNED = "kingdom_plot_owned";
    public static final String PLOT_PUBLIC = "kingdom_plot_public";

    /** The types of the Kingdom with their colour on the blueprint. */
    private static final Map<String, String> TYPES = new LinkedHashMap<>();

    static {
        TYPES.put(TOWN_HALL, "FFFFD966");
        TYPES.put(HOUSE, "FF8FBF6F");
        TYPES.put(TAVERN, "FFE08A5B");
        TYPES.put(ENTERPRISE, "FF6E93C8");
        TYPES.put(BANK, "FFB48CD6");
        TYPES.put(MARKET, "FFF2C14E");
        TYPES.put(WAREHOUSE, "FFA0A0A0");
        TYPES.put(PORT, "FF3FA9C9");
        TYPES.put(PLOT_FREE, "FF7BD389");
        TYPES.put(PLOT_LEASED, "FFCE6B6B");
        TYPES.put(PLOT_OWNED, "FFC9A227");
        TYPES.put(PLOT_PUBLIC, "FF6F8FE0");
    }

    /** The names of the types of the Kingdom. */
    public static Iterable<String> names() { return TYPES.keySet(); }

    /**
     * Registers the types of the Kingdom in the catalogue of MCA.
     *
     * @return true when every type is available.
     */
    public static boolean ensure() {
        boolean ready = true;
        for (var entry : TYPES.entrySet())
            ready &= KingdomMcaReflect.registerBuildingType(entry.getKey(), entry.getValue());
        return ready;
    }
}
