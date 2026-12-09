package ru.projectkingdom.npc;

import java.util.*;
import net.minecraft.nbt.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

/** A small, persistent, explicit work plan for one worker at one business.
 * Recipes are copied from a VALID server-side crafting recipe at the station.
 * The plan never includes virtual inventory, cash or free output.
 */
public final class KingdomNpcWorkshopData extends SavedData {
    private static final String KEY="kingdom_npc_workshops_v1";
    public record Plan(UUID worker, UUID enterprise, String recipe, String output,
                       List<String> grid, int low, int high, long duration, long salePrice) {
        public Plan {
            grid=List.copyOf(grid);
            if(grid.size()!=9 || low<0 || high<=low || high>2304 || duration<100 || duration>24000
                    ||salePrice<1||salePrice>100000)
                throw new IllegalArgumentException("Invalid workshop plan");
        }
        public Plan(UUID worker,UUID enterprise,String recipe,String output,
                    List<String> grid,int low,int high,long duration){
            this(worker,enterprise,recipe,output,grid,low,high,duration,10);
        }
    }
    public record Progress(UUID worker,long readyAt,String recipe,boolean running,int expectedYield){}
    /** Reserve unfinished batches across workers at this firm. */
    public int reservedProduction(UUID enterprise,String item,UUID excludingWorker){
        long sum=0;
        for(var e:progress.entrySet()){
            if(e.getKey().equals(excludingWorker))continue;
            Plan p=plans.get(e.getKey());Progress stage=e.getValue();
            if(p!=null&&stage.running()&&p.enterprise().equals(enterprise)&&p.output().equals(item))
                sum+=stage.expectedYield();
        }
        for(var e:products.entrySet()) {
            var p=plans.get(e.getKey());
            if(!e.getKey().equals(excludingWorker)&&p!=null&&p.enterprise().equals(enterprise)
                    &&p.output().equals(item))sum+=e.getValue().getCount();
        }
        return (int)Math.min(sum,Integer.MAX_VALUE);
    }
    /** Actual recipe output carried to FINISHED, including native NBT and traits. */
    private final Map<UUID,net.minecraft.world.item.ItemStack> products=new LinkedHashMap<>();
    public net.minecraft.world.item.ItemStack product(UUID worker) {
        return products.getOrDefault(worker,net.minecraft.world.item.ItemStack.EMPTY).copy();
    }
    boolean carryProduct(UUID worker,net.minecraft.world.item.ItemStack actual) {
        Plan plan=plans.get(worker);
        if(plan==null||products.containsKey(worker)||actual.isEmpty()
                ||!plan.output().equals(net.minecraft.core.registries.BuiltInRegistries.ITEM
                    .getKey(actual.getItem()).toString()))return false;
        products.put(worker,actual.copy());setDirty();return true;
    }
    /** Server lifecycle hook: remove custody before a death drop or explicit transfer. */
    public net.minecraft.world.item.ItemStack releaseProduct(UUID worker) {
        var removed=products.remove(worker);
        if(removed==null)return net.minecraft.world.item.ItemStack.EMPTY;
        setDirty();return removed;
    }
    private final Map<UUID,Plan> plans=new LinkedHashMap<>();
    private final Map<UUID,Progress> progress=new LinkedHashMap<>();
    private final Map<UUID,Boolean> enabled=new LinkedHashMap<>();
    public static KingdomNpcWorkshopData get(MinecraftServer s){
        return s.overworld().getDataStorage().computeIfAbsent(KingdomNpcWorkshopData::load,KingdomNpcWorkshopData::new,KEY);
    }
    public Plan plan(UUID worker){return plans.get(worker);}
    public Collection<Plan> plans(){return Collections.unmodifiableCollection(plans.values());}
    public Progress progress(UUID worker){return progress.get(worker);}
    public boolean enabled(UUID worker){return enabled.getOrDefault(worker,false);}
    /** All authorisation and server recipe validation happens BEFORE this trusted entry point. */
    void configure(Plan p){
        if(!product(p.worker()).isEmpty())throw new IllegalStateException("Workshop output in transit");
        plans.put(p.worker(),p);progress.remove(p.worker());enabled.put(p.worker(),false);setDirty();
    }
    void setEnabled(UUID worker,boolean value){
        if(enabled(worker)!=value){enabled.put(worker,value);setDirty();}
    }
    /** UI owner permissions are checked by the caller, never taken from client input. */
    public boolean rotatePrice(UUID worker){
        var p=plans.get(worker);if(p==null)return false;
        long price=p.salePrice()==10?50:p.salePrice()==50?100:p.salePrice()==100?500:10;
        plans.put(worker,new Plan(p.worker(),p.enterprise(),p.recipe(),p.output(),p.grid(),
                p.low(),p.high(),p.duration(),price));setDirty();return true;
    }
    public boolean rotateStock(UUID worker){
        var p=plans.get(worker);if(p==null)return false;
        int low=p.low()==4?8:p.low()==8?16:p.low()==16?32:4;
        int high=low*8;
        plans.put(worker,new Plan(p.worker(),p.enterprise(),p.recipe(),p.output(),p.grid(),
                low,high,p.duration(),p.salePrice()));
        progress.remove(worker);enabled.put(worker,false);setDirty();return true;
    }
    void start(UUID worker,String recipe,long readyAt,int expectedYield){
        if(expectedYield<=0)throw new IllegalArgumentException("expectedYield");
        progress.put(worker,new Progress(worker,readyAt,recipe,true,expectedYield));setDirty();
    }
    void clear(UUID worker){if(progress.remove(worker)!=null)setDirty();}
    /** Existing worker and job identity are never inferred from an untrusted NBT plan. */
    static KingdomNpcWorkshopData load(CompoundTag root){
        var d=new KingdomNpcWorkshopData();
        for(Tag raw:root.getList("Plans",Tag.TAG_COMPOUND)){
            var t=(CompoundTag)raw;
            if(!t.hasUUID("Worker")||!t.hasUUID("Firm"))continue;
            var items=new ArrayList<String>();
            for(int i=0;i<9;i++)items.add(t.getString("S"+i));
            try {
                var p=new Plan(t.getUUID("Worker"),t.getUUID("Firm"),t.getString("Recipe"),
                    t.getString("Output"),items,t.getInt("Low"),t.getInt("High"),t.getLong("Duration"),
                        t.contains("SalePrice",Tag.TAG_LONG)?t.getLong("SalePrice"):10L);
                if(p.recipe().isBlank()||p.output().isBlank())continue;
                d.plans.put(p.worker(),p);d.enabled.put(p.worker(),t.getBoolean("Enabled"));
            }catch(IllegalArgumentException ignored){}
        }
        for(Tag raw:root.getList("Progress",Tag.TAG_COMPOUND)){
            var t=(CompoundTag)raw;
            if(!t.hasUUID("Worker"))continue;
            UUID id=t.getUUID("Worker");var p=d.plans.get(id);
            if(p!=null && p.recipe().equals(t.getString("Recipe")))
                d.progress.put(id,new Progress(id,Math.max(0,t.getLong("Ready")),p.recipe(),true,t.contains("Yield",Tag.TAG_INT)?Math.max(1,t.getInt("Yield")):p.high()));
        }
        for(Tag raw:root.getList("Products",Tag.TAG_COMPOUND)) {
            var t=(CompoundTag)raw;
            if(!t.hasUUID("Worker"))continue;
            var actual=net.minecraft.world.item.ItemStack.of(t.getCompound("Stack"));
            d.carryProduct(t.getUUID("Worker"),actual);
        }
        return d;
    }
    @Override public CompoundTag save(CompoundTag root){
        var records=new ListTag();
        for(Plan p:plans.values()){
            var t=new CompoundTag();t.putUUID("Worker",p.worker());t.putUUID("Firm",p.enterprise());
            t.putString("Recipe",p.recipe());t.putString("Output",p.output());
            for(int i=0;i<9;i++)t.putString("S"+i,p.grid().get(i));
            t.putInt("Low",p.low());t.putInt("High",p.high());t.putLong("Duration",p.duration());
            t.putLong("SalePrice",p.salePrice());
            t.putBoolean("Enabled",enabled(p.worker()));records.add(t);
        }root.put("Plans",records);
        records=new ListTag();for(Progress p:progress.values()){
            var t=new CompoundTag();t.putUUID("Worker",p.worker());t.putLong("Ready",p.readyAt());
            t.putString("Recipe",p.recipe());t.putInt("Yield",p.expectedYield());records.add(t);
        }root.put("Progress",records);
        var held=new ListTag();products.forEach((worker,actual)->{
            var t=new CompoundTag();t.putUUID("Worker",worker);
            t.put("Stack",actual.save(new CompoundTag()));held.add(t);
        });root.put("Products",held);return root;
    }
}
