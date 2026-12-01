package ru.projectkingdom.npc;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

/** One owner-validated survey order and last local result per mine. */
public final class KingdomGeologistSurveys extends SavedData {
    public record Request(String dimension,BlockPos rock,BlockPos approach,int floor) {}
    public record Result(Request request,long tick,Map<String,String> ores,String direction) {}
    private final Map<UUID,Request> requests=new HashMap<>();
    private final Map<UUID,Result> results=new HashMap<>();
    public static KingdomGeologistSurveys get(MinecraftServer server){
        return server.overworld().getDataStorage().computeIfAbsent(KingdomGeologistSurveys::load,KingdomGeologistSurveys::new,"kingdom_geologist_surveys_v1");
    }
    public Request request(UUID mine){return requests.get(mine);}
    public Result result(UUID mine){return results.get(mine);}
    /** Caller validates enterprise ownership. Approach is a real adjacent reachable mine cell. */
    public boolean request(UUID mine,Request request){
        if(mine==null||request==null||request.dimension()==null||request.rock()==null||request.approach()==null
            ||request.floor()<0||request.floor()>=KingdomMineSettings.MAX_LEVELS
            ||request.rock().distManhattan(request.approach())>2)return false;
        requests.put(mine,request);setDirty();return true;
    }
    public boolean due(UUID mine,long tick){
        Result old=results.get(mine);
        return old==null||tick<old.tick()||tick-old.tick()>=1200;
    }
    void record(UUID mine,long tick,Map<String,String> ores){
        // A single native sample cannot infer direction. Do not invent a bearing.
        results.put(mine,new Result(requests.get(mine),tick,Map.copyOf(ores),"UNKNOWN"));setDirty();
    }
    static KingdomGeologistSurveys load(CompoundTag root){
        var data=new KingdomGeologistSurveys();ListTag entries=root.getList("Mines",Tag.TAG_COMPOUND);
        for(int i=0;i<entries.size();i++){
            CompoundTag t=entries.getCompound(i);if(!t.hasUUID("Id"))continue;
            UUID id=t.getUUID("Id");Request r=readRequest(t.getCompound("Request"));
            if(!data.request(id,r))continue;
            if(t.contains("Result",Tag.TAG_COMPOUND)){
                CompoundTag result=t.getCompound("Result");var ores=new TreeMap<String,String>();
                CompoundTag values=result.getCompound("Ores");
                for(String key:values.getAllKeys())if(ores.size()<64)ores.put(key,values.getString(key));
                data.results.put(id,new Result(readRequest(result.getCompound("At")),result.getLong("Tick"),Map.copyOf(ores),"UNKNOWN"));
            }
        }return data;
    }
    private static Request readRequest(CompoundTag tag){return new Request(tag.getString("Dimension"),BlockPos.of(tag.getLong("Rock")),BlockPos.of(tag.getLong("Approach")),tag.getInt("Floor"));}
    private static CompoundTag writeRequest(Request r){var t=new CompoundTag();t.putString("Dimension",r.dimension());t.putLong("Rock",r.rock().asLong());t.putLong("Approach",r.approach().asLong());t.putInt("Floor",r.floor());return t;}
    @Override public CompoundTag save(CompoundTag root){
        var entries=new ListTag();
        for(var entry:requests.entrySet()){
            var t=new CompoundTag();t.putUUID("Id",entry.getKey());t.put("Request",writeRequest(entry.getValue()));
            Result result=results.get(entry.getKey());
            if(result!=null){var value=new CompoundTag();value.putLong("Tick",result.tick());value.put("At",writeRequest(result.request()));
                var ores=new CompoundTag();result.ores().forEach(ores::putString);value.put("Ores",ores);t.put("Result",value);}
            entries.add(t);
        }root.put("Mines",entries);return root;
    }
}
