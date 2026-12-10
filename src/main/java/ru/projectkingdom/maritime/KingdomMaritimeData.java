package ru.projectkingdom.maritime;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.nio.charset.StandardCharsets;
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
    private final Map<String, PortInfo> ports = new HashMap<>();
    private final List<FinanceEntry> finance = new ArrayList<>();
    private final LinkedHashSet<UUID> financialReceipts = new LinkedHashSet<>();
    public record PortInfo(UUID owner, boolean publicPort, UUID enterprise, UUID town, boolean government,
                           int farePerStack, int portFee) {}
    public record FinanceEntry(UUID id, String portKey, UUID actor, String type, long copper, long gameTime) {}
    public record Shipment(UUID id, UUID owner, String source, String destination, long originFee,
                           boolean originPaid, long arrivalFee, boolean arrivalPaid,
                           java.util.List<net.minecraft.world.item.ItemStack> manifest) {
        public Shipment { manifest = manifest.stream().map(net.minecraft.world.item.ItemStack::copy).toList(); }
    }
    public static KingdomMaritimeData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(KingdomMaritimeData::load,
                KingdomMaritimeData::new, KEY);
    }
    public UUID vesselOwner(UUID vessel) { return vessels.get(vessel); }
    public PortInfo port(String key) { return ports.get(key); }
    /** All the ports of the world: the key carries the dimension and the position. */
    public Collection<PortInfo> ports() { return List.copyOf(ports.values()); }
    /** All the ports of the world with their key: the key carries the position. */
    public Map<String, PortInfo> portEntries() { return Map.copyOf(ports); }
    public void registerPort(String key, UUID owner, boolean isPublic, UUID enterprise, UUID town, boolean government,
                             int farePerStack, int portFee) {
        if (key == null || key.isBlank() || owner == null) return;
        PortInfo next = new PortInfo(owner, isPublic, enterprise, town, government, farePerStack, portFee);
        if (!next.equals(ports.put(key, next))) setDirty();
    }
    public boolean register(UUID vessel, UUID owner) {
        if (vessel == null || owner == null || vessels.containsKey(vessel)) return false;
        vessels.put(vessel, owner); setDirty(); return true;
    }
    public Shipment shipment(UUID vessel) { return shipments.get(vessel); }
    public String destination(String source) { return routes.get(source); }
    public String destinationForSource(String source) { return routes.get(source); }
    public String selectedRouteOrigin(UUID actor) { return routeSelection.get(actor); }
    public boolean selectRouteOrigin(UUID actor, UUID sourceOwner, String portKey) {
        if (actor == null || sourceOwner == null || !actor.equals(sourceOwner) || portKey == null) return false;
        PortInfo source = ports.get(portKey);
        if (source == null || !actor.equals(source.owner())) return false;
        routeSelection.put(actor, portKey); setDirty(); return true;
    }
    public boolean linkRouteDestination(UUID actor, String destinationKey) {
        if (actor == null || destinationKey == null) return false;
        String source = routeSelection.get(actor);
        PortInfo from = ports.get(source), to = ports.get(destinationKey);
        if (source == null || source.equals(destinationKey) || from == null || to == null
                || !actor.equals(from.owner()) || (!actor.equals(to.owner()) && !to.publicPort())) return false;
        routes.put(source, destinationKey); routeSelection.remove(actor); setDirty(); return true;
    }
    public String incomingRoute(String destination) {
        return routes.entrySet().stream().filter(entry -> entry.getValue().equals(destination))
                .map(Map.Entry::getKey).findFirst().orElse(null);
    }
    public List<String> routesFrom(String source) { String destination = routes.get(source); return destination == null ? List.of() : List.of(destination); }
    public boolean beginShipment(UUID vessel, UUID owner, String source, long originFee, long arrivalFee) {
        if (!owner.equals(vessels.get(vessel)) || shipments.containsKey(vessel)) return false;
        String destination = routes.get(source);
        if (destination == null || originFee < 0 || arrivalFee < 0) return false;
        shipments.put(vessel, new Shipment(UUID.randomUUID(), owner, source, destination, originFee, false,
                arrivalFee, false, List.of())); setDirty(); return true;
    }
    public boolean beginShipment(UUID vessel, UUID owner, String source) {
        return beginShipment(vessel, owner, source, 0, 0);
    }
    public boolean markOriginFeePaid(UUID vessel, UUID owner, long gameTime) {
        Shipment shipment = shipments.get(vessel);
        if (shipment == null || !shipment.owner().equals(owner) || shipment.originPaid()) return false;
        shipments.put(vessel, new Shipment(shipment.id(), owner, shipment.source(), shipment.destination(), shipment.originFee(), true,
                shipment.arrivalFee(), shipment.arrivalPaid(), shipment.manifest()));
        recordFinance(shipment.id(), shipment.source(), owner, "Оплата перевозки", shipment.originFee(), gameTime);
        setDirty(); return true;
    }
    public boolean markArrivalFeePaid(UUID vessel, UUID owner, String portKey, long gameTime) {
        Shipment shipment = shipments.get(vessel);
        if (shipment == null || !shipment.owner().equals(owner) || shipment.arrivalPaid()
                || !shipment.destination().equals(portKey)) return false;
        UUID receipt = UUID.nameUUIDFromBytes((shipment.id() + ":arrival:" + portKey).getBytes(StandardCharsets.UTF_8));
        shipments.put(vessel, new Shipment(shipment.id(), owner, shipment.source(), shipment.destination(), shipment.originFee(),
                shipment.originPaid(), shipment.arrivalFee(), true, shipment.manifest()));
        recordFinance(receipt, portKey, owner, "Портовый сбор", shipment.arrivalFee(), gameTime);
        setDirty(); return true;
    }
    public boolean setShipmentManifest(UUID vessel, UUID owner, java.util.List<net.minecraft.world.item.ItemStack> manifest) {
        Shipment shipment = shipments.get(vessel);
        if (shipment == null || !shipment.owner().equals(owner) || manifest == null) return false;
        shipments.put(vessel, new Shipment(shipment.id(), owner, shipment.source(), shipment.destination(), shipment.originFee(),
                shipment.originPaid(), shipment.arrivalFee(), shipment.arrivalPaid(), manifest)); setDirty(); return true;
    }
    public boolean finishShipment(UUID vessel, UUID owner, String destination) {
        Shipment shipment = shipments.get(vessel);
        if (shipment == null || !shipment.owner().equals(owner) || !shipment.originPaid() || !shipment.arrivalPaid()
                || !shipment.destination().equals(destination)) return false;
        shipments.remove(vessel); setDirty(); return true;
    }
    public boolean cancelShipment(UUID vessel, UUID owner) {
        Shipment shipment = shipments.get(vessel);
        if (shipment == null || !shipment.owner().equals(owner) || shipment.originPaid() || shipment.arrivalPaid()) return false;
        shipments.remove(vessel); setDirty(); return true;
    }
    public boolean recordFinance(UUID id, String portKey, UUID actor, String type, long amount, long gameTime) {
        if (id == null || portKey == null || actor == null || type == null || type.isBlank() || amount <= 0
                || !financialReceipts.add(id)) return false;
        finance.add(new FinanceEntry(id, portKey, actor, type, amount, gameTime));
        while (finance.size() > 500) finance.remove(0);
        setDirty(); return true;
    }
    public List<FinanceEntry> financeFor(String portKey) {
        return finance.stream().filter(entry -> entry.portKey().equals(portKey)).toList();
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
        CompoundTag selected = tag.getCompound("RouteSelection");
        for (String player : selected.getAllKeys()) {
            try { data.routeSelection.put(UUID.fromString(player), selected.getString(player)); }
            catch (IllegalArgumentException ignored) { }
        }
        CompoundTag portTags = tag.getCompound("Ports");
        for (String key : portTags.getAllKeys()) {
            CompoundTag row = portTags.getCompound(key);
            try {
                data.ports.put(key, new PortInfo(row.getUUID("Owner"), row.getBoolean("Public"),
                        row.hasUUID("Enterprise") ? row.getUUID("Enterprise") : null,
                        row.hasUUID("Town") ? row.getUUID("Town") : null, row.getBoolean("Government"),
                        row.getInt("Fare"), row.getInt("Fee")));
            } catch (IllegalArgumentException ignored) { }
        }
        CompoundTag shipmentTags = tag.getCompound("Shipments");
        for (String id : shipmentTags.getAllKeys()) {
            try {
                UUID ship = UUID.fromString(id); CompoundTag row = shipmentTags.getCompound(id);
                java.util.List<net.minecraft.world.item.ItemStack> manifest = new java.util.ArrayList<>();
                net.minecraft.nbt.ListTag entries = row.getList("Manifest", net.minecraft.nbt.Tag.TAG_COMPOUND);
                for (int i = 0; i < entries.size(); i++) manifest.add(net.minecraft.world.item.ItemStack.of(entries.getCompound(i)));
                UUID transaction = row.hasUUID("Transaction") ? row.getUUID("Transaction")
                        : UUID.nameUUIDFromBytes((id + ":legacy-shipment").getBytes(StandardCharsets.UTF_8));
                // Older task-18 shipments were already paid in physical cargo only; migrate them as fee-free.
                boolean legacy = !row.hasUUID("Transaction");
                data.shipments.put(ship, new Shipment(transaction, row.getUUID("Owner"), row.getString("Source"),
                        row.getString("Destination"), row.getLong("OriginFee"), legacy || row.getBoolean("OriginPaid"),
                        row.getLong("ArrivalFee"), legacy || row.getBoolean("ArrivalPaid"), manifest));
            } catch (IllegalArgumentException ignored) { /* skip damaged shipment, keep the rest of the world ledger */ }
        }
        net.minecraft.nbt.ListTag financeRows = tag.getList("Finance", net.minecraft.nbt.Tag.TAG_COMPOUND);
        for (int i = 0; i < financeRows.size(); i++) {
            CompoundTag row = financeRows.getCompound(i);
            try {
                FinanceEntry entry = new FinanceEntry(row.getUUID("Id"), row.getString("Port"), row.getUUID("Actor"),
                        row.getString("Type"), row.getLong("Copper"), row.getLong("Time"));
                data.finance.add(entry); data.financialReceipts.add(entry.id());
            } catch (IllegalArgumentException ignored) { }
        }
        net.minecraft.nbt.ListTag receipts = tag.getList("FinanceReceipts", net.minecraft.nbt.Tag.TAG_COMPOUND);
        for (int i = 0; i < receipts.size(); i++) {
            try { data.financialReceipts.add(receipts.getCompound(i).getUUID("Id")); }
            catch (IllegalArgumentException ignored) { }
        }
        return data;
    }
    @Override public CompoundTag save(CompoundTag tag) {
        CompoundTag records = new CompoundTag();
        vessels.forEach((vessel, owner) -> records.putString(vessel.toString(), owner.toString()));
        tag.put("Vessels", records);
        CompoundTag routeTags = new CompoundTag(); routes.forEach(routeTags::putString); tag.put("Routes", routeTags);
        CompoundTag selected = new CompoundTag(); routeSelection.forEach((player, key) -> selected.putString(player.toString(), key));
        tag.put("RouteSelection", selected);
        CompoundTag portTags = new CompoundTag(); ports.forEach((key, port) -> {
            CompoundTag row = new CompoundTag(); row.putUUID("Owner", port.owner()); row.putBoolean("Public", port.publicPort());
            if (port.enterprise() != null) row.putUUID("Enterprise", port.enterprise());
            if (port.town() != null) row.putUUID("Town", port.town());
            row.putBoolean("Government", port.government()); portTags.put(key, row);
            row.putInt("Fare", port.farePerStack()); row.putInt("Fee", port.portFee());
        }); tag.put("Ports", portTags);
        CompoundTag shipmentTags = new CompoundTag();
        shipments.forEach((vessel, shipment) -> {
            CompoundTag row = new CompoundTag(); row.putUUID("Transaction", shipment.id()); row.putUUID("Owner", shipment.owner());
            row.putString("Source", shipment.source()); row.putString("Destination", shipment.destination());
            row.putLong("OriginFee", shipment.originFee()); row.putBoolean("OriginPaid", shipment.originPaid());
            row.putLong("ArrivalFee", shipment.arrivalFee()); row.putBoolean("ArrivalPaid", shipment.arrivalPaid());
            net.minecraft.nbt.ListTag manifest = new net.minecraft.nbt.ListTag();
            for (net.minecraft.world.item.ItemStack stack : shipment.manifest()) manifest.add(stack.save(new CompoundTag()));
            row.put("Manifest", manifest);
            shipmentTags.put(vessel.toString(), row);
        });
        tag.put("Shipments", shipmentTags);
        net.minecraft.nbt.ListTag financeRows = new net.minecraft.nbt.ListTag();
        for (FinanceEntry entry : finance) {
            CompoundTag row = new CompoundTag(); row.putUUID("Id", entry.id()); row.putString("Port", entry.portKey());
            row.putUUID("Actor", entry.actor()); row.putString("Type", entry.type()); row.putLong("Copper", entry.copper());
            row.putLong("Time", entry.gameTime()); financeRows.add(row);
        }
        tag.put("Finance", financeRows);
        net.minecraft.nbt.ListTag receipts = new net.minecraft.nbt.ListTag();
        financialReceipts.forEach(id -> { CompoundTag row = new CompoundTag(); row.putUUID("Id", id); receipts.add(row); });
        tag.put("FinanceReceipts", receipts);
        return tag;
    }
}
