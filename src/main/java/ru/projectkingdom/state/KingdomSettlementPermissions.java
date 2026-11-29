package ru.projectkingdom.state;

import java.util.ArrayList;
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
 * Разрешения на основание поселения рядом с городом или государством.
 *
 * <p>Разрешение выдаёт администрация ближайшего города и действует до
 * указанного времени. Без разрешения поселение рядом с городом основать
 * нельзя; на достаточном удалении разрешение не требуется, но обязанность
 * выплаты дани сохраняется.
 */
public final class KingdomSettlementPermissions extends SavedData {
    public static final String KEY = "kingdom_settlement_permissions_v1";

    /** Разрешение на основание поселения. */
    public record Permission(UUID id, UUID issuer, UUID holder, String dimension,
                             int chunkX, int chunkZ, long expiresAt, long issuedAt) {
        public boolean valid(long now) { return now < expiresAt; }
        public boolean matches(UUID actor, String dim, int x, int z) {
            return holder.equals(actor) && dimension.equals(dim)
                    && chunkX == x && chunkZ == z;
        }
    }

    private final Map<UUID, Permission> permissions = new LinkedHashMap<>();

    public static KingdomSettlementPermissions get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(
                KingdomSettlementPermissions::load, KingdomSettlementPermissions::new, KEY);
    }

    public Permission permission(UUID id) { return id == null ? null : permissions.get(id); }

    /** Выдача разрешения: только на указанную точку и только на срок. */
    public Permission issue(UUID issuer, UUID holder, String dimension, int chunkX, int chunkZ,
                            long issuedAt, long durationMillis) {
        if (issuer == null || holder == null || dimension == null) return null;
        if (durationMillis <= 0 || durationMillis > 30L * 24 * 60 * 60 * 1000L) return null;
        UUID id = UUID.randomUUID();
        Permission permission = new Permission(id, issuer, holder, dimension, chunkX, chunkZ,
                issuedAt + durationMillis, issuedAt);
        permissions.put(id, permission);
        setDirty();
        return permission;
    }

    /** Действующее разрешение для точки. */
    public Permission validFor(UUID actor, String dimension, int chunkX, int chunkZ, long now) {
        for (Permission permission : permissions.values())
            if (permission.valid(now) && permission.matches(actor, dimension, chunkX, chunkZ))
                return permission;
        return null;
    }

    /** Отзыв разрешения. */
    public boolean revoke(UUID id) {
        if (id == null || permissions.remove(id) == null) return false;
        setDirty();
        return true;
    }

    /** Удаление истёкших разрешений: выполняется по таймеру, не по тику мира. */
    public int expire(long now) {
        List<UUID> expired = new ArrayList<>();
        for (var entry : permissions.entrySet())
            if (!entry.getValue().valid(now)) expired.add(entry.getKey());
        for (UUID id : expired) permissions.remove(id);
        if (!expired.isEmpty()) setDirty();
        return expired.size();
    }

    public List<Permission> all() { return List.copyOf(permissions.values()); }

    public static KingdomSettlementPermissions load(CompoundTag root) {
        KingdomSettlementPermissions data = new KingdomSettlementPermissions();
        ListTag rows = root.getList("Permissions", Tag.TAG_COMPOUND);
        for (int i = 0; i < rows.size(); i++) {
            CompoundTag row = rows.getCompound(i);
            if (!row.hasUUID("Id") || !row.hasUUID("Holder")) continue;
            data.permissions.put(row.getUUID("Id"), new Permission(row.getUUID("Id"),
                    row.hasUUID("Issuer") ? row.getUUID("Issuer") : null, row.getUUID("Holder"),
                    row.getString("Dimension"), row.getInt("X"), row.getInt("Z"),
                    row.getLong("ExpiresAt"), row.getLong("IssuedAt")));
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag root) {
        ListTag rows = new ListTag();
        for (Permission permission : permissions.values()) {
            CompoundTag row = new CompoundTag();
            row.putUUID("Id", permission.id());
            if (permission.issuer() != null) row.putUUID("Issuer", permission.issuer());
            row.putUUID("Holder", permission.holder());
            row.putString("Dimension", permission.dimension());
            row.putInt("X", permission.chunkX());
            row.putInt("Z", permission.chunkZ());
            row.putLong("ExpiresAt", permission.expiresAt());
            row.putLong("IssuedAt", permission.issuedAt());
            rows.add(row);
        }
        root.put("Permissions", rows);
        return root;
    }
}
