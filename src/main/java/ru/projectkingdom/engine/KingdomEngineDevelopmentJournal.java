package ru.projectkingdom.engine;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

/**
 * The developments of the enterprises that the Kingdom Engine paid for.
 *
 * <p>The journal answers one question: was this development of this enterprise already bought?
 * A feature is granted once, so a repeated plan of the engine never pays the price twice. The
 * journal survives the restart of the server.</p>
 */
public final class KingdomEngineDevelopmentJournal extends SavedData {

    /** One paid development. */
    public record Grant(String enterprise, String feature, long cost, long day) {
    }

    private static final String KEY = "kingdom_engine_development_v1";

    private final Map<String, Grant> grants = new LinkedHashMap<>();

    public static KingdomEngineDevelopmentJournal get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(KingdomEngineDevelopmentJournal::load,
                KingdomEngineDevelopmentJournal::new, KEY);
    }

    /** True when the enterprise already bought this development. */
    public synchronized boolean granted(String enterprise, String feature) {
        return grants.containsKey(key(enterprise, feature));
    }

    /** The paid development of the enterprise, null when there is none. */
    public synchronized Grant of(String enterprise, String feature) {
        return grants.get(key(enterprise, feature));
    }

    /** Every paid development. */
    public synchronized List<Grant> all() {
        return List.copyOf(grants.values());
    }

    /** Remembers a paid development. */
    public synchronized void grant(String enterprise, String feature, long cost, long day) {
        if (enterprise == null || feature == null || feature.isEmpty()) {
            return;
        }
        grants.put(key(enterprise, feature), new Grant(enterprise, feature, Math.max(0L, cost), day));
        setDirty();
    }

    private static String key(String enterprise, String feature) {
        return enterprise + "|" + feature;
    }

    public static KingdomEngineDevelopmentJournal load(CompoundTag root) {
        KingdomEngineDevelopmentJournal data = new KingdomEngineDevelopmentJournal();
        for (Tag item : root.getList("Grants", Tag.TAG_COMPOUND)) {
            CompoundTag tag = (CompoundTag) item;
            Grant grant = new Grant(tag.getString("Enterprise"), tag.getString("Feature"),
                    tag.getLong("Cost"), tag.getLong("Day"));
            if (!grant.enterprise().isEmpty() && !grant.feature().isEmpty()) {
                data.grants.put(key(grant.enterprise(), grant.feature()), grant);
            }
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag root) {
        ListTag list = new ListTag();
        for (Grant grant : grants.values()) {
            CompoundTag tag = new CompoundTag();
            tag.putString("Enterprise", grant.enterprise());
            tag.putString("Feature", grant.feature());
            tag.putLong("Cost", grant.cost());
            tag.putLong("Day", grant.day());
            list.add(tag);
        }
        root.put("Grants", list);
        return root;
    }

    /** The identifier of an enterprise, empty when the value is not one. */
    public static String enterpriseOf(UUID enterprise) {
        return enterprise == null ? "" : enterprise.toString();
    }
}
