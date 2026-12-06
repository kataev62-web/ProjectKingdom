package ru.projectkingdom.validation;

import java.nio.file.*;
import java.util.*;
import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SaplingBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import ru.projectkingdom.enterprise.*;
import ru.projectkingdom.npc.*;

/** Disposable native sapling growth followed by production-only forestry and full JVM restart. */
public final class ForestryRuntimeProbe {
    private static final UUID OWNER=UUID.fromString("d416a881-8578-4ed8-bdf0-dd3346dcba09");
    private static final BlockPos CORE=new BlockPos(46,200,45), RAW=new BlockPos(43,200,45),
        FINISHED=new BlockPos(40,200,45), TREE=new BlockPos(39,200,37);
    private static final String SAPLING="tfc:wood/sapling/oak", LOG="tfc:wood/log/oak";
    private static MinecraftServer server;
    private static ServerLevel level;
    private static Path root;
    private static Villager resident;
    private static KingdomNpcData.Worker worker;
    private static Container raw,finished;
    private static Properties checkpoint;
    private static UUID enterprise;
    private static int ticks,initialLogs,initialSaplings,baselineDelivered,nativeSaplingDrops;
    private static boolean done,sawAxe,sawSwing,sawChop;
    private static double distance;
    private static net.minecraft.world.phys.Vec3 previous;

    public static void boot(Object value){
        server=(MinecraftServer)value;
        server.execute(()->{try{
            root=server.getWorldPath(LevelResource.ROOT).toRealPath();
            require(root.equals(Path.of(System.getProperty("npc.runtime.allowedWorld")).toRealPath()),"isolated path");
            require(Files.readString(root.resolve(".npc-runtime-validation-world")).trim()
                .equals("disposable-npc-runtime-validation-v1"),"disposable world token");
            Path saved=root.resolve("npc-forestry-checkpoint.properties");
            if(Files.exists(saved)){checkpoint=new Properties();try(var in=Files.newInputStream(saved)){checkpoint.load(in);}}
            else {require(!Files.exists(root.resolve("npc-forestry-started")),"fresh forestry world");Files.writeString(root.resolve("npc-forestry-started"),"disposable\n");}
            MinecraftForge.EVENT_BUS.addListener(EventPriority.HIGHEST,false,TickEvent.ServerTickEvent.class,ForestryRuntimeProbe::before);
            MinecraftForge.EVENT_BUS.addListener(EventPriority.LOWEST,false,TickEvent.ServerTickEvent.class,ForestryRuntimeProbe::observe);
            MinecraftForge.EVENT_BUS.addListener(EventPriority.LOWEST,false,
                net.minecraftforge.event.entity.EntityJoinLevelEvent.class,event->{
                    if(event.getEntity() instanceof net.minecraft.world.entity.item.ItemEntity drop
                        &&drop.getPersistentData().hasUUID("KingdomForestWorker")
                        &&drop.getItem().is(item(SAPLING,1).getItem()))nativeSaplingDrops+=drop.getItem().getCount();
                });
        }catch(Throwable failure){fail(failure);}});
    }
    private static long workTime(){
        if(resident!=null)for(int t=0;t<24000;t+=100)
            if(resident.getBrain().getSchedule().getActivityAt(t)==net.minecraft.world.entity.schedule.Activity.WORK)return t+1;
        return 3000;
    }
    private static void before(TickEvent.ServerTickEvent event){
        if(!done&&event.phase==TickEvent.Phase.START)TfcClock.set(server,workTime());
    }
    private static void observe(TickEvent.ServerTickEvent event){
        if(done||event.phase!=TickEvent.Phase.END)return;
        try{
            ticks++;
            if(resident==null){if(checkpoint==null)fixture();else resume();return;}
            require(ticks<=6000,"bounded forestry timeout: "+worker.mineStatus);
            require(resident.isAlive(),"MCA actor survives");
            distance+=resident.position().distanceTo(previous);previous=resident.position();
            sawAxe|=KingdomResidentInventory.count(KingdomMcaAdapter.personal(resident),KingdomTfcForestry::usableAxe)>0;
            sawSwing|=resident.swinging;
            sawChop|=worker.mineStatus.contains("Рубит дерево");
            if(resident.swinging)System.out.println("[NPC-FORESTRY] SWING tick="+ticks+" status="+worker.mineStatus);
            if(ticks==400)treeTelemetry();
            if(ticks%200==0)System.out.println("[NPC-FORESTRY] PROGRESS tick="+ticks+" logs="+logs()+" delivered="+delivered()+" seeds="+saplings()+" position="+resident.blockPosition()+" status="+worker.mineStatus);
            if(checkpoint==null&&logs()==0&&delivered()>0){
                require(sawAxe&&sawSwing&&sawChop,"real axe, prolonged swing and chopping state observed: axe="+sawAxe+" swing="+sawSwing+" chopping="+sawChop+" job="+worker.job+" status="+worker.mineStatus);
                require(distance>3,"actual locomotion to source/tree/destination");
                require(wornAxe(),"physical native axe durability consumed");
                require(delivered()<=initialLogs,"warehouse timber bounded by actual grown-tree logs");
                Properties saved=new Properties();
                saved.setProperty("resident",resident.getUUID().toString());saved.setProperty("worker",Integer.toString(worker.id));
                saved.setProperty("enterprise",enterprise.toString());saved.setProperty("delivered",Integer.toString(delivered()));
                saved.setProperty("logs",Integer.toString(initialLogs));saved.setProperty("saplings",Integer.toString(initialSaplings));
                saved.setProperty("raw",snapshot(raw));saved.setProperty("finished",snapshot(finished));
                saved.setProperty("personal",snapshot(KingdomMcaAdapter.personal(resident)));
                saved.setProperty("plants",plants());saved.setProperty("nativeSaplings",Integer.toString(nativeSaplingDrops));
                KingdomNpcData.get(server).setDirty();server.saveAllChunks(false,true,true);
                try(var out=Files.newOutputStream(root.resolve("npc-forestry-checkpoint.properties"))){saved.store(out,"Native grown tree physically felled and delivered; resume same world");}
                pass("native grown oak felled, real axe/swing/wear, autonomous physical delivery="+delivered()+"; graceful checkpoint");
                done=true;server.halt(false);return;
            }
            if(checkpoint!=null&&!plants().isEmpty()&&saplings()+seedCount()>initialSaplings){
                require(saplings()+seedCount()<=initialSaplings+nativeSaplingDrops,"replant and collected saplings bounded by physical stock and native drops");
                require(delivered()==baselineDelivered,"restart retains exact delivered timber");
                require(KingdomNpcWorkday.employed(server,worker),"same active payroll contract");
                Files.writeString(root.resolve("npc-forestry-PASS"),"PASS natural TFC growth/felling; delivered="+delivered()+"; replanted="+plants()+"; same MCA UUID after JVM restart\n");
                pass("same MCA actor/contract/warehouses survived restart; autonomous replant consumes real sapling; delayed native leaf saplings physically collected");
                done=true;server.halt(false);
            }
        }catch(Throwable failure){fail(failure);}
    }
    private static void fixture() throws Exception{
        level=server.overworld();
        for(int cx=1;cx<=3;cx++)for(int cz=1;cz<=3;cz++){
            level.setChunkForced(cx,cz,true);BlockPos p=new BlockPos(cx*16,200,cz*16);level.getChunkAt(p);
            require(KingdomTerritories.get(server).claim(level,p,OWNER),"owned fixture territory");
        }
        for(int x=24;x<=55;x++)for(int z=24;z<=55;z++)for(int y=198;y<=225;y++)
            level.setBlock(new BlockPos(x,y,z),y==198?Blocks.BEDROCK.defaultBlockState():y==199?block("tfc:dirt/loam"):Blocks.AIR.defaultBlockState(),3);
        // Real TFC sapling and native random-tick growth. Only its biological age
        // is accelerated; trunk, branches, leaves and loot are generated by TFC.
        BlockState seed=block(SAPLING);require(seed.canSurvive(level,TREE),"native planting soil");
        level.setBlock(TREE,seed,3);
        Object counter=level.getBlockEntity(TREE);require(counter!=null,"native growth clock exists");
        counter.getClass().getMethod("setLastUpdateTick",long.class).invoke(counter,-24000000L);
        for(int attempt=0;attempt<256&&level.getBlockState(TREE).getBlock() instanceof SaplingBlock;attempt++)
            level.getBlockState(TREE).randomTick(level,TREE,level.random);
        initialLogs=logs();require(initialLogs>=2,"native random-tick grew natural oak; logs="+initialLogs);
        level.setBlock(CORE,block("kingdomnpc:lumber_core"),3);
        level.setBlock(RAW,Blocks.CHEST.defaultBlockState(),3);level.setBlock(FINISHED,Blocks.CHEST.defaultBlockState(),3);
        raw=(Container)level.getBlockEntity(RAW);finished=(Container)level.getBlockEntity(FINISHED);
        raw.setItem(0,item("tfc:metal/axe/blue_steel",1));raw.setItem(1,item(SAPLING,16));raw.setChanged();initialSaplings=16;
        require(KingdomTfcForestry.usableAxe(raw.getItem(0)),"real TFC logging axe tag");
        var land=KingdomTerritories.get(server);require(land.register(level,RAW,OWNER,"raw"),"raw authorization");require(land.register(level,FINISHED,OWNER,"finished"),"finished authorization");
        var firms=KingdomEnterpriseData.get(server);var firm=firms.create(OWNER,"Native forestry validation",EnterpriseKind.LUMBER);require(firm!=null,"real lumber enterprise");enterprise=firm.id();
        ((EnterpriseCoreBlockEntity)level.getBlockEntity(CORE)).bind(enterprise,OWNER,EnterpriseKind.LUMBER);
        firms.activateCore(OWNER,enterprise,EnterpriseKind.LUMBER,"minecraft:overworld",CORE.asLong());
        require(firms.bindStorage(OWNER,enterprise,EnterpriseBindingRole.RAW_STORAGE,"minecraft:overworld",RAW),"bound raw storage");
        require(firms.bindStorage(OWNER,enterprise,EnterpriseBindingRole.FINISHED_STORAGE,"minecraft:overworld",FINISHED),"bound finished storage");
        var actor=FakePlayerFactory.get(level,new GameProfile(OWNER,"ForestOwner"));
        var forest=KingdomForestData.get(server);require(forest.add(actor,enterprise,new BlockPos(32,199,32),new BlockPos(47,199,43)),"real forest planning API");
        require(forest.setSapling(actor,enterprise,forest.of(enterprise).get(0).id(),SAPLING),"selected real species");
        resident=KingdomMcaAdapter.create(level,false);require(resident!=null,"registered MCA actor");resident.setPersistenceRequired();resident.setPos(44.5,200,43.5);require(level.addFreshEntity(resident),"MCA actor spawned");resident.refreshBrain(level);TfcClock.set(server,workTime());
        worker=KingdomNpcData.get(server).add(resident.getUUID(),"Native lumberjack","minecraft:overworld",0);
        worker.employer=OWNER;worker.job="lumberjack";worker.order="work";worker.workplaceId=enterprise.toString();
        worker.hasSource=worker.hasDestination=true;worker.sourceX=RAW.getX();worker.sourceY=RAW.getY();worker.sourceZ=RAW.getZ();worker.destX=FINISHED.getX();worker.destY=FINISHED.getY();worker.destZ=FINISHED.getZ();
        worker.hunger=worker.energy=worker.safety=100;
        require(KingdomEnterprisePayrollData.get(server).hire(server,OWNER,enterprise,resident.getUUID(),1),"real employment contract");
        previous=resident.position();pass("real MCA lumberjack/core/contract, physical axe/saplings, native-grown oak="+initialLogs+"; observing production scheduler");
    }
    private static void resume(){
        level=server.overworld();for(int cx=1;cx<=3;cx++)for(int cz=1;cz<=3;cz++){level.setChunkForced(cx,cz,true);level.getChunkAt(new BlockPos(cx*16,200,cz*16));}
        var entity=level.getEntity(UUID.fromString(checkpoint.getProperty("resident")));if(entity==null&&ticks<150)return;
        require(entity instanceof Villager,"same persisted MCA UUID loaded");resident=(Villager)entity;
        worker=KingdomNpcData.get(server).workers.get(Integer.parseInt(checkpoint.getProperty("worker")));enterprise=UUID.fromString(checkpoint.getProperty("enterprise"));
        require(worker!=null&&worker.entityId.equals(resident.getUUID())&&worker.workplaceId.equals(enterprise.toString())&&worker.job.equals("lumberjack"),"same saved assignment");
        raw=(Container)level.getBlockEntity(RAW);finished=(Container)level.getBlockEntity(FINISHED);
        require(snapshot(raw).equals(checkpoint.getProperty("raw"))&&snapshot(finished).equals(checkpoint.getProperty("finished"))&&snapshot(KingdomMcaAdapter.personal(resident)).equals(checkpoint.getProperty("personal")),"exact persisted physical inventories");
        nativeSaplingDrops=Integer.parseInt(checkpoint.getProperty("nativeSaplings","0"));
        initialLogs=Integer.parseInt(checkpoint.getProperty("logs"));initialSaplings=Integer.parseInt(checkpoint.getProperty("saplings"));baselineDelivered=Integer.parseInt(checkpoint.getProperty("delivered"));
        require(logs()==0&&delivered()==baselineDelivered,"felled tree/delivered timber persisted");
        previous=resident.position();pass("full JVM restart loaded same actor, real contract, empty trunk and exact warehouse/personal inventories");
    }
    private static void treeTelemetry() throws Exception{
        var helper=Class.forName("net.dries007.tfc.util.AxeLoggingHelper");
        var should=helper.getMethod("shouldLog",net.minecraft.world.level.LevelAccessor.class,BlockPos.class,BlockState.class,ItemStack.class);
        var natural=helper.getMethod("isLoggingBlock",BlockState.class);
        var safe=KingdomTfcForestry.class.getDeclaredMethod("safeTree",ServerLevel.class,BlockPos.class,UUID.class,KingdomForestData.Area.class,String.class);safe.setAccessible(true);
        var area=KingdomForestData.get(server).of(enterprise).get(0);
        for(int x=26;x<=52;x++)for(int z=26;z<=52;z++)for(int y=197;y<=225;y++){
            BlockPos p=new BlockPos(x,y,z);var state=level.getBlockState(p);
            if(!state.is(block(LOG).getBlock())&&!state.is(block("tfc:wood/wood/oak").getBlock()))continue;
            System.out.println("[NPC-FORESTRY] TREE "+p+" state="+state+" natural="+natural.invoke(null,state)
                +" shouldLog="+should.invoke(null,level,p,state,worker.fieldTool)+" below="+level.getBlockState(p.below())
                +" owned="+KingdomTerritories.get(server).canUse(level,p,OWNER)+" inArea="+area.inside(p)
                +" safe="+((java.util.List<?>)safe.invoke(null,level,p,OWNER,area,"oak")).size());
        }
    }
    private static int logs(){int n=0;for(int x=26;x<=52;x++)for(int z=26;z<=52;z++)for(int y=200;y<=225;y++)if(level.getBlockState(new BlockPos(x,y,z)).is(block(LOG).getBlock())||level.getBlockState(new BlockPos(x,y,z)).is(block("tfc:wood/wood/oak").getBlock()))n++;return n;}
    private static String plants(){StringBuilder s=new StringBuilder();for(int x=32;x<=47;x++)for(int z=32;z<=43;z++){BlockPos p=new BlockPos(x,200,z);if(level.getBlockState(p).is(block(SAPLING).getBlock()))s.append(p.toShortString()).append(';');}return s.toString();}
    private static int saplings(){return (int)Arrays.stream(plants().split(";")).filter(s->!s.isEmpty()).count();}
    private static int seedCount(){return KingdomResidentInventory.count(raw,item(SAPLING,1).getItem())+KingdomResidentInventory.count(KingdomMcaAdapter.personal(resident),item(SAPLING,1).getItem())+KingdomResidentInventory.count(finished,item(SAPLING,1).getItem());}
    private static int delivered(){return KingdomResidentInventory.count(finished,item(LOG,1).getItem());}
    private static boolean wornAxe(){if(worker.fieldTool.getDamageValue()>0)return true;Container bag=KingdomMcaAdapter.personal(resident);for(int i=0;i<bag.getContainerSize();i++)if(KingdomTfcForestry.usableAxe(bag.getItem(i))&&bag.getItem(i).getDamageValue()>0)return true;return false;}
    private static String snapshot(Container c){StringBuilder s=new StringBuilder();for(int i=0;i<c.getContainerSize();i++){ItemStack stack=c.getItem(i);s.append(i).append(':').append((stack.isEmpty()?ItemStack.EMPTY:stack).save(new net.minecraft.nbt.CompoundTag())).append(';');}return s.toString();}
    private static BlockState block(String id){ResourceLocation key=new ResourceLocation(id);require(BuiltInRegistries.BLOCK.containsKey(key),"registered "+id);return BuiltInRegistries.BLOCK.get(key).defaultBlockState();}
    private static ItemStack item(String id,int n){ResourceLocation key=new ResourceLocation(id);require(BuiltInRegistries.ITEM.containsKey(key),"registered "+id);return new ItemStack(BuiltInRegistries.ITEM.get(key),n);}
    private static void require(boolean value,String message){if(!value)throw new AssertionError(message);}
    private static void pass(String message){System.out.println("[NPC-FORESTRY] PASS "+message);}
    private static void fail(Throwable failure){done=true;System.err.println("[NPC-FORESTRY] FAIL tick="+ticks);failure.printStackTrace();Runtime.getRuntime().halt(34);}
}
