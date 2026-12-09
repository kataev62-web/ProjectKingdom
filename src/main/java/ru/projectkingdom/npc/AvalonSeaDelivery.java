package ru.projectkingdom.npc;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.entity.vehicle.ChestBoat;
import net.minecraft.world.item.ItemStack;
import ru.projectkingdom.enterprise.*;
import ru.projectkingdom.quest.*;
import static ru.projectkingdom.quest.AvalonQuestHooks.Fact.*;

/** Physical player training shipment between two existing waterfront enterprises of the same owner. */
public final class AvalonSeaDelivery {
    private AvalonSeaDelivery(){}
    public static final String TAG="KingdomAvalonShipment";
    private static List<ItemStack> snapshot(Container c){var out=new ArrayList<ItemStack>();for(int i=0;i<c.getContainerSize();i++)out.add(c.getItem(i).copy());return out;}
    private static void restore(Container c,List<ItemStack> old){for(int i=0;i<old.size();i++)c.setItem(i,old.get(i));c.setChanged();}
    public static boolean validRoute(KingdomEnterpriseData firms,AvalonSeaData.Route r){
        var a=firms.core(r.source());var b=firms.core(r.destination());var fa=firms.find(r.source());var fb=firms.find(r.destination());
        return a!=null&&b!=null&&fa!=null&&fb!=null&&a.active()&&b.active()&&r.owner().equals(a.owner())&&r.owner().equals(b.owner())
                &&r.owner().equals(fa.owner())&&r.owner().equals(fb.owner())&&a.dimension().equals(b.dimension())&&BlockPos.of(a.packedPos()).distSqr(BlockPos.of(b.packedPos()))>=4096;
    }
    private static Container storage(ServerPlayer p,KingdomEnterpriseData firms,UUID id){
        if(!firms.atCounter(p,id))return null;
        var raw=EnterpriseAccessService.snapshot(p.serverLevel(),firms,id,EnterpriseBindingRole.RAW_STORAGE);
        var cash=EnterpriseAccessService.snapshot(p.serverLevel(),firms,id,EnterpriseBindingRole.CASHBOX);
        return raw.status()==EnterpriseAccessService.Status.BOUND_AVAILABLE&&raw.container()!=null
            &&(cash.container()==null||!KingdomContainerAccess.samePhysicalStorage(p.serverLevel(),raw.position(),cash.position()))?raw.container():null;
    }
    public static String load(ServerPlayer p){
        if(!AvalonStartService.live(p))return "Недоступно.";
        var data=AvalonSeaData.get(p.getServer());var route=data.route();var firms=KingdomEnterpriseData.get(p.getServer());
        if(!AvalonStartData.get(p.getServer()).registered(p.getUUID())||route==null||!validRoute(firms,route)||data.voyage(p.getUUID())!=null)return "Нет доступного морского договора.";
        var raw=storage(p,firms,route.source());if(raw==null)return "Подойдите к складу отправления.";
        var boats=p.serverLevel().getEntitiesOfClass(ChestBoat.class,p.getBoundingBox().inflate(5),b->b.isAlive()&&b.isEmpty()&&!b.getPersistentData().contains(TAG));
        if(boats.size()!=1)return "Поставьте ровно одну пустую лодку с сундуком рядом со стойкой.";
        var boat=boats.get(0);int slot=-1;
        for(int i=0;i<raw.getContainerSize();i++){var st=raw.getItem(i);if(!st.isEmpty()&&route.item().equals(BuiltInRegistries.ITEM.getKey(st.getItem()).toString())&&st.getCount()>=route.count()&&!KingdomNpcNutrition.spoiled(st)&&raw.canTakeItem(raw,i,st)){slot=i;break;}}
        if(slot<0)return "На складе нет единой подходящей партии товара.";
        var old=snapshot(raw);var previous=snapshot(boat);var cargo=raw.removeItem(slot,route.count());
        if(cargo.getCount()!=route.count()||!KingdomResidentInventory.insert(boat,cargo.copy())||!data.start(p.getUUID(),boat.getUUID(),cargo.save(new CompoundTag()))){restore(raw,old);restore(boat,previous);return "Погрузка отменена.";}
        boat.getPersistentData().putUUID(TAG,p.getUUID());raw.setChanged();boat.setChanged();
        return "Партия погружена. Проплывите не менее 64 блоков по воде и доставьте эту лодку к складу назначения.";
    }
    public static String deliver(ServerPlayer p){
        if(!AvalonStartService.live(p))return "Недоступно.";
        var data=AvalonSeaData.get(p.getServer());var v=data.voyage(p.getUUID());var firms=KingdomEnterpriseData.get(p.getServer());
        if(v==null||!data.ready(p.getUUID())||!validRoute(firms,v.route))return "Нет готовой накладной; требуется не менее 64 блоков плавания.";
        var raw=storage(p,firms,v.route.destination());if(raw==null)return "Подойдите к складу назначения.";
        if(!(p.serverLevel().getEntity(v.boat) instanceof ChestBoat boat)||boat.distanceToSqr(p)>25||!boat.getPersistentData().hasUUID(TAG)||!p.getUUID().equals(boat.getPersistentData().getUUID(TAG)))return "Нужна та же грузовая лодка у склада.";
        var cargo=ItemStack.of(v.manifest);int total=0;
        for(int i=0;i<boat.getContainerSize();i++){var st=boat.getItem(i);if(st.isEmpty())continue;if(!ItemStack.isSameItemSameTags(cargo,st))return "Содержимое не соответствует накладной.";total+=st.getCount();}
        if(total!=cargo.getCount()||KingdomNpcNutrition.spoiled(cargo))return "Партия груза изменена или испорчена.";
        var old=snapshot(raw);var previous=snapshot(boat);boat.clearContent();
        if(!KingdomResidentInventory.insert(raw,cargo.copy())||!firms.payVerifiedWage(p,v.route.destination(),v.route.fee())){restore(raw,old);restore(boat,previous);return "Не хватает места на складе или настоящей оплаты. Разгрузка отменена.";}
        if(!data.finish(p.getUUID()))throw new IllegalStateException("Voyage changed after payout");
        boat.getPersistentData().remove(TAG);boat.setChanged();raw.setChanged();
        AvalonQuestHooks.recordVerified(p,SEA_DELIVERED);AvalonQuestHooks.recordVerified(p,CARGO_DELIVERED);AvalonQuestHooks.recordVerified(p,WAGE_PAID);
        return "Груз принят, получено "+v.route.fee()+" медных монет.";
    }
    public static void tick(ServerPlayer p){
        var d=AvalonSeaData.get(p.getServer());var v=d.voyage(p.getUUID());if(v==null||v.done())return;
        if(p.getVehicle() instanceof ChestBoat boat&&boat.getUUID().equals(v.boat)&&boat.getPersistentData().hasUUID(TAG)
            &&p.getUUID().equals(boat.getPersistentData().getUUID(TAG))
            &&(boat.isInWater()||p.serverLevel().getFluidState(boat.blockPosition().below()).is(net.minecraft.tags.FluidTags.WATER)))
            d.sample(p.getUUID(),boat.getUUID(),boat.position());
        else d.sample(p.getUUID(),null,null);
    }
}
