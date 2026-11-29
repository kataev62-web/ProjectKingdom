package ru.projectkingdom.npc;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

/**
 * The manager of an enterprise (§13).
 *
 * <p>A manager is appointed by the owner and acts inside the budget and the rights of the
 * owner: hiring and firing workers, controlling workplaces, buying raw material and tools,
 * selling products, paying wages, managing the warehouse stock and keeping the books.
 *
 * <p>A manager can never take possession of the enterprise and can never change its owner.
 * The appointment is a right, not a transfer of ownership, so the owner stays the only one
 * who can sell, close or re-register the enterprise.
 */
public final class KingdomEnterpriseManagerData extends SavedData {
    private static final String KEY = "kingdom_enterprise_managers_v1";
    private final Map<UUID, UUID> managers = new LinkedHashMap<>();
    /** Display name of the appointed manager, for the enterprise menu and the admin view. */
    private final Map<UUID, String> managerNames = new LinkedHashMap<>();

    public KingdomEnterpriseManagerData() {}

    public static KingdomEnterpriseManagerData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(
                KingdomEnterpriseManagerData::load, KingdomEnterpriseManagerData::new, KEY);
    }

    public UUID managerOf(UUID enterprise) {
        return enterprise == null ? null : managers.get(enterprise);
    }

    /** The name of the appointed manager, or an empty string. */
    public String managerName(UUID enterprise) {
        return enterprise == null ? "" : managerNames.getOrDefault(enterprise, "");
    }

    /** True when the appointed manager is a resident NPC and not a player. */
    public boolean managerIsNpc(MinecraftServer server, UUID enterprise) {
        UUID manager = managerOf(enterprise);
        if (manager == null || server == null) return false;
        for (var worker : KingdomNpcData.get(server).all()) {
            if (manager.equals(worker.entityId)) return true;
        }
        return false;
    }

    /** The owner appoints or dismisses the manager. Nobody else may. */
    public boolean appoint(MinecraftServer server, UUID owner, UUID enterprise, UUID manager) {
        return appoint(server, owner, enterprise, manager, null);
    }

    /**
     * The owner appoints a resident NPC as manager (§13).
     *
     * <p>An NPC manager gets exactly the same rights as a player manager: the financial
     * operations and the access rights of the enterprise. The autonomous behaviour of the NPC
     * itself belongs to the separate NPC autonomy stage, so this stage only provides the
     * appointment, the rights and the API.
     */
    public boolean appointNpc(MinecraftServer server, UUID owner, UUID enterprise,
                               UUID npcEntityId, String npcName) {
        if (npcEntityId == null) return false;
        return appoint(server, owner, enterprise, npcEntityId, npcName);
    }

    private boolean appoint(MinecraftServer server, UUID owner, UUID enterprise, UUID manager, String name) {
        if (server == null || owner == null || enterprise == null) return false;
        var firm = KingdomEnterpriseData.get(server).find(enterprise);
        if (firm == null || !firm.owner().equals(owner)) return false;
        if (manager == null) {
            if (managers.remove(enterprise) != null) {
                managerNames.remove(enterprise);
                setDirty();
                return true;
            }
            return false;
        }
        if (manager.equals(owner)) return false;
        // A manager must not already manage another enterprise of the same owner.
        for (Map.Entry<UUID, UUID> entry : managers.entrySet()) {
            if (!entry.getValue().equals(manager)) continue;
            var other = KingdomEnterpriseData.get(server).find(entry.getKey());
            if (other != null && other.owner().equals(owner)) return false;
        }
        managers.put(enterprise, manager);
        managerNames.put(enterprise, name == null ? "" : name);
        setDirty();
        return true;
    }

    /** The owner and the manager may act for the enterprise. */
    public boolean mayAct(MinecraftServer server, UUID actor, UUID enterprise) {
        if (server == null || actor == null || enterprise == null) return false;
        var firm = KingdomEnterpriseData.get(server).find(enterprise);
        if (firm == null) return false;
        if (firm.owner().equals(actor)) return true;
        return actor.equals(managers.get(enterprise));
    }

    /** Only the owner may change the ownership level of the enterprise. */
    public boolean isOwner(MinecraftServer server, UUID actor, UUID enterprise) {
        if (server == null || actor == null || enterprise == null) return false;
        var firm = KingdomEnterpriseData.get(server).find(enterprise);
        return firm != null && firm.owner().equals(actor);
    }

    public static KingdomEnterpriseManagerData load(CompoundTag root) {
        KingdomEnterpriseManagerData data = new KingdomEnterpriseManagerData();
        for (Tag tag : root.getList("Managers", Tag.TAG_COMPOUND)) {
            CompoundTag entry = (CompoundTag) tag;
            if (entry.hasUUID("Enterprise") && entry.hasUUID("Manager")) {
                data.managers.put(entry.getUUID("Enterprise"), entry.getUUID("Manager"));
                data.managerNames.put(entry.getUUID("Enterprise"), entry.getString("Name"));
            }
        }
        return data;
    }

    @Override public CompoundTag save(CompoundTag root) {
        ListTag list = new ListTag();
        for (Map.Entry<UUID, UUID> entry : managers.entrySet()) {
            CompoundTag tag = new CompoundTag();
            tag.putUUID("Enterprise", entry.getKey());
            tag.putUUID("Manager", entry.getValue());
            tag.putString("Name", managerNames.getOrDefault(entry.getKey(), ""));
            list.add(tag);
        }
        root.put("Managers", list);
        return root;
    }
}
