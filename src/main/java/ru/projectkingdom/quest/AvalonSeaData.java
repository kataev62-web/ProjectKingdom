package ru.projectkingdom.quest;

import java.util.*;
import net.minecraft.nbt.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.Vec3;

/** A single configured training route; each active voyage retains its original manifest and route. */
public final class AvalonSeaData extends SavedData {
    public record Route(UUID source, UUID destination, UUID owner, String item, int count, long fee) {
        public Route {
            Objects.requireNonNull(source);Objects.requireNonNull(destination);Objects.requireNonNull(owner);
            if(source.equals(destination)||item==null||item.isBlank()||count<1||count>64||fee<1||fee>10000)throw new IllegalArgumentException("route");
        }
    }
    public static final class Voyage {
        public final Route route;public final UUID boat;public final CompoundTag manifest;
        private double distance;private boolean done;
        private transient Vec3 last;
        private Voyage(Route route,UUID boat,CompoundTag manifest){this.route=route;this.boat=boat;this.manifest=manifest.copy();}
        public boolean done(){return done;}public double distance(){return distance;}
    }
    private Route route;
    private final Map<UUID,Voyage> voyages=new HashMap<>();
    public static AvalonSeaData get(MinecraftServer s){return s.overworld().getDataStorage().computeIfAbsent(AvalonSeaData::load,AvalonSeaData::new,"kingdom_avalon_sea_v1");}
    public Route route(){return route;}public void configure(Route r){route=r;setDirty();}
    public Voyage voyage(UUID p){return voyages.get(p);}
    public boolean start(UUID p,UUID boat,CompoundTag manifest){if(route==null||voyages.containsKey(p)||voyages.values().stream().anyMatch(v->!v.done&&v.boat.equals(boat)))return false;voyages.put(p,new Voyage(route,boat,manifest));setDirty();return true;}
    public void sample(UUID p,UUID boat,Vec3 position){
        var v=voyages.get(p);if(v==null||v.done)return;
        if(!v.boat.equals(boat)||position==null){v.last=null;return;}
        if(v.last!=null){double delta=Math.hypot(position.x-v.last.x,position.z-v.last.z);if(delta<=32&&delta>0){v.distance=Math.min(100000,v.distance+delta);setDirty();}}
        v.last=position;
    }
    public boolean ready(UUID p){var v=voyages.get(p);return v!=null&&!v.done&&v.distance>=64;}
    public boolean finish(UUID p){if(!ready(p))return false;voyages.get(p).done=true;setDirty();return true;}
    private static CompoundTag saveRoute(Route r){var t=new CompoundTag();t.putUUID("source",r.source);t.putUUID("destination",r.destination);t.putUUID("owner",r.owner);t.putString("item",r.item);t.putInt("count",r.count);t.putLong("fee",r.fee);return t;}
    private static Route readRoute(CompoundTag t){return new Route(t.getUUID("source"),t.getUUID("destination"),t.getUUID("owner"),t.getString("item"),t.getInt("count"),t.getLong("fee"));}
    @Override public CompoundTag save(CompoundTag t){
        if(route!=null)t.put("route",saveRoute(route));var list=new ListTag();
        for(var e:voyages.entrySet()){var v=e.getValue();var row=new CompoundTag();row.putUUID("player",e.getKey());row.putUUID("boat",v.boat);row.put("route",saveRoute(v.route));row.put("manifest",v.manifest.copy());row.putDouble("distance",v.distance);row.putBoolean("done",v.done);list.add(row);}t.put("voyages",list);return t;
    }
    public static AvalonSeaData load(CompoundTag t){
        var d=new AvalonSeaData();if(t.contains("route"))try{d.route=readRoute(t.getCompound("route"));}catch(IllegalArgumentException ignored){}
        for(var tag:t.getList("voyages",Tag.TAG_COMPOUND))try{var row=(CompoundTag)tag;var v=new Voyage(readRoute(row.getCompound("route")),row.getUUID("boat"),row.getCompound("manifest"));v.distance=Math.max(0,Math.min(100000,row.getDouble("distance")));v.done=row.getBoolean("done");d.voyages.put(row.getUUID("player"),v);}catch(IllegalArgumentException ignored){}
        return d;
    }
}
