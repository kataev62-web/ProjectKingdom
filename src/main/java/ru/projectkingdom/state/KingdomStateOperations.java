package ru.projectkingdom.state;

import java.util.*;
import net.minecraft.nbt.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

/** Political agreements and military register. No balance or virtual inventory is stored here. */
public final class KingdomStateOperations extends SavedData {
    public enum Decision { PENDING, ACCEPTED, REJECTED }
    public record Treaty(UUID id, UUID from, UUID to, KingdomStateData.Relation before,
                         KingdomStateData.Relation after, long reparations, UUID cession,
                         Decision decision, long time) {}
    public record Invitation(UUID id, UUID state, UUID town, Decision decision) {}
    public record Shipment(UUID obligation, UUID carrier, UUID source, UUID destination, UUID cart, boolean dispatched, boolean delivered) {}
    public record Army(UUID id, UUID state, String name, UUID commander) {}
    public record Regiment(UUID id, UUID army, String name, UUID commander, long wage) {}
    public record Soldier(UUID player, UUID regiment, long paidAt, boolean prisoner, boolean lost) {}
    public record Supply(UUID regiment, String dimension, long pos) {}
    public record Battle(UUID id, UUID army, UUID enemy, String description, List<UUID> losses,
                         List<UUID> prisoners, UUID occupiedTown, long time) {
        public Battle { losses = List.copyOf(losses); prisoners = List.copyOf(prisoners); }
    }
    private final Map<UUID,Treaty> treaties = new LinkedHashMap<>();
    private final Map<UUID,Invitation> invitations = new LinkedHashMap<>();
    private final Map<UUID,Shipment> shipments = new LinkedHashMap<>();
    private final Map<UUID,Army> armies = new LinkedHashMap<>();
    private final Map<UUID,Regiment> regiments = new LinkedHashMap<>();
    private final Map<UUID,Soldier> soldiers = new LinkedHashMap<>();
    private final Map<UUID,Supply> supplies = new LinkedHashMap<>();
    private final Map<UUID,Battle> battles = new LinkedHashMap<>();
    public static KingdomStateOperations get(MinecraftServer s) {
        return s.overworld().getDataStorage().computeIfAbsent(KingdomStateOperations::load, KingdomStateOperations::new, "kingdom_state_operations_v1");
    }
    public List<Treaty> treaties(){return List.copyOf(treaties.values());}
    public List<Invitation> invitations(){return List.copyOf(invitations.values());}
    public List<Shipment> shipments(){return List.copyOf(shipments.values());}
    public List<Army> armies(){return List.copyOf(armies.values());}
    public List<Regiment> regiments(){return List.copyOf(regiments.values());}
    public List<Soldier> soldiers(){return List.copyOf(soldiers.values());}
    public List<Battle> battles(){return List.copyOf(battles.values());}
    public Treaty treaty(UUID id){return treaties.get(id);}
    public Invitation invitation(UUID id){return invitations.get(id);}
    public Shipment shipment(UUID id){return shipments.get(id);}
    public Army army(UUID id){return armies.get(id);}
    public Regiment regiment(UUID id){return regiments.get(id);}
    public Soldier soldier(UUID id){return soldiers.get(id);}
    public Supply supply(UUID id){return supplies.get(id);}
    void put(Treaty t){treaties.put(t.id(),t);setDirty();}
    void put(Invitation t){invitations.put(t.id(),t);setDirty();}
    void put(Shipment t){shipments.put(t.obligation(),t);setDirty();}
    void put(Army t){armies.put(t.id(),t);setDirty();}
    void put(Regiment t){regiments.put(t.id(),t);setDirty();}
    void put(Soldier t){soldiers.put(t.player(),t);setDirty();}
    void put(Supply t){supplies.put(t.regiment(),t);setDirty();}
    void put(Battle t){battles.put(t.id(),t);setDirty();}
    boolean hasBattle(UUID id){return battles.containsKey(id);}
    public long strength(UUID regiment){return soldiers.values().stream().filter(s->s.regiment().equals(regiment)&&!s.lost()&&!s.prisoner()).count();}
    boolean applyBattle(Battle b) {
        if(b==null||hasBattle(b.id())||army(b.army())==null||b.losses().size()+b.prisoners().size()>4096)return false;
        Set<UUID> seen=new HashSet<>();
        for(var id:java.util.stream.Stream.concat(b.losses().stream(),b.prisoners().stream()).toList()){
            var s=soldier(id); var r=s==null?null:regiment(s.regiment());
            if(!seen.add(id)||s==null||s.lost()||s.prisoner()||r==null||!r.army().equals(b.army()))return false;
        }
        for(UUID id:b.losses()){var s=soldier(id);put(new Soldier(id,s.regiment(),s.paidAt(),false,true));}
        for(UUID id:b.prisoners()){var s=soldier(id);put(new Soldier(id,s.regiment(),s.paidAt(),true,false));}
        put(b);return true;
    }
    private static CompoundTag row(Object... values){
        CompoundTag t=new CompoundTag();
        for(int i=0;i<values.length;i+=2){String k=(String)values[i];Object v=values[i+1];
            if(v instanceof UUID id)t.putUUID(k,id);
            else if(v instanceof Long l)t.putLong(k,l);
            else if(v instanceof Boolean b)t.putBoolean(k,b);
            else if(v instanceof Enum<?> e)t.putString(k,e.name());
            else if(v instanceof String s)t.putString(k,s);
        }return t;
    }
    private static UUID nullable(CompoundTag t,String key){return t.hasUUID(key)?t.getUUID(key):null;}
    private static ListTag ids(List<UUID> ids){ListTag l=new ListTag();for(UUID id:ids)l.add(row("id",id));return l;}
    private static List<UUID> ids(CompoundTag t,String k){List<UUID> list=new ArrayList<>();for(Tag tag:t.getList(k,Tag.TAG_COMPOUND))list.add(((CompoundTag)tag).getUUID("id"));return list;}
    private static <T> void saveRows(CompoundTag root,String key,Collection<T> entries,java.util.function.Function<T,CompoundTag> encoder){
        ListTag l=new ListTag();entries.forEach(e->l.add(encoder.apply(e)));root.put(key,l);
    }
    private static void readRows(CompoundTag root,String key,java.util.function.Consumer<CompoundTag> decoder){
        for(Tag tag:root.getList(key,Tag.TAG_COMPOUND))try{decoder.accept((CompoundTag)tag);}catch(IllegalArgumentException ignored){/* malformed row */}
    }
    @Override public CompoundTag save(CompoundTag root){
        saveRows(root,"Treaties",treaties.values(),t->row("id",t.id(),"from",t.from(),"to",t.to(),"before",t.before(),"after",t.after(),"money",t.reparations(),"town",t.cession(),"decision",t.decision(),"time",t.time()));
        saveRows(root,"Invitations",invitations.values(),t->row("id",t.id(),"state",t.state(),"town",t.town(),"decision",t.decision()));
        saveRows(root,"Shipments",shipments.values(),t->row("id",t.obligation(),"carrier",t.carrier(),"source",t.source(),"dest",t.destination(),"cart",t.cart(),"sent",t.dispatched(),"done",t.delivered()));
        saveRows(root,"Armies",armies.values(),t->row("id",t.id(),"state",t.state(),"name",t.name(),"commander",t.commander()));
        saveRows(root,"Regiments",regiments.values(),t->row("id",t.id(),"army",t.army(),"name",t.name(),"commander",t.commander(),"wage",t.wage()));
        saveRows(root,"Soldiers",soldiers.values(),t->row("id",t.player(),"regiment",t.regiment(),"paid",t.paidAt(),"prisoner",t.prisoner(),"lost",t.lost()));
        saveRows(root,"Supplies",supplies.values(),t->row("id",t.regiment(),"dimension",t.dimension(),"pos",t.pos()));
        saveRows(root,"Battles",battles.values(),t->{var n=row("id",t.id(),"army",t.army(),"enemy",t.enemy(),"text",t.description(),"town",t.occupiedTown(),"time",t.time());n.put("losses",ids(t.losses()));n.put("prisoners",ids(t.prisoners()));return n;});
        return root;
    }
    public static KingdomStateOperations load(CompoundTag root){
        var d=new KingdomStateOperations();
        readRows(root,"Treaties",t->d.put(new Treaty(t.getUUID("id"),t.getUUID("from"),t.getUUID("to"),KingdomStateData.Relation.valueOf(t.getString("before")),KingdomStateData.Relation.valueOf(t.getString("after")),t.getLong("money"),nullable(t,"town"),Decision.valueOf(t.getString("decision")),t.getLong("time"))));
        readRows(root,"Invitations",t->d.put(new Invitation(t.getUUID("id"),t.getUUID("state"),t.getUUID("town"),Decision.valueOf(t.getString("decision")))));
        readRows(root,"Shipments",t->d.put(new Shipment(t.getUUID("id"),t.getUUID("carrier"),t.getUUID("source"),t.getUUID("dest"),nullable(t,"cart"),t.getBoolean("sent"),t.getBoolean("done"))));
        readRows(root,"Armies",t->d.put(new Army(t.getUUID("id"),t.getUUID("state"),t.getString("name"),t.getUUID("commander"))));
        readRows(root,"Regiments",t->d.put(new Regiment(t.getUUID("id"),t.getUUID("army"),t.getString("name"),t.getUUID("commander"),t.getLong("wage"))));
        readRows(root,"Soldiers",t->d.put(new Soldier(t.getUUID("id"),t.getUUID("regiment"),t.getLong("paid"),t.getBoolean("prisoner"),t.getBoolean("lost"))));
        readRows(root,"Supplies",t->d.put(new Supply(t.getUUID("id"),t.getString("dimension"),t.getLong("pos"))));
        readRows(root,"Battles",t->d.put(new Battle(t.getUUID("id"),t.getUUID("army"),t.getUUID("enemy"),t.getString("text"),ids(t,"losses"),ids(t,"prisoners"),nullable(t,"town"),t.getLong("time"))));
        d.setDirty(false);return d;
    }
}
