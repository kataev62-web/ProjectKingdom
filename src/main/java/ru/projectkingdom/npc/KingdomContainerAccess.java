package ru.projectkingdom.npc;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.CompoundContainer;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.items.IItemHandlerModifiable;

/**
 * Safe, loaded-block storage resolver shared by binding and transactions.
 * Vanilla containers are used directly. Modded inventories (including Forge
 * storages that don't implement vanilla Container) need a mutable item handler.
 * A read-only capability is deliberately rejected: balances must never be
 * credited for a storage where real item stacks cannot be written.
 *
 * <p>Ancient Warfare warehouses are supported as well. Their control block is
 * not a real chest: the goods live in the storage blocks of the network and
 * are reached through the control. Such a network is addressed by type, not by
 * slot, so it implements {@link BulkContainer}.
 */
public final class KingdomContainerAccess {
    private KingdomContainerAccess() {}

    /** A storage that takes and returns whole stacks by type, not by slot. */
    public interface BulkContainer {
        /** Puts the stack into the storage and returns the number of inserted items. */
        int insert(ItemStack stack);
        /** Takes the given count of the sample out of the storage. */
        int extract(ItemStack sample, int count);
    }

    private static final String AW_CONTROL_BLOCK = "ancientwarfare:warehouse_control";
    private static final String AW_STORAGE_PREFIX = "ancientwarfare:warehouse_storage_";
    private static final String AW_CONTROL_CLASS =
        "net.shadowmage.ancientwarfare.core.tile.WarehouseControlBlockEntity";
    private static final String AW_STORAGE_CLASS =
        "net.shadowmage.ancientwarfare.core.tile.WarehouseStorageBlockEntity";

    public static Container resolve(ServerLevel level,BlockPos pos) {
        if(level==null||pos==null||!level.hasChunkAt(pos))return null;
        BlockEntity entity=level.getBlockEntity(pos);
        if(entity==null)return null;
        String blockId=BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock()).toString();
        if(AW_CONTROL_BLOCK.equals(blockId)){
            Container warehouse=ancientWarfare(level,entity);
            if(warehouse!=null)return warehouse;
        }
        if(blockId.startsWith(AW_STORAGE_PREFIX)){
            // A storage block without its control holds nothing the NPC may use.
            Container warehouse=ancientWarfareStorage(level,entity);
            return warehouse;
        }
        if(entity instanceof Container container){
            var block=level.getBlockState(pos);
            if(block.getBlock() instanceof ChestBlock
                    && block.getValue(ChestBlock.TYPE)!=ChestType.SINGLE){
                for(Direction side:Direction.Plane.HORIZONTAL){
                    BlockPos otherPos=pos.relative(side);
                    if(!samePhysicalStorage(level,pos,otherPos))continue;
                    BlockEntity opposite=level.getBlockEntity(otherPos);
                    if(opposite instanceof Container other)return new CompoundContainer(container,other);
                }
            }
            return container;
        }
        var capability=entity.getCapability(ForgeCapabilities.ITEM_HANDLER);
        var option=capability.resolve();
        if(option.isEmpty() || !(option.get() instanceof IItemHandlerModifiable mutable))return null;
        if(mutable.getSlots()<1 || mutable.getSlots()>256)return null;
        return new ModdedContainer(entity,mutable);
    }

    /** Puts a real stack into a storage and returns the number of inserted items. */
    public static int insert(Container container,ItemStack stack){
        if(container==null||stack==null||stack.isEmpty())return 0;
        if(container instanceof BulkContainer bulk)return bulk.insert(stack);
        int inserted=0;
        for(int slot=0;slot<container.getContainerSize()&&inserted<stack.getCount();slot++){
            if(!container.canPlaceItem(slot,stack))continue;
            ItemStack current=container.getItem(slot);
            int limit=Math.min(stack.getMaxStackSize(),container.getMaxStackSize());
            if(current.isEmpty()){
                int count=Math.min(stack.getCount(),limit);
                ItemStack moved=stack.copy();
                moved.setCount(count);
                container.setItem(slot,moved);
                stack.shrink(count);
                inserted+=count;
            }else if(ItemStack.isSameItemSameTags(current,stack)){
                int count=Math.min(stack.getCount(),limit-current.getCount());
                if(count<=0)continue;
                current.grow(count);
                stack.shrink(count);
                inserted+=count;
            }
        }
        if(inserted>0)container.setChanged();
        return inserted;
    }

    /** Takes real items of one kind out of a storage and returns their number. */
    public static int extract(Container container,ItemStack sample,int count){
        if(container==null||sample==null||sample.isEmpty()||count<=0)return 0;
        if(container instanceof BulkContainer bulk)return bulk.extract(sample,count);
        int taken=0;
        for(int slot=0;slot<container.getContainerSize()&&taken<count;slot++){
            ItemStack current=container.getItem(slot);
            if(current.isEmpty()||!ItemStack.isSameItemSameTags(current,sample))continue;
            if(!container.canTakeItem(container,slot,current))continue;
            int amount=Math.min(count-taken,current.getCount());
            if(amount<=0)continue;
            ItemStack removed=container.removeItem(slot,amount);
            if(removed.isEmpty())continue;
            taken+=removed.getCount();
        }
        if(taken>0)container.setChanged();
        return taken;
    }

    /** A double chest is one physical inventory, even when bindings point to opposite halves. */
    public static boolean samePhysicalStorage(ServerLevel level,BlockPos first,BlockPos second){
        if(first.equals(second))return true;
        if(level==null||first==null||second==null
                ||first.distManhattan(second)!=1
                ||!level.hasChunkAt(first)||!level.hasChunkAt(second))return false;
        var a=level.getBlockState(first);
        var b=level.getBlockState(second);
        return a.getBlock() instanceof ChestBlock && b.is(a.getBlock())
                && a.getValue(ChestBlock.TYPE)!=ChestType.SINGLE
                && b.getValue(ChestBlock.TYPE)!=ChestType.SINGLE
                && a.getValue(ChestBlock.TYPE)!=b.getValue(ChestBlock.TYPE)
                && a.getValue(ChestBlock.FACING)==b.getValue(ChestBlock.FACING);
    }

    // --- Ancient Warfare warehouse ------------------------------------------

    private static Method awFindStorageBlocks,awInsertIntoStorage,awExtractFromStorage,
        awGetEntries,awEntryStack,awEntryCount,awGetMembership,awGetControllerPos;

    private static synchronized Method method(Class<?> type,String name,Class<?>... parameters){
        try{return type.getMethod(name,parameters);}
        catch(ReflectiveOperationException ex){return null;}
    }

    /** The real warehouse of an Ancient Warfare control block. */
    private static Container ancientWarfare(ServerLevel level,BlockEntity entity){
        try{
            Class<?> control=Class.forName(AW_CONTROL_CLASS);
            if(!control.isInstance(entity))return null;
            if(awFindStorageBlocks==null){
                awFindStorageBlocks=method(control,"findStorageBlocks");
                awInsertIntoStorage=method(control,"insertIntoStorage",net.minecraft.world.item.ItemStack.class);
                awExtractFromStorage=method(control,"extractFromStorage",
                    net.minecraft.world.item.ItemStack.class,int.class);
            }
            if(awFindStorageBlocks==null||awInsertIntoStorage==null||awExtractFromStorage==null)return null;
            return new AncientWarfareContainer(entity);
        }catch(ReflectiveOperationException|LinkageError ex){return null;}
    }

    /** A storage block of a warehouse network leads to the control of that network. */
    private static Container ancientWarfareStorage(ServerLevel level,BlockEntity entity){
        try{
            Class<?> storageClass=Class.forName(AW_STORAGE_CLASS);
            if(!storageClass.isInstance(entity))return null;
            if(awGetMembership==null){
                awGetMembership=method(storageClass,"getMembership");
                awGetControllerPos=method(awGetMembership==null?storageClass:awGetMembership.getReturnType(),
                    "getControllerPos");
            }
            if(awGetMembership==null||awGetControllerPos==null)return null;
            Object membership=awGetMembership.invoke(entity);
            if(membership==null)return null;
            Object controller=awGetControllerPos.invoke(membership);
            if(!(controller instanceof BlockPos pos))return null;
            if(!level.hasChunkAt(pos))return null;
            BlockEntity target=level.getBlockEntity(pos);
            if(target==null||target==entity)return null;
            return ancientWarfare(level,target);
        }catch(ReflectiveOperationException|LinkageError ex){return null;}
    }

    /**
     * The goods of an Ancient Warfare warehouse live in its storage blocks.
     * The NPC sees them as one storage of the enterprise.
     */
    private static final class AncientWarfareContainer implements Container,BulkContainer {
        private final BlockEntity control;
        AncientWarfareContainer(BlockEntity control){this.control=control;}
        private List<ItemStack> slots(){
            List<ItemStack> result=new ArrayList<>();
            try{
                Object storages=awFindStorageBlocks.invoke(control);
                if(!(storages instanceof List<?> blocks))return result;
                for(Object block:blocks){
                    Method getEntries=block.getClass().getMethod("getEntries");
                    Object rows=getEntries.invoke(block);
                    if(!(rows instanceof List<?> entries))continue;
                    for(Object entry:entries){
                        ItemStack stack=entryStack(entry);
                        long count=entryCount(entry);
                        if(stack==null||stack.isEmpty()||count<=0)continue;
                        ItemStack copy=stack.copy();
                        copy.setCount((int)Math.min(count,Integer.MAX_VALUE));
                        result.add(copy);
                    }
                }
            }catch(ReflectiveOperationException|RuntimeException ex){return result;}
            return result;
        }
        private ItemStack entryStack(Object entry){
            try{
                if(awEntryStack==null)awEntryStack=entry.getClass().getMethod("stack");
                Object stack=awEntryStack.invoke(entry);
                return stack instanceof ItemStack value?value:null;
            }catch(ReflectiveOperationException|RuntimeException ex){return null;}
        }
        private long entryCount(Object entry){
            try{
                if(awEntryCount==null)awEntryCount=entry.getClass().getMethod("count");
                Object count=awEntryCount.invoke(entry);
                return count instanceof Number value?value.longValue():0L;
            }catch(ReflectiveOperationException|RuntimeException ex){return 0L;}
        }
        @Override public int insert(ItemStack stack){
            if(stack==null||stack.isEmpty())return 0;
            try{
                ItemStack remainder=(ItemStack)awInsertIntoStorage.invoke(control,stack.copy());
                int left=remainder==null?stack.getCount():remainder.getCount();
                int inserted=stack.getCount()-left;
                if(inserted>0)control.setChanged();
                return Math.max(0,inserted);
            }catch(ReflectiveOperationException|RuntimeException ex){return 0;}
        }
        @Override public int extract(ItemStack sample,int count){
            if(sample==null||sample.isEmpty()||count<=0)return 0;
            try{
                ItemStack taken=(ItemStack)awExtractFromStorage.invoke(control,sample.copy(),count);
                int amount=taken==null?0:taken.getCount();
                if(amount>0)control.setChanged();
                return amount;
            }catch(ReflectiveOperationException|RuntimeException ex){return 0;}
        }
        @Override public int getContainerSize(){return slots().size();}
        @Override public int getMaxStackSize(){return 64;}
        @Override public boolean isEmpty(){return slots().isEmpty();}
        @Override public ItemStack getItem(int slot){
            List<ItemStack> current=slots();
            return slot>=0&&slot<current.size()?current.get(slot):ItemStack.EMPTY;
        }
        @Override public ItemStack removeItem(int slot,int count){
            if(slot<0||count<=0)return ItemStack.EMPTY;
            ItemStack sample=getItem(slot);
            if(sample.isEmpty())return ItemStack.EMPTY;
            int amount=extract(sample,count);
            if(amount<=0)return ItemStack.EMPTY;
            ItemStack removed=sample.copy();
            removed.setCount(amount);
            return removed;
        }
        @Override public ItemStack removeItemNoUpdate(int slot){return removeItem(slot,1);}
        @Override public void setItem(int slot,ItemStack stack){
            if(slot<0||stack==null||stack.isEmpty())return;
            ItemStack current=getItem(slot);
            if(!current.isEmpty()&&ItemStack.isSameItemSameTags(current,stack)){
                int difference=current.getCount()-stack.getCount();
                if(difference>0)extract(current,difference);
                return;
            }
            insert(stack);
        }
        @Override public void setChanged(){control.setChanged();}
        @Override public boolean stillValid(Player player){
            return control.getLevel()!=null
                && control.getLevel().getBlockEntity(control.getBlockPos())==control
                && player.distanceToSqr(control.getBlockPos().getX()+0.5,
                    control.getBlockPos().getY()+0.5,control.getBlockPos().getZ()+0.5)<=64;
        }
        @Override public void clearContent(){
            for(ItemStack stack:slots())if(!stack.isEmpty())extract(stack,stack.getCount());
        }
        @Override public boolean canPlaceItem(int slot,ItemStack stack){
            return slot>=0&&slot<getContainerSize()&&stack!=null&&!stack.isEmpty();
        }
        @Override public boolean canTakeItem(Container target,int slot,ItemStack stack){
            return slot>=0&&slot<getContainerSize()&&!getItem(slot).isEmpty();
        }
    }

    private static final class ModdedContainer implements Container {
        private final BlockEntity entity;
        private final IItemHandlerModifiable handler;
        private ModdedContainer(BlockEntity entity,IItemHandlerModifiable handler){
            this.entity=entity;this.handler=handler;
        }
        @Override public int getContainerSize(){return handler.getSlots();}
        @Override public int getMaxStackSize(){
            int limit=64;
            for(int i=0;i<handler.getSlots();i++){
                int slots=handler.getSlotLimit(i);
                if(slots>0)limit=Math.min(limit,slots);
            }
            return Math.max(1,limit);
        }
        @Override public boolean isEmpty(){
            for(int i=0;i<handler.getSlots();i++)if(!handler.getStackInSlot(i).isEmpty())return false;
            return true;
        }
        @Override public ItemStack getItem(int slot) {
            return slot>=0&&slot<handler.getSlots()?handler.getStackInSlot(slot):ItemStack.EMPTY;
        }
        @Override public ItemStack removeItem(int slot,int count){
            if(slot<0||slot>=handler.getSlots()||count<=0)return ItemStack.EMPTY;
            var removed=handler.extractItem(slot,count,false);
            if(!removed.isEmpty())entity.setChanged();
            return removed;
        }
        @Override public ItemStack removeItemNoUpdate(int slot){
            if(slot<0||slot>=handler.getSlots())return ItemStack.EMPTY;
            ItemStack current=handler.getStackInSlot(slot).copy();
            if(!current.isEmpty())handler.setStackInSlot(slot,ItemStack.EMPTY);
            return current;
        }
        @Override public void setItem(int slot,ItemStack stack){
            if(slot<0||slot>=handler.getSlots())return;
            if(ItemStack.matches(handler.getStackInSlot(slot),stack))return;
            if(!stack.isEmpty() && (!handler.isItemValid(slot,stack)
                    ||stack.getCount()>handler.getSlotLimit(slot)))return;
            handler.setStackInSlot(slot,stack.copy());entity.setChanged();
        }
        @Override public void setChanged(){entity.setChanged();}
        @Override public boolean stillValid(Player player){
            return entity.getLevel()!=null && entity.getLevel().getBlockEntity(entity.getBlockPos())==entity
                && player.distanceToSqr(entity.getBlockPos().getX()+0.5,
                        entity.getBlockPos().getY()+0.5,entity.getBlockPos().getZ()+0.5)<=64;
        }
        @Override public void clearContent(){
            for(int i=0;i<handler.getSlots();i++)handler.setStackInSlot(i,ItemStack.EMPTY);
            entity.setChanged();
        }
        @Override public boolean canPlaceItem(int slot,ItemStack stack){
            return slot>=0&&slot<handler.getSlots()&&handler.isItemValid(slot,stack)
                &&stack.getCount()<=handler.getSlotLimit(slot);
        }
        @Override public boolean canTakeItem(Container target,int slot,ItemStack stack){
            return slot>=0&&slot<handler.getSlots()
                &&!handler.extractItem(slot,1,true).isEmpty();
        }
    }
}
