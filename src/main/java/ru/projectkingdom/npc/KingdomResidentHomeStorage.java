package ru.projectkingdom.npc;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.*;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.saveddata.SavedData;
import ru.projectkingdom.enterprise.EnterpriseBindingRole;

/** Personal custody is a reference to a real chest; moving never copies inventories. */
public final class KingdomResidentHomeStorage extends SavedData {
    public record Binding(UUID resident, UUID employer, String dimension, BlockPos bed, BlockPos chest) {}
    private final Map<UUID,Binding> bindings = new LinkedHashMap<>();
    public static KingdomResidentHomeStorage get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(KingdomResidentHomeStorage::load,
                KingdomResidentHomeStorage::new,"kingdom_resident_home_storage_v1");
    }
    public Binding binding(UUID resident) { return bindings.get(resident); }
    /** All personal bindings of the residents of the kingdom. */
    public Collection<Binding> bindings() { return List.copyOf(bindings.values()); }
    public synchronized boolean bind(Binding value) {
        if(value==null||value.resident()==null||value.employer()==null||value.dimension()==null
                ||net.minecraft.resources.ResourceLocation.tryParse(value.dimension())==null||value.bed()==null||value.chest()==null
                ||value.bed().distSqr(value.chest())>64)return false;
        for(var other:bindings.values())if(!other.resident().equals(value.resident())
                &&other.dimension().equals(value.dimension())&&other.chest().equals(value.chest()))return false;
        bindings.put(value.resident(),value);setDirty();return true;
    }
    /**
     * A housing binding of a resident: a real bed and a personal chest.
     *
     * <p>A free citizen of the kingdom has no employer, such a resident is
     * bound to his bed and his chest anyway. The chest of a resident is never
     * the chest of another resident.
     */
    public synchronized boolean bindHousing(UUID resident,UUID employer,String dimension,
                                            BlockPos bed,BlockPos chest) {
        if(resident==null||dimension==null||bed==null||chest==null
                ||net.minecraft.resources.ResourceLocation.tryParse(dimension)==null
                ||bed.distSqr(chest)>64)return false;
        for(var other:bindings.values())if(!other.resident().equals(resident)
                &&other.dimension().equals(dimension)&&other.chest().equals(chest))return false;
        bindings.put(resident,new Binding(resident,employer,dimension,bed.immutable(),chest.immutable()));
        setDirty();return true;
    }
    /** The personal chest of a resident is released; the belongings stay in the chest. */
    public synchronized boolean unbind(UUID resident) {
        if(resident==null||bindings.remove(resident)==null)return false;
        setDirty();return true;
    }
    public static KingdomResidentHomeStorage load(CompoundTag root) {
        var data=new KingdomResidentHomeStorage();
        for(Tag raw:root.getList("Bindings",Tag.TAG_COMPOUND)) {
            CompoundTag t=(CompoundTag)raw;
            if(!t.hasUUID("Resident")||!t.contains("Bed",Tag.TAG_LONG)
                    ||!t.contains("Chest",Tag.TAG_LONG))continue;
            data.bindHousing(t.getUUID("Resident"),t.hasUUID("Employer")?t.getUUID("Employer"):null,
                    t.getString("Dimension"),BlockPos.of(t.getLong("Bed")),BlockPos.of(t.getLong("Chest")));
        }
        return data;
    }
    @Override public CompoundTag save(CompoundTag root) {
        ListTag list=new ListTag();
        for(var b:bindings.values()) {var t=new CompoundTag();t.putUUID("Resident",b.resident());
            if(b.employer()!=null)t.putUUID("Employer",b.employer());t.putString("Dimension",b.dimension());
            t.putLong("Bed",b.bed().asLong());t.putLong("Chest",b.chest().asLong());list.add(t);}
        root.put("Bindings",list);return root;
    }
    public static boolean authorized(ServerPlayer player,KingdomNpcData.Worker worker,Villager npc) {
        if (player==null||worker==null||npc==null||!npc.isAlive()) return false;
        if (player.distanceToSqr(npc)>64||!player.hasLineOfSight(npc)) return false;
        if (player.hasPermissions(2)) return true;
        if (player.getUUID().equals(worker.employer)) return true;
        // A free citizen of the kingdom has no employer: the owner of the
        // settlement of the resident may bind the bed and the chest.
        if (worker.employer!=null) return false;
        var civics=ru.projectkingdom.npc.KingdomCivicsData.get(player.getServer());
        var home=worker.hasHome?new BlockPos(worker.homeX,worker.homeY,worker.homeZ):null;
        if(home==null)return false;
        var town=civics.townAt(player.serverLevel(),home);
        if(town==null)return false;
        return player.getUUID().equals(civics.plotOwner(player.serverLevel().dimension().location().toString(),
                home.getX()>>4,home.getZ()>>4));
    }
    static boolean enterpriseRole(String role) {
        return role!=null&&!"не назначено".equals(role);
    }
    public static boolean enterpriseStorage(ServerLevel level,BlockPos pos) {
        String dim=level.dimension().location().toString();
        if(enterpriseRole(KingdomTerritories.get(level.getServer()).role(level,pos)))return true;
        var firms=KingdomEnterpriseData.get(level.getServer());
        for(var firm:firms.all()) {
            for(var role:EnterpriseBindingRole.values()) {var b=firms.storageBinding(firm.id(),role);
                if(b!=null&&dim.equals(b.dimension())&&pos.equals(b.pos()))return true;}
            var core=firms.core(firm.id());
            if(core!=null&&dim.equals(core.dimension())&&pos.asLong()==core.packedPos())return true;
        }
        for(var w:KingdomNpcData.get(level.getServer()).all())if(dim.equals(w.dimension)
                &&(w.hasSource&&pos.equals(new BlockPos(w.sourceX,w.sourceY,w.sourceZ))
                ||w.hasDestination&&pos.equals(new BlockPos(w.destX,w.destY,w.destZ))))return true;
        return false;
    }
    /**
     * The personal chest of a resident.
     *
     * <p>A chest of TerraFirmaCraft is a chest too: it is a real single chest
     * of the world, only its block is another one. The chest of an enterprise
     * is never the chest of a resident.
     */
    public static ChestBlockEntity chest(ServerLevel level,BlockPos pos) {
        if(level==null||pos==null||!level.hasChunkAt(pos))return null;
        var state=level.getBlockState(pos);
        if(!(state.getBlock() instanceof ChestBlock))return null;
        if(state.hasProperty(ChestBlock.TYPE)&&state.getValue(ChestBlock.TYPE)!=ChestType.SINGLE)return null;
        if(enterpriseStorage(level,pos))return null;
        var entity=level.getBlockEntity(pos);
        return entity instanceof ChestBlockEntity chest?chest:null;
    }
    public String assignChest(ServerPlayer player,KingdomNpcData.Worker worker,Villager npc,BlockPos pos) {
        if(!authorized(player,worker,npc)||player.distanceToSqr(pos.getX()+.5,pos.getY()+.5,pos.getZ()+.5)>64)
            return "Нет прав или житель слишком далеко.";
        var level=player.serverLevel();
        var bed=KingdomResidentHome.bedOf(level,npc,worker);
        if(bed==null||bed.distSqr(pos)>64)
            return "Сначала закрепите настоящую кровать; сундук должен быть в 8 блоках от неё.";
        if(!player.hasPermissions(2)&&!KingdomTerritories.get(level.getServer()).canUse(level,pos,player.getUUID()))
            return "Сундук находится на чужой территории.";
        if(chest(level,pos)==null)return "Нужен одиночный сундук, не склад предприятия.";
        var old=binding(worker.entityId);
        if(old!=null&&(!old.dimension().equals(level.dimension().location().toString())||!old.chest().equals(pos))) {
            var oldLevel=level.getServer().getLevel(net.minecraft.resources.ResourceKey.create(
                net.minecraft.core.registries.Registries.DIMENSION,new net.minecraft.resources.ResourceLocation(old.dimension())));
            if(oldLevel==null||!oldLevel.hasChunkAt(old.chest())
                    ||!(oldLevel.getBlockEntity(old.chest()) instanceof ChestBlockEntity previous)||!previous.isEmpty())
                return "Переезд ожидает: освободите и загрузите прежний личный сундук. Привязка сохранена.";
        }
        if(!bind(new Binding(worker.entityId,worker.employer,level.dimension().location().toString(),bed,pos.immutable())))
            return "Этот сундук уже закреплён за другим жителем.";
        return "Личный сундук закреплён. Пища используется только рядом с ним.";
    }
    public static void tick(ServerLevel level,Villager npc,KingdomNpcData.Worker worker) {
        if(worker.hunger>=50||level.getGameTime()-worker.lastMealTick<200)return;
        var b=get(level.getServer()).binding(worker.entityId);
        if(b==null||!Objects.equals(b.employer(),worker.employer)||!b.dimension().equals(level.dimension().location().toString()))return;
        var bed=KingdomResidentHome.bedOf(level,npc,worker);
        if(bed==null||!bed.equals(b.bed())
                ||npc.distanceToSqr(b.chest().getX()+.5,b.chest().getY()+.5,b.chest().getZ()+.5)>6.25)return;
        var chest=chest(level,b.chest());if(chest==null)return;
        for(int slot=0;slot<chest.getContainerSize();slot++) {
            ItemStack before=chest.getItem(slot).copy();if(KingdomNpcNutrition.inspect(before)==null)continue;
            if(consumeOne(chest,slot,item->KingdomNpcNutrition.eatPhysical(npc,worker,item)))
                KingdomNpcData.get(level.getServer()).setDirty();
            return;
        }
    }
    /** Exact vanilla-container snapshot rollback; never use with capability wrappers. */
    static boolean consumeOne(net.minecraft.world.Container chest,int slot,java.util.function.Predicate<ItemStack> eat) {
        ItemStack before=chest.getItem(slot).copy();
        if(before.isEmpty())return false;
        ItemStack removed=chest.removeItem(slot,1);
        ItemStack remaining=chest.getItem(slot);
        if(removed.getCount()!=1||!ItemStack.isSameItemSameTags(before,removed)
                ||remaining.getCount()!=before.getCount()-1
                ||!remaining.isEmpty()&&!ItemStack.isSameItemSameTags(before,remaining)) {
            chest.setItem(slot,before);chest.setChanged();return false;
        }
        boolean eaten=eat.test(removed);
        if(!eaten)chest.setItem(slot,before);
        chest.setChanged();return eaten;
    }
}
