package ru.projectkingdom.engine;

import java.util.LinkedHashSet;
import java.util.Set;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

/**
 * The journal of the plans of the Kingdom Engine that were really executed.
 *
 * <p>The journal survives the restart of the server: a plan that was already
 * executed in the world is never executed a second time, even when the engine
 * delivers the same batch again after the restart. Only the plans that were
 * really applied are written into the journal, so a plan that was refused by
 * the world can be delivered and tried again later.</p>
 */
public final class KingdomEnginePlanJournal extends SavedData {

    /** The journal keeps the last plans; older entries leave the file. */
    private static final int LIMIT = 4096;

    private final Set<String> processed = new LinkedHashSet<>();

    public static KingdomEnginePlanJournal get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(KingdomEnginePlanJournal::load,
                KingdomEnginePlanJournal::new, "kingdom_engine_plan_journal_v1");
    }

    /** True when the plan was already executed and must not be executed again. */
    public synchronized boolean contains(String planId) {
        return planId != null && !planId.isEmpty() && processed.contains(planId);
    }

    /** Remembers an executed plan; reports whether it was new. */
    public synchronized boolean remember(String planId) {
        if (planId == null || planId.isEmpty()) {
            return false;
        }
        boolean fresh = processed.add(planId);
        while (processed.size() > LIMIT) {
            String oldest = processed.iterator().next();
            processed.remove(oldest);
        }
        if (fresh) {
            setDirty();
        }
        return fresh;
    }

    public static KingdomEnginePlanJournal load(CompoundTag root) {
        var data = new KingdomEnginePlanJournal();
        ListTag list = root.getList("Plans", Tag.TAG_STRING);
        for (int index = 0; index < list.size(); index++) {
            String planId = list.getString(index);
            if (!planId.isEmpty()) {
                data.processed.add(planId);
            }
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag root) {
        ListTag list = new ListTag();
        for (String planId : processed) {
            list.add(StringTag.valueOf(planId));
        }
        root.put("Plans", list);
        return root;
    }
}
