package ru.projectkingdom.engine;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import ru.projectkingdom.engine.proto.PlanAck;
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

    private final Map<String, PlanAck> pending = new LinkedHashMap<>();

    public synchronized void queue(PlanAck ack) {
        pending.put(ack.getPlanId(), ack);
        setDirty();
    }

    public synchronized PlanAck pending(String id) {
        return pending.get(id);
    }

    public synchronized List<PlanAck> pending() {
        return List.copyOf(pending.values());
    }

    public synchronized void confirmed(PlanAck ack) {
        if (pending.remove(ack.getPlanId(), ack)) {
            setDirty();
        }
    }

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
        ListTag receipts = root.getList("PendingReceipts", Tag.TAG_BYTE_ARRAY);
        for (int i = 0; i < receipts.size(); i++) {
            try {
                PlanAck ack = PlanAck.parseFrom(((net.minecraft.nbt.ByteArrayTag) receipts.get(i)).getAsByteArray());
                data.pending.put(ack.getPlanId(), ack);
            } catch (com.google.protobuf.InvalidProtocolBufferException error) {
                throw new IllegalStateException("Invalid Kingdom Engine receipt", error);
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
        ListTag receipts = new ListTag();
        pending.values().forEach(ack -> receipts.add(new net.minecraft.nbt.ByteArrayTag(ack.toByteArray())));
        root.put("PendingReceipts", receipts);
        return root;
    }
}
