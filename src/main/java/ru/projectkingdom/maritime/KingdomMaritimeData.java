package ru.projectkingdom.maritime;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

/** Durable player ownership ledger for registered Small Ships cargo vessels. */
public final class KingdomMaritimeData extends SavedData {
    private static final String KEY = "kingdom_maritime_logistics";
    private final Map<UUID, UUID> vessels = new HashMap<>();
    private final Map<UUID, String> routeSelection = new HashMap<>();
    private final Map<String, String> routes = new HashMap<>();
    private final Map<UUID, Shipment> shipments = new HashMap<>();
    public record Shipment(UUID owner, String source, String destination, java.util.List<net.minecraft.world.item.ItemStack> manifest) {
        public Shipment { manifest = manifest.stream().map(net.minecraft.world.item.ItemStack::copy).toList(); }
    }
    public static KingdomMaritimeData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(KingdomMaritimeData::load,
                KingdomMaritimeData::new, KEY);
    }
    public UUID vesselOwner(UUID vessel) { return vessels.get(vessel); }
    public boolean register(UUID vessel, UUID owner) {
        if (vessel == null || owner == null || vessels.containsKey(vessel)) return false;
        vessels.put(vessel, owner); setDirty(); return true;
    }
    public Shipment shipment(UUID vessel) { return shipments.get(vessel); }
    public String destination(String source) { return routes.get(source); }
    public String destinationForSource(String source) { return routes.get(source); }
    public boolean selectOrLinkRoute(UUID actor, UUID sourceOwner, String portKey) {
        if (actor == null || sourceOwner == null || !actor.equals(sourceOwner) || portKey == null) return false;
        String source = routeSelection.remove(actor);
        if (source == null) { routeSelection.put(actor, portKey); setDirty(); return false; }
        if (source.equals(portKey) || routes.containsKey(source)) { routeSelection.put(actor, portKey); setDirty(); return false; }
        routes.put(source, portKey); setDirty(); return true;
    }
    public boolean beginShipment(UUID vessel, UUID owner, String source) {
        if (!owner.equals(vessels.get(vessel)) || shipments.containsKey(vessel)) return false;
        String destination = routes.get(source);
        if (destination == null) return false;
        shipments.put(vessel, new Shipment(owner, source, destination, java.util.List.of())); setDirty(); return true;
    }
    public boolean setShipmentManifest(UUID vessel, UUID owner, java.util.List<net.minecraft.world.item.ItemStack> manifest) {
        Shipment shipment = shipments.get(vessel);
        if (shipment == null || !shipment.owner().equals(owner) || manifest == null) return false;
        shipments.put(vessel, new Shipment(owner, shipment.source(), shipment.destination(), manifest)); setDirty(); return true;
    }
    public boolean finishShipment(UUID vessel, UUID owner, String destination) {
        Shipment shipment = shipments.get(vessel);
        if (shipment == null || !shipment.owner().equals(owner) || !shipment.destination().equals(destination)) return false;
        shipments.remove(vessel); setDirty(); return true;
    }
    public boolean cancelShipment(UUID vessel, UUID owner) {
        Shipment shipment = shipments.get(vessel);
        if (shipment == null || !shipment.owner().equals(owner)) return false;
        shipments.remove(vessel); setDirty(); return true;
    }
    static KingdomMaritimeData load(CompoundTag tag) {
        KingdomMaritimeData data = new KingdomMaritimeData();
        CompoundTag records = tag.getCompound("Vessels");
        for (String id : records.getAllKeys()) {
            try { data.vessels.put(UUID.fromString(id), UUID.fromString(records.getString(id))); }
            catch (IllegalArgumentException ignored) { /* discard malformed record, preserve valid registrations */ }
        }
        CompoundTag routeTags = tag.getCompound("Routes");
        for (String source : routeTags.getAllKeys()) data.routes.put(source, routeTags.getString(source));
        CompoundTag shipmentTags = tag.getCompound("Shipments");
        for (String id : shipmentTags.getAllKeys()) {
            try {
                UUID ship = UUID.fromString(id); CompoundTag row = shipmentTags.getCompound(id);
                java.util.List<net.minecraft.world.item.ItemStack> manifest = new java.util.ArrayList<>();
                net.minecraft.nbt.ListTag entries = row.getList("Manifest", net.minecraft.nbt.Tag.TAG_COMPOUND);
                for (int i = 0; i < entries.size(); i++) manifest.add(net.minecraft.world.item.ItemStack.of(entries.getCompound(i)));
                data.shipments.put(ship, new Shipment(row.getUUID("Owner"), row.getString("Source"), row.getString("Destination"), manifest));
            } catch (IllegalArgumentException ignored) { /* skip damaged shipment, keep the rest of the world ledger */ }
        }
        return data;
    }
    @Override public CompoundTag save(CompoundTag tag) {
        CompoundTag records = new CompoundTag();
        vessels.forEach((vessel, owner) -> records.putString(vessel.toString(), owner.toString()));
        tag.put("Vessels", records);
        CompoundTag routeTags = new CompoundTag(); routes.forEach(routeTags::putString); tag.put("Routes", routeTags);
        CompoundTag shipmentTags = new CompoundTag();
        shipments.forEach((vessel, shipment) -> {
            CompoundTag row = new CompoundTag(); row.putUUID("Owner", shipment.owner());
            row.putString("Source", shipment.source()); row.putString("Destination", shipment.destination());
            net.minecraft.nbt.ListTag manifest = new net.minecraft.nbt.ListTag();
            for (net.minecraft.world.item.ItemStack stack : shipment.manifest()) manifest.add(stack.save(new CompoundTag()));
            row.put("Manifest", manifest);
            shipmentTags.put(vessel.toString(), row);
        });
        tag.put("Shipments", shipmentTags); return tag;
    }
}
