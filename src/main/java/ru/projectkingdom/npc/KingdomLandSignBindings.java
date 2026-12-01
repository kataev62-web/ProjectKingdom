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
 * A land sign is bound to one concrete plot.
 *
 * <p>The binding is stored with the world: the sign keeps pointing at the same
 * parcel even when the owner of the parcel changes later. The coordinates of
 * the parcel, its borders, its area and its status are always taken from the
 * authoritative civic registry, never from the client.
 */
public final class KingdomLandSignBindings extends SavedData {
    private static final String KEY="kingdom_land_sign_bindings_v1";
    public record Binding(String dimension,int blockX,int blockY,int blockZ,int chunkX,int chunkZ,UUID townId) {
        public String label(){return "чанк "+chunkX+", "+chunkZ;}
        public int minBlockX(){return chunkX<<4;}
        public int maxBlockX(){return (chunkX<<4)+15;}
        public int minBlockZ(){return chunkZ<<4;}
        public int maxBlockZ(){return (chunkZ<<4)+15;}
        public int area(){return 16*16;}
    }
    private final Map<String,Binding> bindings=new LinkedHashMap<>();

    public static KingdomLandSignBindings get(MinecraftServer server){
        return server.overworld().getDataStorage()
                .computeIfAbsent(KingdomLandSignBindings::load,KingdomLandSignBindings::new,KEY);
    }
    private static String key(String dimension,int bx,int by,int bz){
        return dimension+"|"+bx+"|"+by+"|"+bz;
    }
    public Binding bindingFor(String dimension,int bx,int by,int bz){
        if(dimension==null)return null;
        return bindings.get(key(dimension,bx,by,bz));
    }
    /** Binds a sign to the parcel it stands in. Never rebinds an existing sign. */
    public Binding bind(String dimension,int bx,int by,int bz,int chunkX,int chunkZ,UUID townId){
        if(dimension==null||townId==null)return null;
        String k=key(dimension,bx,by,bz);
        Binding prior=bindings.get(k);
        if(prior!=null)return prior;
        Binding value=new Binding(dimension,bx,by,bz,chunkX,chunkZ,townId);
        bindings.put(k,value);setDirty();return value;
    }
    public void unbind(String dimension,int bx,int by,int bz){
        if(bindings.remove(key(dimension,bx,by,bz))!=null)setDirty();
    }
    public int size(){return bindings.size();}

    private static KingdomLandSignBindings load(CompoundTag root){
        var data=new KingdomLandSignBindings();
        ListTag rows=root.getList("Signs",Tag.TAG_COMPOUND);
        for(int i=0;i<rows.size();i++){
            CompoundTag tag=rows.getCompound(i);
            if(!tag.hasUUID("Town"))continue;
            String dimension=tag.getString("Dimension");
            if(dimension.isBlank())continue;
            data.bindings.put(key(dimension,tag.getInt("X"),tag.getInt("Y"),tag.getInt("Z")),
                    new Binding(dimension,tag.getInt("X"),tag.getInt("Y"),tag.getInt("Z"),
                            tag.getInt("ChunkX"),tag.getInt("ChunkZ"),tag.getUUID("Town")));
        }
        return data;
    }
    @Override public CompoundTag save(CompoundTag root){
        ListTag rows=new ListTag();
        for(Binding value:bindings.values()){
            CompoundTag tag=new CompoundTag();
            tag.putString("Dimension",value.dimension());
            tag.putInt("X",value.blockX());tag.putInt("Y",value.blockY());tag.putInt("Z",value.blockZ());
            tag.putInt("ChunkX",value.chunkX());tag.putInt("ChunkZ",value.chunkZ());
            tag.putUUID("Town",value.townId());
            rows.add(tag);
        }
        root.put("Signs",rows);return root;
    }
}
