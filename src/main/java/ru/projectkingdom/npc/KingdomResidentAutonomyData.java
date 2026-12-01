package ru.projectkingdom.npc;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.nbt.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

/** Decisions and explicit owner mandates; never a money or property ledger. */
public final class KingdomResidentAutonomyData extends SavedData {
    private static final String KEY = "kingdom_resident_autonomy_v1";
    public record Mandate(UUID owner, UUID manager, long dailyPayrollLimit, long offeredDailyWage, int workers) {
        public Mandate {
            if (owner == null || manager == null || dailyPayrollLimit < 0 || dailyPayrollLimit > 1_000_000
                    || offeredDailyWage < 1 || offeredDailyWage > 10_000 || workers < 0 || workers > 64)
                throw new IllegalArgumentException("Invalid manager mandate");
        }
    }
    private final Map<UUID, Long> attempts = new LinkedHashMap<>();
    private final Map<UUID, String> reasons = new LinkedHashMap<>();
    private final Map<UUID, Mandate> mandates = new LinkedHashMap<>();
    public static KingdomResidentAutonomyData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(
                KingdomResidentAutonomyData::load, KingdomResidentAutonomyData::new, KEY);
    }
    /** Mark before acting. A failed daily decision is not replayed after reload. */
    public boolean begin(UUID resident, long day) {
        if (resident == null || day < 0 || attempts.getOrDefault(resident, -1L) >= day) return false;
        attempts.put(resident, day); setDirty(); return true;
    }
    public String reason(UUID resident) { return reasons.getOrDefault(resident, ""); }
    public void reason(UUID resident, String reason) {
        String bounded = reason == null ? "" : reason.substring(0, Math.min(256, reason.length()));
        if (!bounded.equals(reasons.put(resident, bounded))) setDirty();
    }
    public Mandate mandate(UUID enterprise) { return mandates.get(enterprise); }
    void mandate(UUID enterprise, Mandate mandate) {
        if (mandate == null) mandates.remove(enterprise); else mandates.put(enterprise, mandate);
        setDirty();
    }
    public static KingdomResidentAutonomyData load(CompoundTag root) {
        var data = new KingdomResidentAutonomyData();
        for (Tag raw : root.getList("Residents", Tag.TAG_COMPOUND)) {
            var tag = (CompoundTag) raw;
            if (!tag.hasUUID("Id")) continue;
            UUID id = tag.getUUID("Id");
            data.attempts.put(id, tag.getLong("Day"));
            data.reason(id, tag.getString("Reason"));
        }
        for (Tag raw : root.getList("Mandates", Tag.TAG_COMPOUND)) {
            var tag = (CompoundTag) raw;
            if (!tag.hasUUID("Enterprise") || !tag.hasUUID("Manager") || !tag.hasUUID("Owner")) continue;
            try {
                data.mandates.put(tag.getUUID("Enterprise"), new Mandate(tag.getUUID("Owner"), tag.getUUID("Manager"),
                        tag.getLong("Budget"), tag.getLong("Wage"), tag.getInt("Workers")));
            } catch (IllegalArgumentException invalid) { /* old/corrupt mandate grants no authority */ }
        }
        return data;
    }
    @Override public CompoundTag save(CompoundTag root) {
        var residents = new ListTag();
        attempts.forEach((id, day) -> {
            var tag = new CompoundTag(); tag.putUUID("Id", id); tag.putLong("Day", day);
            tag.putString("Reason", reason(id)); residents.add(tag);
        });
        root.put("Residents", residents);
        var entries = new ListTag();
        mandates.forEach((id, mandate) -> {
            var tag = new CompoundTag(); tag.putUUID("Enterprise", id); tag.putUUID("Manager", mandate.manager()); tag.putUUID("Owner", mandate.owner());
            tag.putLong("Budget", mandate.dailyPayrollLimit()); tag.putLong("Wage", mandate.offeredDailyWage());
            tag.putInt("Workers", mandate.workers()); entries.add(tag);
        });
        root.put("Mandates", entries); return root;
    }
}
