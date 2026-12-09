package ru.projectkingdom.quest;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

/** One world-wide starter configuration and durable per-account assistance/work claims. */
public final class AvalonStartData extends SavedData {
    public record Point(String dimension,long pos) {
        public BlockPos block(){return BlockPos.of(pos);}
    }
    public enum Work {
        GENERAL(null), SMITH(AvalonQuestHooks.Fact.SMITH_ORDER), POTTERY(AvalonQuestHooks.Fact.POTTERY_ORDER),
        BAKERY(AvalonQuestHooks.Fact.BAKERY_ORDER), MINING(AvalonQuestHooks.Fact.MINING_ORDER),
        FARM(AvalonQuestHooks.Fact.FARM_ORDER), HERD(AvalonQuestHooks.Fact.HERD_ORDER), WOOD(AvalonQuestHooks.Fact.WOOD_ORDER);
        public final AvalonQuestHooks.Fact fact;
        Work(AvalonQuestHooks.Fact f){fact=f;}
    }
    public record Vacancy(UUID id,UUID enterprise,UUID owner, String item,int quantity,long copper,Work work) {
        public Vacancy {
            Objects.requireNonNull(id);Objects.requireNonNull(enterprise);Objects.requireNonNull(owner);Objects.requireNonNull(work);
            if(item==null||!item.matches("[a-z0-9_.-]+:[a-z0-9_./-]+")||quantity<1||quantity>64||copper<1||copper>10000)
                throw new IllegalArgumentException("vacancy");
        }
    }
    public enum Contract { ACTIVE, FINISHED }
    public enum Visit { HALL, BANK, MARKET }
    private Point spawn,bed;
    private UUID tavern;
    private boolean meals=true, lodging=true;
    private final Set<UUID> seen=new HashSet<>(), guests=new HashSet<>(), fed=new HashSet<>(), rested=new HashSet<>();
    private final Map<UUID,EnumSet<Visit>> visits=new HashMap<>();
    private final Map<UUID,Vacancy> vacancies=new LinkedHashMap<>();
    private final Map<UUID,Map<UUID,Contract>> contracts=new HashMap<>();
    private final List<Point> patrol=new ArrayList<>();
    private final Map<UUID,Integer> patrolProgress=new HashMap<>();
    public static AvalonStartData get(MinecraftServer server){
        return server.overworld().getDataStorage().computeIfAbsent(AvalonStartData::load,AvalonStartData::new,"kingdom_avalon_start_v1");
    }
    public Point spawn(){return spawn;} public Point bed(){return bed;} public UUID tavern(){return tavern;}
    public boolean meals(){return meals;} public boolean lodging(){return lodging;}
    public void spawn(Point p){spawn=p;setDirty();}
    public void bed(Point p){bed=p;setDirty();}
    public void tavern(UUID id){tavern=id;bed=null;setDirty();}
    public void assistance(boolean food,boolean night){meals=food;lodging=night;setDirty();}
    public boolean firstSeen(UUID id){if(seen.add(id)){setDirty();return true;}return false;}
    public boolean known(UUID id){return seen.contains(id)||guests.contains(id);}
    public boolean registered(UUID id){return guests.contains(id);}
    public boolean register(UUID id){if(guests.add(id)){setDirty();return true;}return false;}
    public boolean fed(UUID id){return fed.contains(id);}
    public boolean rested(UUID id){return rested.contains(id);}
    boolean markFed(UUID id){if(!registered(id)||!meals||!fed.add(id))return false;setDirty();return true;}
    boolean markRested(UUID id){if(!registered(id)||!lodging||!rested.add(id))return false;setDirty();return true;}
    boolean visit(UUID player,Visit visit){
        var v=visits.computeIfAbsent(player,k->EnumSet.noneOf(Visit.class));
        if(v.add(visit))setDirty();
        return v.size()==Visit.values().length;
    }
    public Collection<Vacancy> vacancies(){return List.copyOf(vacancies.values());}
    public Vacancy vacancy(UUID id){return vacancies.get(id);}
    public boolean post(Vacancy v){if(vacancies.size()>=100||vacancies.putIfAbsent(v.id(),v)!=null)return false;setDirty();return true;}
    public boolean remove(UUID id){if(vacancies.remove(id)==null)return false;for(var c:contracts.values())if(c.get(id)==Contract.ACTIVE)c.remove(id);setDirty();return true;}
    public Contract contract(UUID player,UUID vacancy){return contracts.getOrDefault(player,Map.of()).get(vacancy);}
    public boolean accept(UUID player,UUID vacancy){
        if(!registered(player)||!vacancies.containsKey(vacancy)||contract(player,vacancy)!=null)return false;
        var map=contracts.computeIfAbsent(player,k->new HashMap<>());
        if(map.values().stream().filter(c->c==Contract.ACTIVE).count()>=8)return false;
        map.put(vacancy,Contract.ACTIVE);setDirty();return true;
    }
    public boolean finish(UUID player,UUID vacancy){
        if(contract(player,vacancy)!=Contract.ACTIVE)return false;
        contracts.get(player).put(vacancy,Contract.FINISHED);setDirty();return true;
    }
    public List<Point> patrol(){return List.copyOf(patrol);}
    public boolean addPatrol(Point p){if(patrol.size()>=3||patrol.contains(p))return false;patrol.add(p);patrolProgress.clear();setDirty();return true;}
    public void clearPatrol(){patrol.clear();patrolProgress.clear();setDirty();}
    public int patrolProgress(UUID id){return patrolProgress.getOrDefault(id,0);}
    public boolean checkpoint(UUID id,Point p){
        int next=patrolProgress(id);
        if(patrol.size()!=3||next>=3||!patrol.get(next).equals(p))return false;
        patrolProgress.put(id,next+1);setDirty();return next+1==3;
    }
    private static CompoundTag point(Point p){var t=new CompoundTag();t.putString("dimension",p.dimension);t.putLong("pos",p.pos);return t;}
    private static Point point(CompoundTag t){return t.getString("dimension").isBlank()?null:new Point(t.getString("dimension"),t.getLong("pos"));}
    private static ListTag ids(Set<UUID> set){var list=new ListTag();for(var id:set)list.add(StringTag.valueOf(id.toString()));return list;}
    private static void readIds(CompoundTag t,String key,Set<UUID> out){var list=t.getList(key,Tag.TAG_STRING);for(int i=0;i<list.size();i++)try{out.add(UUID.fromString(list.getString(i)));}catch(IllegalArgumentException ignored){}}
    @Override public CompoundTag save(CompoundTag t){
        if(spawn!=null)t.put("spawn",point(spawn));if(bed!=null)t.put("bed",point(bed));if(tavern!=null)t.putUUID("tavern",tavern);
        t.putBoolean("meals",meals);t.putBoolean("lodging",lodging);
        t.put("seen",ids(seen));t.put("guests",ids(guests));t.put("fed",ids(fed));t.put("rested",ids(rested));
        var v=new ListTag();for(var e:visits.entrySet()){var row=new CompoundTag();row.putUUID("player",e.getKey());int mask=0;for(var visit:e.getValue())mask|=1<<visit.ordinal();row.putInt("mask",mask);v.add(row);}t.put("visits",v);
        var jobs=new ListTag();for(var j:vacancies.values()){var row=new CompoundTag();row.putUUID("id",j.id);row.putUUID("enterprise",j.enterprise);row.putUUID("owner",j.owner);row.putString("item",j.item);row.putInt("quantity",j.quantity);row.putLong("copper",j.copper);row.putString("work",j.work.name());jobs.add(row);}t.put("vacancies",jobs);
        var c=new ListTag();for(var e:contracts.entrySet())for(var k:e.getValue().entrySet()){var row=new CompoundTag();row.putUUID("player",e.getKey());row.putUUID("vacancy",k.getKey());row.putString("state",k.getValue().name());c.add(row);}t.put("contracts",c);
        var route=new ListTag();for(var p:patrol)route.add(point(p));t.put("patrol",route);
        var progress=new ListTag();for(var e:patrolProgress.entrySet()){var row=new CompoundTag();row.putUUID("player",e.getKey());row.putInt("progress",e.getValue());progress.add(row);}t.put("patrolProgress",progress);
        return t;
    }
    public static AvalonStartData load(CompoundTag t){
        var d=new AvalonStartData();d.spawn=point(t.getCompound("spawn"));d.bed=point(t.getCompound("bed"));if(t.hasUUID("tavern"))d.tavern=t.getUUID("tavern");
        d.meals=!t.contains("meals")||t.getBoolean("meals");d.lodging=!t.contains("lodging")||t.getBoolean("lodging");
        readIds(t,"seen",d.seen);readIds(t,"guests",d.guests);readIds(t,"fed",d.fed);readIds(t,"rested",d.rested);
        for(Tag item:t.getList("visits",Tag.TAG_COMPOUND))try{var r=(CompoundTag)item;var set=EnumSet.noneOf(Visit.class);for(var visit:Visit.values())if((r.getInt("mask")&(1<<visit.ordinal()))!=0)set.add(visit);d.visits.put(r.getUUID("player"),set);}catch(IllegalArgumentException ignored){}
        for(Tag item:t.getList("vacancies",Tag.TAG_COMPOUND))try{var r=(CompoundTag)item;var job=new Vacancy(r.getUUID("id"),r.getUUID("enterprise"),r.getUUID("owner"),r.getString("item"),r.getInt("quantity"),r.getLong("copper"),Work.valueOf(r.getString("work")));if(d.vacancies.size()<100)d.vacancies.put(job.id,job);}catch(IllegalArgumentException ignored){}
        for(Tag item:t.getList("contracts",Tag.TAG_COMPOUND))try{var r=(CompoundTag)item;d.contracts.computeIfAbsent(r.getUUID("player"),k->new HashMap<>()).put(r.getUUID("vacancy"),Contract.valueOf(r.getString("state")));}catch(IllegalArgumentException ignored){}
        for(Tag item:t.getList("patrol",Tag.TAG_COMPOUND)){var p=point((CompoundTag)item);if(p!=null&&d.patrol.size()<3)d.patrol.add(p);}
        for(Tag item:t.getList("patrolProgress",Tag.TAG_COMPOUND))try{var r=(CompoundTag)item;int n=r.getInt("progress");if(n>=0&&n<=3)d.patrolProgress.put(r.getUUID("player"),n);}catch(IllegalArgumentException ignored){}
        return d;
    }
}
