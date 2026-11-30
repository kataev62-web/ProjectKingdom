package ru.projectkingdom.enterprise;

/**
 * The three development levels of every profession.
 *
 * <p>A level raises production capacity, workplaces, work zone size, warehouse capacity,
 * equipment and trade options. The concrete numbers are NOT fixed here: the limits live in
 * {@link ru.projectkingdom.npc.KingdomEnterpriseTierData} so the administration can configure
 * them. Depth of mines, work zone sizes and the concrete limits of a profession belong to the
 * later profession stage.
 */
public enum EnterpriseTier {
    SMALL("I", "Малое предприятие"),
    MEDIUM("II", "Среднее предприятие"),
    LARGE("III", "Крупное предприятие");

    private final String roman;
    private final String title;

    EnterpriseTier(String roman, String title) {
        this.roman = roman;
        this.title = title;
    }

    public String roman() {
        return roman;
    }

    public String title() {
        return title;
    }

    /** The next level, or {@code null} for the highest one. */
    public EnterpriseTier next() {
        return switch (this) {
            case SMALL -> MEDIUM;
            case MEDIUM -> LARGE;
            case LARGE -> null;
        };
    }

    public static EnterpriseTier byName(String name) {
        if (name == null) return null;
        for (EnterpriseTier tier : values()) {
            if (tier.name().equalsIgnoreCase(name) || tier.roman.equals(name)) return tier;
        }
        return null;
    }
}
