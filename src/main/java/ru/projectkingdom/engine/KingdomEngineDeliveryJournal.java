package ru.projectkingdom.engine;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

/**
 * The deliveries of the Kingdom Engine that are on their way.
 *
 * <p>The engine plans a delivery as one step, but in the world the goods travel
 * with the carrier: the resident walks to the source, takes the goods and walks
 * to the destination. The engine must learn about the delivery only when the
 * goods really lie in the destination, therefore the open deliveries are kept
 * here until the carrier has handed the goods over. The journal survives the
 * restart of the server: an open delivery stays open.</p>
 */
public final class KingdomEngineDeliveryJournal extends SavedData {

    /** One delivery on its way. */
    public record Delivery(String planId, String carrierId, String fromStorage, String toStorage,
                            Map<String, Integer> resources, Map<String, Integer> baseline, long openedTick) {

        /** The number of the goods of this delivery. */
        public int expected() {
            int total = 0;
            for (Integer amount : resources.values()) {
                if (amount != null && amount > 0) {
                    total += amount;
                }
            }
            return total;
        }
    }

    private static final String KEY = "kingdom_engine_delivery_journal_v1";

    private final Map<String, Delivery> deliveries = new LinkedHashMap<>();

    public static KingdomEngineDeliveryJournal get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(KingdomEngineDeliveryJournal::load,
                KingdomEngineDeliveryJournal::new, KEY);
    }

    /** The open delivery of the route, null when the route is free. */
    public synchronized Delivery open(String carrierId, String fromStorage, String toStorage) {
        for (Delivery delivery : deliveries.values()) {
            if (delivery.carrierId().equals(carrierId)
                    && delivery.fromStorage().equals(fromStorage)
                    && delivery.toStorage().equals(toStorage)) {
                return delivery;
            }
        }
        return null;
    }

    /** Remembers an open delivery; reports whether it is new. */
    public synchronized boolean remember(Delivery delivery) {
        if (delivery == null || delivery.planId() == null || delivery.planId().isEmpty()) {
            return false;
        }
        boolean fresh = !deliveries.containsKey(delivery.planId());
        deliveries.put(delivery.planId(), delivery);
        setDirty();
        return fresh;
    }

    /** The delivery of the plan, null when the plan has no open delivery. */
    public synchronized Delivery byPlan(String planId) {
        return deliveries.get(planId);
    }

    /** The open deliveries of a carrier. */
    public synchronized List<Delivery> ofCarrier(String carrierId) {
        List<Delivery> found = new ArrayList<>();
        for (Delivery delivery : deliveries.values()) {
            if (delivery.carrierId().equals(carrierId)) {
                found.add(delivery);
            }
        }
        return found;
    }

    /** Every open delivery. */
    public synchronized List<Delivery> all() {
        return new ArrayList<>(deliveries.values());
    }

    /** Closes the delivery: the goods are in the destination. */
    public synchronized Delivery close(String planId) {
        Delivery closed = deliveries.remove(planId);
        if (closed != null) {
            setDirty();
        }
        return closed;
    }

    public static KingdomEngineDeliveryJournal load(CompoundTag root) {
        KingdomEngineDeliveryJournal data = new KingdomEngineDeliveryJournal();
        ListTag list = root.getList("Deliveries", Tag.TAG_COMPOUND);
        for (int index = 0; index < list.size(); index++) {
            CompoundTag tag = list.getCompound(index);
            Map<String, Integer> resources = new LinkedHashMap<>();
            CompoundTag amounts = tag.getCompound("Resources");
            for (String key : amounts.getAllKeys()) {
                resources.put(key, amounts.getInt(key));
            }
            Map<String, Integer> baseline = new LinkedHashMap<>();
            CompoundTag counts = tag.getCompound("Baseline");
            for (String key : counts.getAllKeys()) {
                baseline.put(key, counts.getInt(key));
            }
            data.deliveries.put(tag.getString("PlanId"), new Delivery(
                    tag.getString("PlanId"), tag.getString("Carrier"), tag.getString("From"),
                    tag.getString("To"), resources, baseline, tag.getLong("OpenedTick")));
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag root) {
        ListTag list = new ListTag();
        for (Delivery delivery : deliveries.values()) {
            CompoundTag tag = new CompoundTag();
            tag.putString("PlanId", delivery.planId());
            tag.putString("Carrier", delivery.carrierId());
            tag.putString("From", delivery.fromStorage());
            tag.putString("To", delivery.toStorage());
            tag.putLong("OpenedTick", delivery.openedTick());
            CompoundTag amounts = new CompoundTag();
            delivery.resources().forEach(amounts::putInt);
            tag.put("Resources", amounts);
            CompoundTag counts = new CompoundTag();
            delivery.baseline().forEach(counts::putInt);
            tag.put("Baseline", counts);
            list.add(tag);
        }
        root.put("Deliveries", list);
        return root;
    }
}
