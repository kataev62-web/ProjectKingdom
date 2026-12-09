package ru.projectkingdom.npc;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import ru.projectkingdom.enterprise.*;
import ru.projectkingdom.quest.*;
import static ru.projectkingdom.quest.AvalonQuestHooks.Fact.*;

/** Player vocational order; reuses the enterprise's physical raw storage and verified cash payout. */
public final class AvalonWorkDelivery {
    private AvalonWorkDelivery(){}
    private static List<ItemStack> snapshot(Container c){var out=new ArrayList<ItemStack>();for(int i=0;i<c.getContainerSize();i++)out.add(c.getItem(i).copy());return out;}
    private static void restore(Container c,List<ItemStack> old){for(int i=0;i<old.size();i++)c.setItem(i,old.get(i));c.setChanged();}
    public static String submit(ServerPlayer p,UUID id){
        if(!AvalonStartService.live(p))return "Действие доступно живому персонажу.";
        var s=p.getServer();var data=AvalonStartData.get(s);var job=data.vacancy(id);
        if(job==null||data.contract(p.getUUID(),id)!=AvalonStartData.Contract.ACTIVE||!AvalonStartService.available(s,job))return "Нет действующего оплачиваемого подряда.";
        var firms=KingdomEnterpriseData.get(s);var core=firms.core(job.enterprise());
        if(!p.serverLevel().dimension().location().toString().equals(core.dimension())||BlockPos.of(core.packedPos()).distSqr(p.blockPosition())>64
                ||!p.serverLevel().hasChunkAt(BlockPos.of(core.packedPos()))
                ||!(p.serverLevel().getBlockEntity(BlockPos.of(core.packedPos())) instanceof EnterpriseCoreBlockEntity desk)
                ||!desk.bound()||!job.enterprise().equals(desk.enterpriseId())||!job.owner().equals(desk.owner()))return "Подойдите к действующей стойке указанного предприятия.";
        var stock=EnterpriseAccessService.snapshot(p.serverLevel(),firms,job.enterprise(),EnterpriseBindingRole.RAW_STORAGE);
        var cash=EnterpriseAccessService.snapshot(p.serverLevel(),firms,job.enterprise(),EnterpriseBindingRole.CASHBOX);
        if(stock.status()!=EnterpriseAccessService.Status.BOUND_AVAILABLE||cash.status()!=EnterpriseAccessService.Status.BOUND_AVAILABLE
                ||stock.container()==null||cash.container()==null||stock.container()==cash.container()
                ||KingdomContainerAccess.samePhysicalStorage(p.serverLevel(),stock.position(),cash.position())
                ||!firms.atCounter(p,job.enterprise()))return "Склад или касса предприятия недоступны.";
        var inv=p.getInventory();var warehouse=stock.container();var oldPlayer=snapshot(inv);var oldStock=snapshot(warehouse);
        int remaining=job.quantity();List<Integer> slots=new ArrayList<>();List<ItemStack> goods=new ArrayList<>();
        for(int i=0;i<36&&remaining>0;i++){
            var stack=inv.getItem(i);
            if(stack.isEmpty()||!job.item().equals(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString())||KingdomCurrency.value(stack)>0||KingdomNpcNutrition.spoiled(stack))continue;
            int n=Math.min(stack.getCount(),remaining);slots.add(i);goods.add(stack.copyWithCount(n));remaining-=n;
        }
        if(remaining>0)return "Не хватает настоящих предметов требуемого вида.";
        // Preserve original TFC NBT; if a physical inventory refuses anything, roll back the whole un-paid delivery.
        try{
            for(int i=0;i<slots.size();i++){
                var item=goods.get(i);var removed=inv.removeItem(slots.get(i),item.getCount());
                if(!ItemStack.isSameItemSameTags(removed,item)||removed.getCount()!=item.getCount()
                        ||!KingdomResidentInventory.insert(warehouse,removed))throw new IllegalStateException("Stock refused delivery");
            }
            if(!firms.payVerifiedWage(p,job.enterprise(),job.copper()))throw new IllegalStateException("Cash payout denied");
        }catch(RuntimeException rejected){restore(inv,oldPlayer);restore(warehouse,oldStock);return "Не хватает места на складе, монет в кассе или места в кошельке; сдача отменена.";}
        if(!data.finish(p.getUUID(),id))throw new IllegalStateException("Contract changed after payment");
        AvalonQuestHooks.recordVerified(p,WORK_ACCEPTED);AvalonQuestHooks.recordVerified(p,WAGE_PAID);
        if(job.work().fact!=null)AvalonQuestHooks.recordVerified(p,job.work().fact);
        return "Работа принята, товар на складе; получено "+job.copper()+" медных из кассы предприятия.";
    }
}
