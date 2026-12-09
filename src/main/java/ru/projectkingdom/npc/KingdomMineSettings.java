package ru.projectkingdom.npc;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

/** One server-authoritative starting route per mine enterprise, not per NPC. */
public final class KingdomMineSettings extends SavedData {
    private static final String KEY="kingdom_mine_routes_v1";

    public enum Start { FORWARD("Вперёд"), DOWN("Сразу вниз");
        private final String label;
        Start(String label){this.label=label;}
        public String label(){return label;}
    }

    public record Shaft(int minX,int maxX,int minZ,int maxZ,int surfaceY,String dimension) {
        public int width(){return maxX-minX+1;}
        public int length(){return maxZ-minZ+1;}
        public boolean contains(BlockPos pos){
            return pos.getX()>=minX&&pos.getX()<=maxX
                &&pos.getZ()>=minZ&&pos.getZ()<=maxZ;
        }
    }

    public enum Heading {
        NORTH("Север",Direction.NORTH), EAST("Восток",Direction.EAST),
        SOUTH("Юг",Direction.SOUTH), WEST("Запад",Direction.WEST);
        private final String label;
        private final Direction direction;
        Heading(String label,Direction direction){this.label=label;this.direction=direction;}
        public String label(){return label;}
        public Direction direction(){return direction;}
        public Heading next(){return values()[(ordinal()+1)%values().length];}
    }

    public static final int LEVEL_INTERVAL=5;
    public static final int MAX_LEVELS=32;
    private int[] tierLimits={5,10,15};
    public int floorLimit(int tier){return tierLimits[Math.max(0,Math.min(2,tier-1))];}
    public boolean configureTierLimits(int first,int second,int third){
        if(first!=5||second<first||third<second||third>MAX_LEVELS)return false;
        tierLimits=new int[]{first,second,third};setDirty();return true;
    }
    public static int floorAtDepth(int depth){return depth<LEVEL_INTERVAL?-1:depth/LEVEL_INTERVAL-1;}
    public record Tunnel(UUID id,BlockPos origin,int floor,Heading heading,int width,int height,int length) {
        public boolean valid(){return id!=null&&origin!=null&&heading!=null&&floor>=0&&floor<MAX_LEVELS
            &&width>=3&&width<=9&&height>=3&&height<=9&&length>=1&&length<=64;}
    }
    private final Map<UUID,java.util.List<Tunnel>> tunnels=new HashMap<>();
    public java.util.List<Tunnel> tunnels(UUID mine){return java.util.List.copyOf(tunnels.getOrDefault(mine,java.util.List.of()));}
    /** Owner/territory and existing-origin checks belong to the server operation. */
    public boolean addTunnel(UUID mine,Tunnel tunnel,int tier){
        if(mine==null||tunnel==null||!tunnel.valid()||tunnel.floor()>=floorLimit(tier))return false;
        var list=tunnels.computeIfAbsent(mine,k->new java.util.ArrayList<>());
        if(list.size()>=32||list.stream().anyMatch(t->t.id().equals(tunnel.id())))return false;
        list.add(tunnel);setDirty();return true;
    }
    private final Map<UUID,Integer> shaftLayers=new HashMap<>();
    private final Map<UUID,Map<UUID,Integer>> tunnelProgress=new HashMap<>();
    public int shaftLayer(UUID mine){return shaftLayers.getOrDefault(mine,0);}
    public int tunnelDistance(UUID mine,UUID route){return tunnelProgress.getOrDefault(mine,java.util.Map.of()).getOrDefault(route,0);}
    public void advanceShaftLayer(UUID mine,int layer){
        if(mine!=null&&layer>shaftLayer(mine)&&layer<=MAX_LEVELS*LEVEL_INTERVAL+1){shaftLayers.put(mine,layer);setDirty();}
    }
    public void advanceTunnel(UUID mine,UUID route,int distance){
        if(mine!=null&&route!=null&&distance>tunnelDistance(mine,route)&&distance<=64){
            tunnelProgress.computeIfAbsent(mine,k->new HashMap<>()).put(route,distance);setDirty();
        }
    }
    private final Map<UUID,Integer> levelCounts=new HashMap<>();
    private final Map<UUID,Heading> headings=new HashMap<>();
    /** Direction of the galleries started after the first excavation. */
    private final Map<UUID,Heading> galleryHeadings=new HashMap<>();
    /** The floor the owner selected for the next gallery. */
    private final Map<UUID,Integer> tunnelFloors=new HashMap<>();
    public int levels(UUID mine){return levelCounts.getOrDefault(mine,5);}
    public Heading heading(UUID mine){return headings.getOrDefault(mine,Heading.NORTH);}
    /** The direction used for every new gallery of a running mine. */
    public Heading galleryHeading(UUID mine){
        return galleryHeadings.getOrDefault(mine,heading(mine));
    }
    public boolean chooseGalleryHeading(UUID mine,Heading value){
        if(mine==null||value==null)return false;
        if(!galleryHeadings.containsKey(mine)&&heading(mine)==value)return true;
        galleryHeadings.put(mine,value);setDirty();return true;
    }
    /** The floor selected for the next gallery of a running mine. */
    public int tunnelFloor(UUID mine){return tunnelFloors.getOrDefault(mine,0);}
    public boolean chooseTunnelFloor(UUID mine,int floor){
        if(mine==null||floor<0||floor>=levels(mine))return false;
        tunnelFloors.put(mine,floor);setDirty();return true;
    }
    /** Cycles the selected gallery floor inside the unlocked levels. */
    public int cycleTunnelFloor(UUID mine){
        int levels=Math.max(1,levels(mine));
        int next=(tunnelFloor(mine)+1)%levels;
        if(chooseTunnelFloor(mine,next))return next;
        return tunnelFloor(mine);
    }
    public boolean chooseLevels(UUID mine,int value){
        return chooseLevels(mine,value,1);
    }
    public boolean chooseLevels(UUID mine,int value,int tier){
        if(mine==null||started(mine)||value<1||value>floorLimit(tier))return false;
        levelCounts.put(mine,value);setDirty();return true;
    }
    /** Enterprise upgrade may extend a live shaft but cannot move or shrink it. */
    public boolean expandLevels(UUID mine,int value,int tier){
        if(mine==null||value<=levels(mine)||value>floorLimit(tier))return false;
        levelCounts.put(mine,value);setDirty();return true;
    }
    public boolean chooseHeading(UUID mine,Heading value){
        if(mine==null||started(mine)||value==null)return false;
        headings.put(mine,value);setDirty();return true;
    }

    private final Map<UUID,Shaft> shafts=new HashMap<>();
    public Shaft shaft(UUID mine){return shafts.get(mine);}
    /** Min 7x7 for a walkable access lane; max 12x12 for bounded tick cost. */
    public boolean setShaft(UUID mine,Shaft area) {
        if(mine==null||area==null||started(mine)
                ||area.width()<7||area.length()<7
                ||area.width()>12||area.length()>12)return false;
        shafts.put(mine,area);setDirty();return true;
    }

    private final Map<UUID,Start> starts=new HashMap<>();
    private final java.util.Set<UUID> started=new java.util.HashSet<>();

    public static KingdomMineSettings get(MinecraftServer server){
        return server.overworld().getDataStorage().computeIfAbsent(
            KingdomMineSettings::load,KingdomMineSettings::new,KEY);
    }

    public Start start(UUID mine){return starts.getOrDefault(mine,Start.FORWARD);}
    public boolean started(UUID mine){return started.contains(mine);}

    /** Locks the route after the first actual mine excavation/placement. */
    public void markStarted(UUID mine){
        if(mine!=null && started.add(mine))setDirty();
    }

    /** Caller must validate owner and enterprise kind; cannot reroute an active mine. */
    public boolean choose(UUID mine,Start next){
        if(mine==null||next==null||started.contains(mine))return false;
        if(start(mine)!=next){starts.put(mine,next);setDirty();}
        return true;
    }

    static KingdomMineSettings load(CompoundTag root){
        var data=new KingdomMineSettings();
        int[] limits=root.getIntArray("TierLimits");
        if(limits.length==3)data.configureTierLimits(limits[0],limits[1],limits[2]);
        ListTag entries=root.getList("Mines",Tag.TAG_COMPOUND);
        for(int i=0;i<entries.size();i++){
            CompoundTag t=entries.getCompound(i);
            if(!t.hasUUID("Id"))continue;
            UUID id=t.getUUID("Id");
            data.advanceShaftLayer(id,t.getInt("ShaftLayer"));
            CompoundTag progress=t.getCompound("TunnelProgress");
            int read=0;
            for(String route:progress.getAllKeys()){
                if(read++>=32)break;
                try{data.advanceTunnel(id,UUID.fromString(route),progress.getInt(route));}catch(IllegalArgumentException ignored){}
            }
            if("DOWN".equals(t.getString("Start")))data.starts.put(id,Start.DOWN);
            int levels=t.contains("Levels",Tag.TAG_INT)?t.getInt("Levels"):3;
            if(levels>=1&&levels<=MAX_LEVELS)data.levelCounts.put(id,levels);
            try{data.headings.put(id,Heading.valueOf(t.getString("Heading")));}
            catch(IllegalArgumentException ignored){data.headings.put(id,Heading.NORTH);}
            if(t.contains("GalleryHeading",Tag.TAG_STRING)){
                try{data.galleryHeadings.put(id,Heading.valueOf(t.getString("GalleryHeading")));}
                catch(IllegalArgumentException ignored){}
            }
            if(t.contains("TunnelFloor",Tag.TAG_INT))data.tunnelFloors.put(id,Math.max(0,t.getInt("TunnelFloor")));
            ListTag routes=t.getList("Tunnels",Tag.TAG_COMPOUND);
            for(int j=0;j<Math.min(routes.size(),32);j++){
                CompoundTag r=routes.getCompound(j);
                try{if(r.hasUUID("Id")){
                    var route=new Tunnel(r.getUUID("Id"),BlockPos.of(r.getLong("Origin")),
                        r.getInt("Floor"),Heading.valueOf(r.getString("Heading")),r.getInt("Width"),r.getInt("Height"),r.getInt("Length"));
                    if(route.valid())data.tunnels.computeIfAbsent(id,k->new java.util.ArrayList<>()).add(route);
                }}
                catch(IllegalArgumentException ignored){}
            }
            if(t.getBoolean("Started"))data.started.add(id);
            if(t.contains("Shaft",Tag.TAG_COMPOUND)){
                CompoundTag s=t.getCompound("Shaft");
                var area=new Shaft(s.getInt("MinX"),s.getInt("MaxX"),
                    s.getInt("MinZ"),s.getInt("MaxZ"),
                    s.getInt("SurfaceY"),s.getString("Dimension"));
                if(area.width()>=7&&area.length()>=7&&area.width()<=12&&area.length()<=12)
                    data.shafts.put(id,area);
            }
        }
        return data;
    }

    @Override public CompoundTag save(CompoundTag root){
        root.putIntArray("TierLimits",tierLimits);
        ListTag entries=new ListTag();
        java.util.Set<UUID> ids=new java.util.HashSet<>(starts.keySet());
        ids.addAll(started);
        ids.addAll(shafts.keySet());
        ids.addAll(levelCounts.keySet());
        ids.addAll(headings.keySet());
        ids.addAll(galleryHeadings.keySet());
        ids.addAll(tunnelFloors.keySet());
        ids.addAll(tunnels.keySet());
        ids.addAll(shaftLayers.keySet());ids.addAll(tunnelProgress.keySet());
        for(UUID id:ids){
            CompoundTag tag=new CompoundTag();
            tag.putUUID("Id",id);
            tag.putInt("ShaftLayer",shaftLayer(id));
            CompoundTag progress=new CompoundTag();
            tunnelProgress.getOrDefault(id,java.util.Map.of()).forEach((route,distance)->progress.putInt(route.toString(),distance));
            tag.put("TunnelProgress",progress);
            tag.putString("Start",start(id).name());
            tag.putInt("Levels",levels(id));
            tag.putString("Heading",heading(id).name());
            if(galleryHeadings.containsKey(id))tag.putString("GalleryHeading",galleryHeadings.get(id).name());
            tag.putInt("TunnelFloor",tunnelFloor(id));
            tag.putBoolean("Started",started.contains(id));
            Shaft area=shafts.get(id);
            if(area!=null){
                CompoundTag s=new CompoundTag();
                s.putInt("MinX",area.minX());s.putInt("MaxX",area.maxX());
                s.putInt("MinZ",area.minZ());s.putInt("MaxZ",area.maxZ());
                s.putInt("SurfaceY",area.surfaceY());
                s.putString("Dimension",area.dimension());
                tag.put("Shaft",s);
            }
            ListTag routes=new ListTag();
            for(Tunnel tunnel:tunnels(id)){
                var r=new CompoundTag();r.putUUID("Id",tunnel.id());r.putLong("Origin",tunnel.origin().asLong());
                r.putInt("Floor",tunnel.floor());r.putString("Heading",tunnel.heading().name());
                r.putInt("Width",tunnel.width());r.putInt("Height",tunnel.height());r.putInt("Length",tunnel.length());routes.add(r);
            }
            tag.put("Tunnels",routes);
            entries.add(tag);
        }
        root.put("Mines",entries);
        return root;
    }
}
