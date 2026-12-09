package ru.projectkingdom.justice;

import java.util.*;
import net.minecraft.nbt.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

/** References to MCA's authoritative case IDs; no duplicate sentence or reputation mutation. */
public final class JusticeEvidenceData extends SavedData {
    public record Link(UUID town,UUID id,UUID defendant,String type){}
    private final Map<UUID,Link> links=new LinkedHashMap<>();
    public static JusticeEvidenceData get(MinecraftServer server){
        return server.overworld().getDataStorage().computeIfAbsent(JusticeEvidenceData::load,JusticeEvidenceData::new,"kingdom_justice_links");
    }
    public boolean link(UUID town,UUID id,UUID defendant,String type){
        if(town==null||id==null||defendant==null||type==null||type.length()>128||links.containsKey(id))return false;
        links.put(id,new Link(town,id,defendant,type));setDirty();return true;
    }
    public List<Link> page(UUID town,int offset){
        return links.values().stream().filter(l->l.town().equals(town)).skip(Math.max(0,offset)*8L).limit(8).toList();
    }
    public static JusticeEvidenceData load(CompoundTag tag){
        var data=new JusticeEvidenceData();ListTag rows=tag.getList("Links",Tag.TAG_COMPOUND);
        for(int i=0;i<rows.size();i++){
            var row=rows.getCompound(i);
            if(row.hasUUID("Town")&&row.hasUUID("Id")&&row.hasUUID("Defendant"))data.link(row.getUUID("Town"),row.getUUID("Id"),row.getUUID("Defendant"),row.getString("Type"));
        }
        return data;
    }
    @Override public CompoundTag save(CompoundTag tag){
        ListTag rows=new ListTag();for(Link link:links.values()){
            var row=new CompoundTag();row.putUUID("Town",link.town());row.putUUID("Id",link.id());row.putUUID("Defendant",link.defendant());row.putString("Type",link.type());rows.add(row);
        }tag.put("Links",rows);return tag;
    }
}
