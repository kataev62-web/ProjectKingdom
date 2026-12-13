package ru.projectkingdom.npc;

import java.lang.reflect.Method;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SaplingBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.item.*;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.Container;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.phys.AABB;
import com.mojang.authlib.GameProfile;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.ModList;
import ru.projectkingdom.enterprise.EnterpriseKind;
import ru.projectkingdom.enterprise.EnterpriseBindingRole;

/**
 * Physical TFC forestry: owned plots, actual saplings, native TFC tree felling,
 * real loot and tools, natural growth, and existing Kingdom warehouse logistics.
 * All tree pieces are preflighted before invoking the native logging routine.
 */
@Mod.EventBusSubscriber(modid=KingdomNpcMod.MOD_ID,bus=Mod.EventBusSubscriber.Bus.FORGE)
public final class KingdomTfcForestry {
    private KingdomTfcForestry(){}
    private static final TagKey<Block> TFC_LOGS=TagKey.create(Registries.BLOCK,
        new ResourceLocation("tfc","logs_that_log"));
    private static final TagKey<Item> TFC_AXES=TagKey.create(Registries.ITEM,
        new ResourceLocation("tfc","axes_that_log"));
    private static final int MAX_TREE=160;
    private static boolean initialized,available;
    private static Method nativeLogging,nativeShouldLog,nativeIsLoggingBlock,
        nativeFindLogs,nativeBranchConnected;
    private static final String LOG_LOOT_OWNER="KingdomForestWorker";
    private record HarvestContext(ServerLevel level,UUID worker,List<ItemEntity> drops){}
    private static final ThreadLocal<HarvestContext> CURRENT=new ThreadLocal<>();

    @SubscribeEvent public static void recordDrop(EntityJoinLevelEvent event){
        var context=CURRENT.get();
        if(context!=null&&event.getLevel()==context.level()
                &&event.getEntity() instanceof ItemEntity item
                &&item.isAlive()){
            item.getPersistentData().putUUID(LOG_LOOT_OWNER,context.worker());
            context.drops().add(item);
        }else if(event.getLevel() instanceof ServerLevel level
                &&event.getEntity() instanceof ItemEntity item&&item.isAlive()){
            String id=BuiltInRegistries.ITEM.getKey(item.getItem().getItem()).toString();
            if(!id.startsWith("tfc:wood/sapling/"))return;
            UUID worker=KingdomForestData.get(level.getServer()).claimCanopyDrop(
                level.dimension().location().toString(),item.blockPosition(),id,level.getGameTime());
            if(worker!=null)item.getPersistentData().putUUID(LOG_LOOT_OWNER,worker);
        }
    }
    public static boolean validSapling(String id){
        if(id==null||!id.startsWith("tfc:wood/sapling/"))return false;
        ResourceLocation key=ResourceLocation.tryParse(id);
        if(key==null||!BuiltInRegistries.ITEM.containsKey(key))return false;
        Item item=BuiltInRegistries.ITEM.get(key);
        return item instanceof BlockItem block && block.getBlock() instanceof SaplingBlock
            &&BuiltInRegistries.BLOCK.getKey(block.getBlock()).toString().equals(id);
    }
    public static String wood(String sapling){
        return validSapling(sapling)?sapling.substring("tfc:wood/sapling/".length()):"";
    }
    public static String logId(String sapling){
        String kind=wood(sapling);
        return kind.isBlank()?"":"tfc:wood/log/"+kind;
    }
    private static boolean init(){
        if(initialized)return available;
        initialized=true;
        if(!ModList.get().isLoaded("tfc"))return false;
        try{
            Class<?> helper=Class.forName("net.dries007.tfc.util.AxeLoggingHelper");
            nativeLogging=helper.getMethod("doLogging",LevelAccessor.class,BlockPos.class,
                net.minecraft.world.entity.player.Player.class,ItemStack.class);
            nativeShouldLog=helper.getMethod("shouldLog",LevelAccessor.class,BlockPos.class,
                BlockState.class,ItemStack.class);
            nativeIsLoggingBlock=helper.getMethod("isLoggingBlock",BlockState.class);
            nativeFindLogs=helper.getMethod("findLogs",LevelAccessor.class,BlockPos.class);
            nativeBranchConnected=Class.forName(
                "net.dries007.tfc.common.blocks.wood.BranchDirection"
            ).getMethod("connected",BlockPos.class,BlockPos.class);
            available=true;
        }catch(ReflectiveOperationException|LinkageError ex){
            System.err.println("[Kingdom] TFC natural tree logging unavailable: "+ex);
        }
        return available;
    }
    /** Visible health check for user-facing work notifications. */
    public static boolean nativeAvailable(){return init();}

    /** Native TFC logging explicitly requires the AXES_THAT_LOG tag. */
    public static boolean usableAxe(ItemStack stack){
        return !stack.isEmpty()&&stack.is(TFC_AXES);
    }
    private static boolean axe(ItemStack stack){return usableAxe(stack);}
    /** Avoid choosing an adjacent branch that native TFC refuses to fell. */
    private static boolean validRoot(ServerLevel level,BlockPos root,ItemStack tool){
        if(!init()||!level.hasChunkAt(root))return false;
        try {
            return Boolean.TRUE.equals(nativeShouldLog.invoke(null,level,root,
                    level.getBlockState(root),tool));
        }catch(ReflectiveOperationException|RuntimeException ex){return false;}
    }
    private static boolean treeLog(ServerLevel level,BlockPos at,String wood){
        if(!level.hasChunkAt(at))return false;
        BlockState state=level.getBlockState(at);
        String id=BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
        // Native TFC trees mix log trunks with all-bark wood branches.
        // Both must pass the same native natural-branch predicate.
        if(!state.is(TFC_LOGS)||!naturalWoodId(id,wood)||!init())return false;
        try{return Boolean.TRUE.equals(nativeIsLoggingBlock.invoke(null,state));}
        catch(ReflectiveOperationException|RuntimeException ex){return false;}
    }
    static boolean naturalWoodId(String id,String species){
        return id.equals("tfc:wood/log/"+species)||id.equals("tfc:wood/wood/"+species);
    }
    /** Both legacy claims and titled town plots are legal Kingdom working land.
     * A tree crossing into a foreign area still fails the entire preflight. */
    static boolean ownedHarvestLand(ServerLevel level,BlockPos at,UUID owner) {
        if(owner==null||!level.hasChunkAt(at))return false;
        var civic=KingdomCivicsData.get(level.getServer());
        if(civic.plot(level,at)!=null)
            return civic.allowed(owner,level.dimension().location().toString(),
                    at.getX(),at.getZ(),KingdomCivicsData.Action.BREAK);
        return KingdomTerritories.get(level.getServer()).canUse(level,at,owner);
    }
    private static boolean authorized(ServerLevel level,BlockPos at,
                                      UUID owner,KingdomForestData.Area area) {
        return area.inside(at) && ownedHarvestLand(level,at,owner);
    }
    /**
     * The preflight of a tree and the real reason of its refusal.
     *
     * <p>Native TFC trees are connected by the direction of their branches: a
     * branch belongs to its trunk only when the branch points at it. A blanket
     * 26-neighbour walk refused every tree of a mixed forest, because a log of
     * another species stands next to it. The preflight follows the native
     * direction rules, keeps every read inside a loaded chunk and compares the
     * result with TFC's own findLogs() before the felling starts.
     */
    private record TreeCheck(List<BlockPos> logs,String blocker) {
        static TreeCheck blocked(String reason) {return new TreeCheck(List.of(),reason);}
    }

    @SuppressWarnings({"unchecked","rawtypes"})
    private static boolean nativeConnection(BlockPos from,BlockPos to,BlockState state)
            throws ReflectiveOperationException {
        if(!Boolean.TRUE.equals(nativeIsLoggingBlock.invoke(null,state)))return false;
        for(net.minecraft.world.level.block.state.properties.Property<?> property
                :state.getProperties())
            if("branch_direction".equals(property.getName())){
                Object direction=state.getValue((net.minecraft.world.level.block.state.properties.Property)property);
                return Boolean.TRUE.equals(nativeBranchConnected.invoke(direction,from,to));
            }
        return false;
    }

    private static TreeCheck checkTree(ServerLevel level,BlockPos root,UUID owner,
                                       KingdomForestData.Area area,String species) {
        if(!init())return TreeCheck.blocked("TFC API рубки недоступен");
        if(!treeLog(level,root,species))
            return TreeCheck.blocked("Выбранная порода не совпадает с деревом");
        var queue=new ArrayDeque<BlockPos>();
        var seen=new LinkedHashSet<BlockPos>();
        queue.add(root.immutable());
        seen.add(root.immutable());
        try{
            while(!queue.isEmpty()){
                BlockPos p=queue.removeFirst();
                if(seen.size()>MAX_TREE)
                    return TreeCheck.blocked("Дерево больше безопасного лимита "+MAX_TREE+" брёвен");
                if(Math.abs(p.getX()-root.getX())>12||Math.abs(p.getZ()-root.getZ())>12
                    ||Math.abs(p.getY()-root.getY())>32)
                    return TreeCheck.blocked("Ветви уходят слишком далеко от ствола "+root.toShortString());
                if(!ownedHarvestLand(level,p,owner))
                    return TreeCheck.blocked("Бревно "+p.toShortString()+" вне земли с правом рубки");
                if(!treeLog(level,p,species))
                    return TreeCheck.blocked("Соединённое бревно "+p.toShortString()
                        +" имеет другую породу или тип");
                for(int dx=-1;dx<=1;dx++)for(int dy=-1;dy<=1;dy++)
                    for(int dz=-1;dz<=1;dz++){
                        if(dx==0&&dy==0&&dz==0)continue;
                        BlockPos next=p.offset(dx,dy,dz);
                        if(!level.hasChunkAt(next))
                            return TreeCheck.blocked("Чанк рядом с веткой "+next.toShortString()
                                +" не загружен");
                        if(!seen.contains(next)
                            &&nativeConnection(p,next,level.getBlockState(next))){
                            seen.add(next.immutable());
                            queue.add(next.immutable());
                        }
                    }
            }
            if(seen.size()<2)
                return TreeCheck.blocked("TFC не нашёл соединённых природных ветвей");
            Object result=nativeFindLogs.invoke(null,level,root);
            if(!(result instanceof List<?> actual)
                ||actual.size()!=seen.size()
                ||actual.stream().anyMatch(pos->!(pos instanceof BlockPos)
                    ||!seen.contains(pos)))
                return TreeCheck.blocked("Маршрут TFC не совпал с безопасной проверкой");
            // Use TFC's exact reverse-order list, never a blanket neighbouring-log list.
            return new TreeCheck(actual.stream().map(pos->(BlockPos)pos).toList(),null);
        }catch(ReflectiveOperationException|RuntimeException ex){
            return TreeCheck.blocked("Ошибка проверки направления ветвей TFC");
        }
    }

    private static List<BlockPos> safeTree(ServerLevel level,BlockPos root,UUID owner,
                                           KingdomForestData.Area area,String species) {
        return checkTree(level,root,owner,area,species).logs();
    }
    private static boolean status(ServerLevel level,KingdomNpcData.Worker w,String message){
        String value="Лесоруб: "+message;
        if(!value.equals(w.mineStatus)){
            w.mineStatus=value;KingdomNpcData.get(level.getServer()).setDirty();
        }
        return false;
    }

    private static final Map<Villager,Chop> CHOPPING=new WeakHashMap<>();
    /** The planting spot of a resident: it is kept until it is taken. */
    private static final Map<Villager,BlockPos> PLANT_SPOTS=new WeakHashMap<>();
    /** The real reason why the last planting did not happen. */
    private static String PLANT_REASON="";
    /** The light of the refused cell: the operator sees the real cause. */
    private static int PLANT_LIGHT=15;
    /** The reason why a cell is not a planting spot. */
    private enum Spot { OK, UNLOADED, OCCUPIED, TOO_CLOSE, FOREIGN, BUILDING, DARK, UNSUITABLE }
    private static final Map<Villager,Long> NEXT_SCAN=new WeakHashMap<>();
    private static final class Chop {
        final UUID area;final BlockPos root;float progress;long lastTick=-1;
        Chop(UUID area,BlockPos root){this.area=area;this.root=root.immutable();}
    }
    static List<BlockPos> rootStances(BlockPos root){
        var result=new LinkedHashSet<BlockPos>();
        for(int dy:new int[]{0,1,-1})
            for(var side:net.minecraft.core.Direction.Plane.HORIZONTAL)
                result.add(root.relative(side).offset(0,dy,0));
        return List.copyOf(result);
    }
    private static List<BlockPos> usableStances(ServerLevel level,Villager npc,BlockPos root){
        return rootStances(root).stream()
            .filter(at->KingdomMineSupportBuilder.clearStance(level,npc,at))
            .filter(at->KingdomMineSupportBuilder.canAttemptStance(npc,at))
            .filter(at->KingdomActionEngine.visibleMiningFace(level,npc,
                new net.minecraft.world.phys.Vec3(at.getX()+.5,at.getY()+npc.getEyeHeight(),at.getZ()+.5),root)!=null)
            .sorted(Comparator.comparingDouble(at->npc.distanceToSqr(at.getX()+.5,at.getY(),at.getZ()+.5)))
            .toList();
    }
    static float chopProgress(float hardness,float speed,boolean correctTool){
        if(!Float.isFinite(hardness)||!Float.isFinite(speed)||hardness<0||speed<=0)return 0;
        if(hardness==0)return 1;
        return Math.min(1,speed/hardness/(correctTool?30f:100f));
    }

    private static boolean near(Villager npc,BlockPos at){
        return npc.distanceToSqr(at.getX()+.5,at.getY()+.5,at.getZ()+.5)<=6.25;
    }
    private static void walk(ServerLevel level,Villager npc,BlockPos at){
        KingdomActionEngine.walkTo(level,npc,at,.8);
    }
    private static boolean takeAxe(ServerLevel level,Villager npc,KingdomNpcData.Worker w,
                                   Container raw,BlockPos source){
        if(axe(w.fieldTool))return true;
        for(var it=w.fieldInventory.listIterator();it.hasNext();){
            ItemStack candidate=it.next();
            // Only the axe of the enterprise works: the private axe of the
            // resident never replaces the axe of the warehouse.
            if(!axe(candidate)||!KingdomResidentInventory.isEnterpriseTool(candidate))continue;
            ItemStack old=w.fieldTool;
            w.fieldTool=candidate;
            if(old.isEmpty())it.remove();else it.set(old);
            KingdomNpcData.get(level.getServer()).setDirty();return true;
        }
        // Keep a foreign tool as real cargo instead of blocking the axe forever.
        if(!w.fieldTool.isEmpty()){
            w.fieldInventory.add(w.fieldTool);w.fieldTool=ItemStack.EMPTY;
            KingdomNpcData.get(level.getServer()).setDirty();
        }
        if(!near(npc,source)){walk(level,npc,source);return false;}
        for(int i=0;i<raw.getContainerSize();i++){
            ItemStack stock=raw.getItem(i);
            if(axe(stock)&&raw.canTakeItem(raw,i,stock)){
                w.fieldTool=KingdomResidentInventory.markEnterpriseTool(raw.removeItem(i,1));
                raw.setChanged();
                KingdomNpcData.get(level.getServer()).setDirty();return true;
            }
        }
        return false;
    }
    private static boolean isPlantingSpot(ServerLevel level,BlockPos location,
                                           KingdomForestData.Area area,UUID owner,Block block) {
        return plantingSpot(level,location,area,owner,block)==Spot.OK;
    }
    /**
     * The real reason why a cell is not a planting spot.
     *
     * <p>A dark cell, a foreign ground, a tree too close and an unloaded
     * chunk are different reasons, and the worker names the one that really
     * stops it instead of hiding it behind the norm of the wood stock.
     */
    private static Spot plantingSpot(ServerLevel level,BlockPos location,
                                      KingdomForestData.Area area,UUID owner,Block block) {
        if(!level.hasChunkAt(location)||!level.hasChunkAt(location.below()))return Spot.UNLOADED;
        if(!level.getBlockState(location).isAir())return Spot.OCCUPIED;
        // At least four blocks between planted saplings / mature trunks.
        for(int dx=-3;dx<=3;dx++)for(int dz=-3;dz<=3;dz++)
            for(int dy=-1;dy<=2;dy++){
                BlockPos p=location.offset(dx,dy,dz);
                if(!level.hasChunkAt(p))return Spot.UNLOADED;
                var state=level.getBlockState(p);
                if(state.getBlock() instanceof SaplingBlock ||state.is(TFC_LOGS))return Spot.TOO_CLOSE;
            }
        if(!authorized(level,location,owner,area))return Spot.FOREIGN;
        if(KingdomCivicsData.get(level.getServer()).plot(level,location)!=null
           &&!KingdomCivicsData.get(level.getServer()).allowed(
               owner,level.dimension().location().toString(),location.getX(),
               location.getZ(),KingdomCivicsData.Action.BUILD))return Spot.BUILDING;
        int light=level.getMaxLocalRawBrightness(location.above());
        if(light<9){PLANT_LIGHT=light;return Spot.DARK;}
        if(!block.defaultBlockState().canSurvive(level,location))return Spot.UNSUITABLE;
        return Spot.OK;
    }
    /** The Russian reason of a refused planting spot. */
    private static String spotReason(Spot spot,BlockPos at) {
        if(at==null)return "нет клетки";
        return switch(spot){
            case UNLOADED->"участок леса не загружен";
            case OCCUPIED->"клетка "+at.toShortString()+" занята";
            case TOO_CLOSE->"рядом дерево или саженец у "+at.toShortString();
            case FOREIGN->"клетка "+at.toShortString()+" вне земли предприятия";
            case BUILDING->"клетка "+at.toShortString()+" занята застройкой";
            case DARK->"клетка "+at.toShortString()+" темна (свет "+PLANT_LIGHT+")";
            case UNSUITABLE->"клетка "+at.toShortString()+" не подходит для саженца";
            default->"";
        };
    }
    /**
     * The free ground of the area that is nearest to the resident.
     *
     * <p>Every cell of the area is a candidate: a coarse grid of one
     * spot on four blocks fell on the litter of the forest every time,
     * and a far corner of the area is not reachable either.
     */
    private static BlockPos nearestPlantingSpot(ServerLevel level,Villager npc,
                                                     KingdomForestData.Area area,
                                                     UUID owner,Block block){
        var cells=new java.util.ArrayList<BlockPos>();
        for(int x=area.minX()+1;x<area.maxX();x++)
            for(int z=area.minZ()+1;z<area.maxZ();z++){
                var pos=new BlockPos(x,area.y()+1,z);
                if(level.getBlockState(pos).isAir())cells.add(pos);
            }
        cells.sort(Comparator.comparingDouble(pos->
            npc.distanceToSqr(pos.getX()+.5,pos.getY(),pos.getZ()+.5)));
        Spot reason=Spot.OK;BlockPos refused=null;
        for(var pos:cells){
            Spot spot=plantingSpot(level,pos,area,owner,block);
            if(spot==Spot.OK)return pos;
            if(refused==null){refused=pos;reason=spot;}
        }
        PLANT_REASON="Нет места для посадки: "+spotReason(reason,refused);
        return null;
    }
    private static boolean plant(ServerLevel level,Villager npc,KingdomNpcData.Worker w,
                                  KingdomForestData.Area area,Container raw,BlockPos source){
        PLANT_REASON="";
        if(!area.replant()||!validSapling(area.sapling()))return false;
        var key=ResourceLocation.tryParse(area.sapling());
        Item seed=BuiltInRegistries.ITEM.get(key);
        Block block=((BlockItem)seed).getBlock();
        // Plant only on approved natural soil. Space real tree trunks 4 blocks apart.
        BlockPos target=PLANT_SPOTS.get(npc);
        if(target==null||!isPlantingSpot(level,target,area,w.employer,block)){
            target=nearestPlantingSpot(level,npc,area,w.employer,block);
            if(target==null){PLANT_SPOTS.remove(npc);return false;}
            PLANT_SPOTS.put(npc,target.immutable());
        }
        int carried=-1;
        for(int i=0;i<w.fieldInventory.size();i++)
            if(w.fieldInventory.get(i).is(seed)){carried=i;break;}
        if(carried<0){
            if(!near(npc,source)){
                PLANT_REASON="Идёт за саженцем на склад сырья";
                walk(level,npc,source);status(level,w,PLANT_REASON);return false;
            }
            for(int slot=0;slot<raw.getContainerSize();slot++){
                ItemStack stack=raw.getItem(slot);
                if(!stack.is(seed)||!raw.canTakeItem(raw,slot,stack)
                    ||!NpcFieldWork.canFit(w,List.of(stack.copyWithCount(1))))continue;
                ItemStack taken=raw.removeItem(slot,1);
                if(taken.isEmpty())return false;
                NpcFieldWork.put(w,taken);
                raw.setChanged();KingdomNpcData.get(level.getServer()).setDirty();
                PLANT_REASON="Идёт к месту посадки с саженцем";
                status(level,w,PLANT_REASON);
                return true; // The NPC must physically carry its seed to the forest.
            }
            PLANT_REASON="Нет саженцев на складе сырья";
            return false;
        }
        if(!near(npc,target)){
            // The ground navigator of a villager refuses the littered floor
            // of a TFC forest: the real floor is walked when the path fails.
            PLANT_REASON="Идёт к месту посадки "+target.toShortString();
            var outcome=KingdomActionEngine.walkTo(level,npc,target,.8);
            if(outcome.status()!=KingdomActionEngine.Status.MOVING)
                KingdomActionEngine.walkClearFloor(level,npc,target,.8);
            status(level,w,PLANT_REASON);
            return false;
        }
        if(!isPlantingSpot(level,target,area,w.employer,block))return false;
        ItemStack carriedStack=w.fieldInventory.get(carried);
        ItemStack consumed=carriedStack.split(1);
        if(carriedStack.isEmpty())w.fieldInventory.remove(carried);
        if(consumed.isEmpty())return false;
        if(!level.setBlock(target,block.defaultBlockState(),3)){
            NpcFieldWork.put(w,consumed);
            KingdomNpcData.get(level.getServer()).setDirty();return false;
        }
        // TFC's TickCounterBlockEntity controls growth from its own calendar.
        block.setPlacedBy(level,target,block.defaultBlockState(),npc,consumed);
        PLANT_SPOTS.remove(npc);
        w.workUnits++;w.energy=Math.max(0,w.energy-1);
        status(level,w,"Посажен саженец "+target.toShortString());
        KingdomNpcData.get(level.getServer()).setDirty();
        return true;
    }
    private static boolean fell(ServerLevel level,Villager npc,KingdomNpcData.Worker w,
                                KingdomForestData.Area area,BlockPos root) {
        if(!init()||!axe(w.fieldTool)||!authorized(level,root,w.employer,area)
            ||!validRoot(level,root,w.fieldTool)){
            CHOPPING.remove(npc);return status(level,w,"Дерево больше недоступно");
        }
        var chop=CHOPPING.get(npc);
        if(chop==null||!chop.area.equals(area.id())||!chop.root.equals(root)){
            chop=new Chop(area.id(),root);CHOPPING.put(npc,chop);
        }
        var sight=KingdomActionEngine.visibleMiningFace(level,npc,npc.getEyePosition(),root);
        if(!near(npc,root)||sight==null){
            chop.progress=0;chop.lastTick=-1;
            for(BlockPos at:usableStances(level,npc,root)){
                if(KingdomMineSupportBuilder.moveToStance(npc,at))
                    return status(level,w,"Идёт к дереву "+root.toShortString());
            }
            // The ground navigator of a villager refuses the littered floor
            // of a TFC forest. The real floor of the world is walked cell
            // by cell instead: no teleport and no change of any block.
            for(BlockPos at:usableStances(level,npc,root)){
                if(KingdomActionEngine.walkClearFloor(level,npc,at,.8))
                    return status(level,w,"Идёт к дереву "+root.toShortString());
                KingdomMineSupportBuilder.blockStance(npc,at);
            }
            CHOPPING.remove(npc);
            return status(level,w,"Нет свободного подхода к стволу "+root.toShortString());
        }
        npc.getNavigation().stop();
        npc.getLookControl().setLookAt(sight.getLocation().x,sight.getLocation().y,sight.getLocation().z);
        KingdomMinerVisuals.show(level,npc,w.fieldTool);
        npc.swing(InteractionHand.MAIN_HAND);
        long now=level.getGameTime();
        if(chop.lastTick==now)return false;
        if(chop.lastTick>=0&&now-chop.lastTick>10)chop.progress=0;
        chop.lastTick=now;
        BlockState state=level.getBlockState(root);
        float delta=chopProgress(state.getDestroySpeed(level,root),w.fieldTool.getDestroySpeed(state),
            !state.requiresCorrectToolForDrops()||w.fieldTool.isCorrectToolForDrops(state));
        if(delta<=0){CHOPPING.remove(npc);return status(level,w,"Топор не может срубить это дерево");}
        chop.progress+=delta;
        if(chop.progress<1)return status(level,w,"Рубит дерево "+root.toShortString());
        // Revalidate the whole natural tree and its actual land immediately
        // before invoking the same TFC routine as a player. No synthetic loot.
        List<BlockPos> tree=safeTree(level,root,w.employer,area,wood(area.sapling()));
        CHOPPING.remove(npc);
        if(tree.isEmpty())return status(level,w,"Дерево пересекает чужую землю или недоступный участок");
        if(!NpcFieldWork.canFit(w,List.of(new ItemStack(Items.OAK_LOG,Math.min(64,tree.size())))))
            return status(level,w,"Нет места для древесины в рабочей сумке");
        var fake=FakePlayerFactory.get(level,new GameProfile(w.employer,"KingdomWorker"));
        ItemStack previous=fake.getItemInHand(InteractionHand.MAIN_HAND);
        fake.setPos(npc.position());
        fake.setItemInHand(InteractionHand.MAIN_HAND,w.fieldTool);
        // Leaf decay runs later, outside the synchronous native logging context.
        // Record only actual, legally owned leaves adjacent to this tree's wood.
        var forest=KingdomForestData.get(level.getServer());
        var canopy=new HashSet<BlockPos>();
        for(BlockPos log:tree)for(int dx=-7;dx<=7;dx++)for(int dy=-7;dy<=7;dy++)for(int dz=-7;dz<=7;dz++){
            BlockPos leaf=log.offset(dx,dy,dz);
            if(!level.hasChunkAt(leaf)||!canopy.add(leaf))continue;
            String leafId=BuiltInRegistries.BLOCK.getKey(level.getBlockState(leaf).getBlock()).toString();
            if(leafId.equals("tfc:wood/leaves/"+wood(area.sapling()))&&ownedHarvestLand(level,leaf,w.employer))
                forest.trackCanopy(level.dimension().location().toString(),leaf,w.entityId,area.sapling(),level.getGameTime());
        }
        var drops=new ArrayList<ItemEntity>();
        CURRENT.set(new HarvestContext(level,w.entityId,drops));
        try{
            nativeLogging.invoke(null,level,root,fake,w.fieldTool);
        }catch(ReflectiveOperationException|RuntimeException ex){
            available=false;
            System.err.println("[Kingdom] Native TFC tree felling unavailable: "+ex);
            return false;
        }finally{
            CURRENT.remove();
            fake.setItemInHand(InteractionHand.MAIN_HAND,previous);
        }
        boolean changed=false;
        for(ItemEntity entity:drops){
            if(!entity.isAlive()||entity.getItem().isEmpty())continue;
            ItemStack stack=entity.getItem();
            if(!NpcFieldWork.canFit(w,List.of(stack)))continue; // Leave genuine drop on ground.
            NpcFieldWork.put(w,stack.copy());
            entity.discard();
            w.fieldHarvested+=stack.getCount();
            changed=true;
        }
        if(w.fieldTool.isEmpty()||w.fieldTool.getDamageValue()>=w.fieldTool.getMaxDamage())
            w.fieldTool=ItemStack.EMPTY;
        boolean harvested=changed||!treeLog(level,root,wood(area.sapling()));
        if(harvested){
            w.workUnits++;w.skillXp++;w.energy=Math.max(0,w.energy-3);
            status(level,w,"Дерево срублено, несёт древесину на склад");
        }else status(level,w,"TFC не срубил выбранное дерево");
        KingdomNpcData.get(level.getServer()).setDirty();
        return harvested;
    }
    /** Pick only real tree drops marked by this NPC's native logging action. */
    private static boolean recoverDrops(ServerLevel level,Villager npc,KingdomNpcData.Worker w,
                                        KingdomForestData.Area area){
        var bounds=new AABB(area.minX()-12,area.y()-2,area.minZ()-12,
            area.maxX()+13,area.y()+36,area.maxZ()+13);
        for(ItemEntity item:level.getEntitiesOfClass(ItemEntity.class,bounds,
                entity->entity.isAlive()&&entity.getPersistentData().hasUUID(LOG_LOOT_OWNER)
                    &&w.entityId.equals(entity.getPersistentData().getUUID(LOG_LOOT_OWNER)))){
            ItemStack stack=item.getItem();
            if(stack.isEmpty()||!NpcFieldWork.canFit(w,List.of(stack)))return false;
            if(npc.distanceToSqr(item)>8){
                npc.getNavigation().moveTo(item,.8);
                return true; // Keep this physical pickup route until reached.
            }
            NpcFieldWork.put(w,stack.copy());
            w.fieldHarvested+=stack.getCount();
            item.discard();
            KingdomNpcData.get(level.getServer()).setDirty();
            return true;
        }
        return false;
    }
    private static boolean employedOnLumber(ServerLevel level,KingdomNpcData.Worker w){
        if(w.employer==null||!"lumberjack".equals(w.job)
            ||!KingdomNpcWorkday.employed(level.getServer(),w))return false;
        var firms=KingdomEnterpriseData.get(level.getServer());
        for(var contract:KingdomEnterprisePayrollData.get(level.getServer()).all()){
            if(!contract.active()||!contract.worker().equals(w.entityId)
                ||(!w.workplaceId.isBlank()&&!w.workplaceId.equals(
                    contract.enterprise().toString()))
                ||firms.kind(contract.enterprise())!=EnterpriseKind.LUMBER)continue;
            var firm=firms.find(contract.enterprise());var core=firms.core(contract.enterprise());
            if(firm!=null&&firm.owner().equals(w.employer)
                &&core!=null&&core.active()&&core.kind()==EnterpriseKind.LUMBER)
                return true;
        }
        return false;
    }
    public static BlockPos workSite(ServerLevel level,KingdomNpcData.Worker w){
        if(w.employer==null)return null;
        var firms=KingdomEnterpriseData.get(level.getServer());
        for(var contract:KingdomEnterprisePayrollData.get(level.getServer()).all()){
            if(!contract.active()||!contract.worker().equals(w.entityId)
                ||firms.kind(contract.enterprise())!=EnterpriseKind.LUMBER)continue;
            for(var area:KingdomForestData.get(level.getServer()).of(contract.enterprise())){
                if(area.enabled()&&area.dimension().equals(w.dimension)
                    &&level.hasChunkAt(area.center()))return area.center();
            }
        }
        return null;
    }
    public static boolean tick(ServerLevel level,Villager npc,KingdomNpcData.Worker w){
        if(w==null||!employedOnLumber(level,w)||!init()
            ||!KingdomNpcDuty.autonomousOrder(w.order)
            ||!"CONTINUE_ASSIGNED_JOB".equals(w.autonomousIntent)
            ||!NpcLife.ableToWork(w.ageYears,w.hunger,w.energy,w.contractPaused)
            ||!w.hasSource||!w.hasDestination
            ||!w.dimension.equals(level.dimension().location().toString())){
            CHOPPING.remove(npc);return false;
        }
        var firms=KingdomEnterpriseData.get(level.getServer());
        var rawSlot=KingdomWorkerWarehouse.raw(level,w);
        var finishedSlot=KingdomWorkerWarehouse.finished(level,w);
        if(!rawSlot.ok()||!finishedSlot.ok()){
            var problem=!rawSlot.ok()?rawSlot.problem():finishedSlot.problem();
            return status(level,w,KingdomWorkerWarehouse.message(problem));
        }
        Container raw=rawSlot.container();
        Container finished=finishedSlot.container();
        BlockPos source=rawSlot.pos();
        BlockPos dest=finishedSlot.pos();
        // Deliver carried physical goods first, even when the desired stock is full.
        // Only the goods of the enterprise are goods: the belongings of the
        // resident never reach the storage of the employer and must never
        // block the work with a delivery that can never happen.
        boolean hasGoods=w.fieldInventory.stream().anyMatch(stack->
            NpcFieldWork.deliverable(w,stack)&&!validSapling(BuiltInRegistries.ITEM
                .getKey(stack.getItem()).toString()));
        if(hasGoods){
            CHOPPING.remove(npc);
            var delivery=NpcFieldWork.deliver(level,npc,w);
            if(delivery.problem()!=KingdomWorkerWarehouse.Problem.NONE)
                return status(level,w,KingdomWorkerWarehouse.message(delivery.problem()));
            status(level,w,"Несёт древесину на склад");
            if(delivery.moved()||w.fieldInventory.stream().anyMatch(stack->
                NpcFieldWork.deliverable(w,stack)&&!validSapling(BuiltInRegistries.ITEM
                    .getKey(stack.getItem()).toString())))return delivery.moved();
        }
        long scanTick=level.getGameTime();
        boolean canScan=scanTick>=NEXT_SCAN.getOrDefault(npc,0L);
        if(canScan)NEXT_SCAN.put(npc,scanTick+10);
        String blocked="Нет активного лесного участка с выбранной породой";
        for(var contract:KingdomEnterprisePayrollData.get(level.getServer()).all()){
            if(!contract.active()||!contract.worker().equals(w.entityId)
                ||!w.workplaceId.isBlank()&&!w.workplaceId.equals(contract.enterprise().toString())
                ||firms.kind(contract.enterprise())!=EnterpriseKind.LUMBER)continue;
            for(var area:KingdomForestData.get(level.getServer()).of(contract.enterprise())){
                if(!area.enabled()||!area.dimension().equals(w.dimension)
                    ||!validSapling(area.sapling())
                    ||!level.hasChunkAt(area.center()))continue;
                String wood=wood(area.sapling());
                String log=logId(area.sapling());
                var stock=KingdomEnterpriseStock.inspect(level,contract.enterprise(),
                    log,EnterpriseBindingRole.FINISHED_STORAGE,dest);
                if(!stock.complete()){blocked="Не удалось проверить запас древесины на складе";continue;}
                // Real leftovers stay as uniquely marked world drops until collected.
                if(recoverDrops(level,npc,w,area))return true;
                // Harvest first; otherwise perpetual planting starves woodcutting.
                var limits=new EnterpriseStockPolicy.Thresholds(area.minLogs(),area.maxLogs());
                boolean allowedHarvest=KingdomForestData.get(level.getServer()).harvestAllowed(
                    area.id(),limits,stock.physical());
                if(!allowedHarvest){
                    CHOPPING.remove(npc);
                    if(plant(level,npc,w,area,raw,source))return true;
                    // The real reason of the stop: the planting spot, the
                    // sapling or the way to the forest.
                    String norm="норма запаса древесины: "+stock.physical()+"/"+area.maxLogs();
                    blocked=(PLANT_REASON.isEmpty()?"Достигнута "+norm:PLANT_REASON+" ("+norm+")");
                    continue;
                }
                if(!takeAxe(level,npc,w,raw,source)){
                    CHOPPING.remove(npc);
                    // The real reason of the stop: no tool on the shelf, no
                    // way to the shelf, or the walk to the shelf.
                    if(near(npc,source))return status(level,w,
                        KingdomWorkerWarehouse.message(KingdomWorkerWarehouse.Problem.NO_MATERIALS));
                    if(!KingdomWorkerWarehouse.reachable(npc,source))return status(level,w,
                        KingdomWorkerWarehouse.message(KingdomWorkerWarehouse.Problem.NO_PATH));
                    return status(level,w,"Идёт за топором");
                }
                Chop active=CHOPPING.get(npc);
                if(active!=null){
                    if(active.area.equals(area.id()))return fell(level,npc,w,area,active.root);
                    continue;
                }
                if(!canScan)continue;
                BlockPos best=null,physical=null;
                boolean sawSpecies=false,sawSafeTree=false;
                var roots=new ArrayList<BlockPos>();
                for(int x=area.minX();x<=area.maxX();x++)
                    for(int z=area.minZ();z<=area.maxZ();z++)
                        for(int y=area.y()-2;y<=area.y()+16;y++){
                            BlockPos p=new BlockPos(x,y,z);
                            if(!level.hasChunkAt(p)||!treeLog(level,p,wood))continue;
                            sawSpecies=true;
                            if(!authorized(level,p,w.employer,area)
                                    ||!validRoot(level,p,w.fieldTool)
                                    ||!level.hasChunkAt(p.below())
                                    ||level.getBlockState(p.below()).is(TFC_LOGS))continue;
                            roots.add(p);
                        }
                roots.sort(Comparator.comparingDouble(p->p.distSqr(npc.blockPosition())));
                String refusal=null;
                for(BlockPos candidate:roots){
                    var check=checkTree(level,candidate,w.employer,area,wood);
                    if(check.logs().isEmpty()){
                        if(refusal==null)refusal=check.blocker();
                        continue;
                    }
                    sawSafeTree=true;
                    boolean reachable=near(npc,candidate)
                        &&KingdomActionEngine.visibleMiningFace(level,npc,npc.getEyePosition(),candidate)!=null;
                    var stances=usableStances(level,npc,candidate);
                    if(!reachable)for(BlockPos at:stances){
                        if(at.equals(npc.blockPosition())||KingdomActionEngine.reaches(npc.getNavigation().createPath(at,0),at)){
                            reachable=true;break;
                        }
                    }
                    if(reachable){best=candidate;break;}
                    // A tree with a real stance is reachable: the resident
                    // walks the floor of the world to it when the ground
                    // navigator of a villager refuses that floor.
                    if(physical==null&&!stances.isEmpty())physical=candidate;
                    if(refusal==null)refusal="Нет свободного подхода к выбранным деревьям";
                }
                if(best==null)best=physical;
                if(best!=null){
                    if(fell(level,npc,w,area,best))return true;
                    return false;
                }
                if(sawSpecies){
                    blocked=refusal!=null?refusal:
                        (sawSafeTree?"Нет свободного подхода к выбранным деревьям":
                            "Деревья не готовы к рубке либо пересекают чужую землю");
                    continue;
                }
                if(plant(level,npc,w,area,raw,source))return true;
                blocked="Нет взрослых деревьев выбранной породы: "+wood;
            }
        }
        return canScan?status(level,w,blocked):false;
    }
}
