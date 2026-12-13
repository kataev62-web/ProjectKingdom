package ru.projectkingdom.npc;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.Container;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.AxeItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.PickaxeItem;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Server-side, physical actions only. Limited to LOADED chunks and bounded search.
 * Vanilla crop implementation. TFC/Crea​te require recipe/station-specific adapters.
 */
public final class NpcFieldWork {
    private NpcFieldWork() {}

    static boolean residentFood(ItemStack stack){
        return stack!=null&&!stack.isEmpty()
            &&(stack.getItem().isEdible()||KingdomNpcNutrition.hasFoodCapability(stack));
    }
    public static final int MAX_CARRIED = 9 * 64;
    private static final int RADIUS = 6;

    private static boolean eligible(KingdomNpcData.Worker w) {
        return w.ageYears >= 18 && w.hunger >= 20 && w.energy >= 15 && !w.contractPaused;
    }
    private static boolean land(ServerLevel level, BlockPos pos, KingdomNpcData.Worker w) {
        UUID owner = KingdomTerritories.get(level.getServer()).owner(level,pos);
        // Employees never work outside their employer's land. Independents never take from claimed plots.
        return w.employer == null ? owner == null : w.employer.equals(owner);
    }
    private static int carried(KingdomNpcData.Worker w) {
        int total=0; for(ItemStack stack:w.fieldInventory)total+=stack.getCount(); return total;
    }
    static boolean canFit(KingdomNpcData.Worker w,List<ItemStack> drops) {
        int n=carried(w);for(ItemStack stack:drops)n+=stack.getCount();return n<=MAX_CARRIED;
    }
    static void put(KingdomNpcData.Worker w, ItemStack item) {
        if(item.isEmpty())return;
        // The goods that the Kingdom itself hands over are the cargo of the
        // enterprise; the personal belongings of the resident never are.
        if(!KingdomResidentInventory.isPersonalBelonging(item))KingdomProfessionWork.markCargo(w,item);
        ItemStack remaining=item.copy();
        for(ItemStack stack:w.fieldInventory)if(ItemStack.isSameItemSameTags(stack,remaining)){
            int add=Math.min(stack.getMaxStackSize()-stack.getCount(),remaining.getCount());
            if(add>0){stack.grow(add);remaining.shrink(add);}if(remaining.isEmpty())return;
        }
        while(!remaining.isEmpty()){
            int add=Math.min(remaining.getCount(),remaining.getMaxStackSize());
            ItemStack next=remaining.copy();next.setCount(add);w.fieldInventory.add(next);remaining.shrink(add);
        }
    }
    private static ItemStack takeOne(KingdomNpcData.Worker w, net.minecraft.world.item.Item item) {
        for(int i=0;i<w.fieldInventory.size();i++){
            ItemStack s=w.fieldInventory.get(i);
            if(s.is(item)) { ItemStack one=s.split(1);if(s.isEmpty())w.fieldInventory.remove(i);return one; }
        }
        return ItemStack.EMPTY;
    }
    private static net.minecraft.world.item.Item replantSeed(BlockState state) {
        if(state.is(Blocks.WHEAT))return Items.WHEAT_SEEDS;
        if(state.is(Blocks.BEETROOTS))return Items.BEETROOT_SEEDS;
        if(state.is(Blocks.CARROTS))return Items.CARROT;
        if(state.is(Blocks.POTATOES))return Items.POTATO;
        return null;
    }
    private static String blockId(BlockState state) {
        return BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
    }
    /** TFC simple crops have a real age property and are harvested ONLY at the final age. */
    private static boolean matureSimpleTfcCrop(BlockState state) {
        if (!KingdomTfcFieldRules.simpleCrop(blockId(state), state.getBlock().getClass().getName()))
            return false;
        for (var property : state.getProperties()) {
            if (property instanceof IntegerProperty age && "age".equals(age.getName())) {
                int last = age.getPossibleValues().stream().mapToInt(Integer::intValue).max().orElse(-1);
                return last >= 0 && state.getValue(age) == last;
            }
        }
        return false;
    }
    private static boolean isCandidate(BlockState state,KingdomNpcData.Worker w) {
        if("farmer".equals(w.job))
            return (state.getBlock() instanceof CropBlock crop && crop.isMaxAge(state))
                || matureSimpleTfcCrop(state);
        if("lumberjack".equals(w.job))return state.is(BlockTags.LOGS);
        if("miner".equals(w.job))return state.is(BlockTags.MINEABLE_WITH_PICKAXE) &&
              (state.is(Blocks.STONE)||state.is(Blocks.DEEPSLATE)||state.is(Blocks.COAL_ORE)
                ||state.is(Blocks.IRON_ORE)||KingdomTfcFieldRules.ore(blockId(state)));
        return false;
    }
    private static boolean toolOk(BlockState state, KingdomNpcData.Worker w) {
        if(state.getBlock() instanceof CropBlock || matureSimpleTfcCrop(state))return true;
        if(state.is(BlockTags.LOGS))
            return w.fieldTool.is(ItemTags.AXES) || w.fieldTool.getItem() instanceof AxeItem;
        return (w.fieldTool.is(ItemTags.PICKAXES) || w.fieldTool.getItem() instanceof PickaxeItem)
            && w.fieldTool.isCorrectToolForDrops(state);
    }
    static ItemStack takeSeedById(KingdomNpcData.Worker w, String seedId) {
        for (int i = 0; i < w.fieldInventory.size(); i++) {
            ItemStack item = w.fieldInventory.get(i);
            if (!item.isEmpty() && seedId.equals(BuiltInRegistries.ITEM.getKey(item.getItem()).toString())) {
                ItemStack one = item.split(1);
                if (item.isEmpty()) w.fieldInventory.remove(i);
                return one;
            }
        }
        return ItemStack.EMPTY;
    }
    /** Borrow the actual tool from the RAW warehouse of the enterprise; never create tools. */
    static boolean borrowTool(ServerLevel level, Villager npc, KingdomNpcData.Worker w) {
        if(!w.fieldTool.isEmpty())return true;
        var slot=KingdomWorkerWarehouse.raw(level,w);
        if(!slot.ok())return false;
        BlockPos pos=slot.pos();
        Container c=slot.container();
        if(!KingdomWorkerWarehouse.inReach(npc,pos)){
            if("miner".equals(w.job))KingdomActionEngine.navigateMine(level,npc,w,pos,.8);
            else KingdomActionEngine.walkTo(level,npc,pos,.8);
            return false;
        }
        for(int i=0;i<c.getContainerSize();i++){
            ItemStack stack=c.getItem(i);
            if(("lumberjack".equals(w.job)&&(stack.is(ItemTags.AXES)||stack.getItem() instanceof AxeItem) ||
                "miner".equals(w.job)&&(stack.is(ItemTags.PICKAXES)||stack.getItem() instanceof PickaxeItem))
                && c.canTakeItem(c,i,stack)){
                ItemStack taken=c.removeItem(i,1);
                if(taken.isEmpty())continue;
                w.fieldTool=KingdomResidentInventory.markEnterpriseTool(taken);
                c.setChanged();KingdomNpcData.get(level.getServer()).setDirty();return true;
            }
        }
        return false;
    }
    /** The result of a delivery: what moved and what stopped the worker. */
    public record Delivery(boolean moved, KingdomWorkerWarehouse.Problem problem) {}

    /**
     * Whether the stack is a good of the enterprise that the delivery would
     * really hand over.
     *
     * <p>The belongings of the resident never reach the storage of the
     * employer. A resident that carries such a thing is not a resident that
     * carries goods: the work must not wait for a delivery that can never
     * happen.
     */
    public static boolean deliverable(KingdomNpcData.Worker w, ItemStack stack) {
        if (w == null || stack == null || stack.isEmpty()) return false;
        if (!KingdomProfessionWork.isCargo(w, stack)) return false;
        return !residentFood(stack);
    }

    /** Route harvested stock into a marked finished warehouse. Unemployed keep it in a persistent personal inventory. */
    static boolean deposit(ServerLevel level,Villager npc, KingdomNpcData.Worker w){
        return deliver(level,npc,w).moved();
    }
    /**
     * The real delivery of the goods of the enterprise. The personal
     * belongings of the resident never reach the storage of the employer and
     * the reason of a refusal is never hidden.
     */
    static Delivery deliver(ServerLevel level,Villager npc, KingdomNpcData.Worker w){
        if(w==null)return new Delivery(false,KingdomWorkerWarehouse.Problem.NOT_ASSIGNED);
        if(w.fieldInventory.isEmpty() || KingdomNpcFarmOwner.workOwner(level,w)==null)
            return new Delivery(false,KingdomWorkerWarehouse.Problem.NONE);
        var slot=KingdomWorkerWarehouse.finished(level,w);
        if(!slot.ok())return new Delivery(false,slot.problem());
        BlockPos pos=slot.pos();
        Container c=slot.container();
        if(!KingdomWorkerWarehouse.inReach(npc,pos)){
            if("miner".equals(w.job)){
                // The miner climbs his own shaft: the ground pathfinder cannot
                // plan a vertical ladder, so the route of the mine decides.
                var outcome=KingdomActionEngine.navigateMine(level,npc,w,pos,.8);
                if(outcome.status()==KingdomActionEngine.Status.MOVING)
                    return new Delivery(false,KingdomWorkerWarehouse.Problem.NONE);
                if(!KingdomWorkerWarehouse.inReach(npc,pos))
                    return new Delivery(false,KingdomWorkerWarehouse.Problem.NO_PATH);
            } else {
                // The doors of the route are physical obstacles: they are
                // opened before the reachability is judged, otherwise the
                // closed door of the hut would hide the real route.
                KingdomActionEngine.openDoorsOnRoute(level,npc,pos);
                if(!KingdomWorkerWarehouse.reachable(npc,pos))
                    return new Delivery(false,KingdomWorkerWarehouse.Problem.NO_PATH);
                var outcome=KingdomActionEngine.walkTo(level,npc,pos,.8);
                if(outcome.failed())
                    return new Delivery(false,KingdomWorkerWarehouse.Problem.NO_PATH);
                return new Delivery(false,KingdomWorkerWarehouse.Problem.NONE);
            }
        }
        boolean moved=false;
        java.util.Set<String> reservedSeeds=new java.util.HashSet<>();
        if("farmer".equals(w.job))for(var contract:KingdomEnterprisePayrollData.get(level.getServer()).all())
            if(contract.active() && contract.worker().equals(w.entityId))
                for(var field:KingdomFarmFieldData.get(level.getServer()).of(contract.enterprise()))
                    if(field.enabled() && !field.seedId().isBlank())reservedSeeds.add(field.seedId());
        for(int inv=0;inv<w.fieldInventory.size();){
            ItemStack s=w.fieldInventory.get(inv);
            // The finished warehouse is for saleable production, not resident
            // rations. Leave vanilla and TFC food (including spoiled TFC food,
            // whose capability is still present) in the resident's own bag.
            if(!KingdomProfessionWork.isCargo(w,s)){
                inv++;continue; // The belongings of the resident are not the goods of the enterprise.
            }
            if(residentFood(s)){
                inv++;continue;
            }
            if("miner".equals(w.job) && KingdomMineCargo.isSupply(s)) {
                inv++;continue; // Torches and TFC beams stay in the miner's supply bag.
            }
            if("lumberjack".equals(w.job)&&KingdomTfcForestry.usableAxe(s)){
                inv++;continue; // Keep real spare logging axes in the work bag.
            }
            if(reservedSeeds.contains(BuiltInRegistries.ITEM.getKey(s.getItem()).toString())
                    || ("lumberjack".equals(w.job)
                        && KingdomTfcForestry.validSapling(BuiltInRegistries.ITEM.getKey(
                            s.getItem()).toString()))
                    || ("farmer".equals(w.job) && KingdomFarmNutrition.recognized(s))){
                inv++;continue; // Keep genuine seeds in the NPC's persistent planting bag.
            }
            if(!KingdomWorkerWarehouse.hasRoom(c,s))
                return new Delivery(moved,KingdomWorkerWarehouse.Problem.NO_ROOM);
            int inserted=KingdomContainerAccess.insert(c,s);
            if(inserted>0){
                moved=true;
                // The ledger of the enterprise shrinks with the real goods.
                KingdomProfessionWork.consumeCargo(w,s,inserted);
            }
            if(s.isEmpty())w.fieldInventory.remove(inv);else inv++;
        }
        if(moved){c.setChanged();KingdomNpcData.get(level.getServer()).setDirty();}
        return new Delivery(moved,KingdomWorkerWarehouse.Problem.NONE);
    }
    /** Execute ONE bounded action; called per NPC once every 2 seconds, never on unloaded chunks. */
    public static boolean tick(ServerLevel level,Villager npc,KingdomNpcData.Worker w) {
        if(!eligible(w)||!w.dimension.equals(level.dimension().location().toString())||"stay".equals(w.order)||"haul".equals(w.order)||"follow".equals(w.order))return false;
        if (w.employer != null && !KingdomNpcDuty.autonomousOrder(w.order)) return false;
        if(!"farmer".equals(w.job)&&!"lumberjack".equals(w.job)&&!"miner".equals(w.job))return false;
        // Contracted miners use the enterprise mine; never random local ore searches.
        if("miner".equals(w.job) && w.employer != null)
            return KingdomMineWork.tick(level, npc, w);
        // Employed lumberjacks may act ONLY on configured protected forest plots.
        if("lumberjack".equals(w.job) && w.employer!=null)
            return KingdomTfcForestry.tick(level,npc,w);
        // Farm employees must respect the explicit fields and TFC climate plan.
        if("farmer".equals(w.job) && (w.employer!=null
                || KingdomNpcFarmOwner.ownedFarm(level.getServer(),w)!=null))
            return KingdomFarmWorker.tick(level,npc,w);
        if(w.employer!=null && !w.fieldInventory.isEmpty()){
            boolean deposited=deposit(level,npc,w);
            if(deposited || carried(w)>=MAX_CARRIED/2)return deposited;
        }
        if(carried(w)>MAX_CARRIED-64)return false;
        if(!"farmer".equals(w.job)&& !borrowTool(level,npc,w))return false;
        BlockPos center=npc.blockPosition();BlockPos target=null;
        double best=Double.MAX_VALUE;
        // Finite scan; never force-load chunks or harvest other owners' property.
        for(BlockPos p:BlockPos.betweenClosed(center.offset(-RADIUS,-2,-RADIUS),center.offset(RADIUS,2,RADIUS))){
            if(!level.hasChunkAt(p)||!land(level,p,w))continue;
            BlockState state=level.getBlockState(p);
            if(!isCandidate(state,w)||!toolOk(state,w))continue;
            double d=p.distSqr(center);if(d<best){best=d;target=p.immutable();}
        }
        if(target==null)return false;
        if(npc.distanceToSqr(target.getX()+0.5,target.getY()+0.5,target.getZ()+0.5)>6.25){
            npc.getNavigation().moveTo(target.getX()+0.5,target.getY(),target.getZ()+0.5,0.75);return false;
        }
        if(!level.hasChunkAt(target)||!land(level,target,w))return false;
        BlockState state=level.getBlockState(target);if(!isCandidate(state,w)||!toolOk(state,w))return false;
        BlockEntity be=level.getBlockEntity(target);
        ItemStack tool=w.fieldTool.isEmpty()?ItemStack.EMPTY:w.fieldTool;
        List<ItemStack> drops=Block.getDrops(state,level,target,be,npc,tool);
        if(drops.isEmpty()||!canFit(w,drops))return false;
        // Atomic server-side action: only break AFTER validating output capacity.
        if(!level.setBlock(target,Blocks.AIR.defaultBlockState(),3))return false;
        for(ItemStack drop:drops)put(w,drop);
        if(state.getBlock() instanceof CropBlock){
            var seed=replantSeed(state);
            if(seed!=null && !takeOne(w,seed).isEmpty())level.setBlock(target,state.getBlock().defaultBlockState(),3);
        }else if(matureSimpleTfcCrop(state)){
            // Real TFC loot tables drop seeds. Consume one harvested seed before planting.
            BlockState baby = state.getBlock().defaultBlockState();
            String seedId = KingdomTfcFieldRules.seeds(blockId(state));
            if (baby.canSurvive(level,target)) {
                ItemStack seed = takeSeedById(w,seedId);
                if (!seed.isEmpty() && !level.setBlock(target,baby,3)) put(w,seed);
            }
        }else if(!w.fieldTool.isEmpty()){
            w.fieldTool.hurt(1,level.random,null);
            if(w.fieldTool.getDamageValue()>=w.fieldTool.getMaxDamage())w.fieldTool=ItemStack.EMPTY;
        }
        w.fieldHarvested+=drops.stream().mapToInt(ItemStack::getCount).sum();
        w.skillXp++;w.energy=Math.max(0,w.energy-1);
        return true;
    }
}
