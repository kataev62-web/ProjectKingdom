package ru.projectkingdom.npc;

import java.util.*;
import net.minecraft.nbt.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

/** Observed loaded work ticks, not another wage balance. Economic API remains authoritative. */
public final class KingdomResidentAttendance extends SavedData {
    private final Map<UUID,Long> totals=new HashMap<>();
    private final Map<UUID,Long> observations=new HashMap<>();
    public static KingdomResidentAttendance get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(KingdomResidentAttendance::load,
            KingdomResidentAttendance::new,"kingdom_resident_attendance_v1");
    }
    public long ticks(UUID id){return totals.getOrDefault(id,0L);}
    /** Work completion from a server-verified one-shot profession task. */
    public void recordCompletedWork(UUID id,long workTicks){
        if(id==null||workTicks<=0)return;
        long total=ticks(id);totals.put(id,total>Long.MAX_VALUE-workTicks?Long.MAX_VALUE:total+workTicks);setDirty();
    }
    public void forget(UUID id){observations.remove(id);}
    public void observe(UUID id,long tick,boolean working) {
        Long previous=working?observations.put(id,tick):observations.remove(id);
        if(!working || previous==null || tick<=previous || tick-previous>40) return;
        long total=ticks(id),delta=tick-previous;
        totals.put(id,total>Long.MAX_VALUE-delta?Long.MAX_VALUE:total+delta);setDirty();
    }
    public static KingdomResidentAttendance load(CompoundTag root) {
        var data=new KingdomResidentAttendance();
        for(Tag item:root.getList("Residents",Tag.TAG_COMPOUND)) {
            var tag=(CompoundTag)item;
            if(tag.hasUUID("Id"))data.totals.put(tag.getUUID("Id"),Math.max(0,tag.getLong("Ticks")));
        }
        return data;
    }
    @Override public CompoundTag save(CompoundTag root) {
        var rows=new ListTag();totals.forEach((id,ticks)->{var tag=new CompoundTag();tag.putUUID("Id",id);
            tag.putLong("Ticks",ticks);rows.add(tag);});root.put("Residents",rows);return root;
    }
}
