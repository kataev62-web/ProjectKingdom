package ru.projectkingdom.npc;

import java.util.Comparator;
import java.util.UUID;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import ru.projectkingdom.enterprise.EnterpriseCoreMenu;

/** A read-only staff directory. Opening a resident still requires proximity and authority. */
public final class KingdomWorkRoster extends KingdomWorkMenu {
    private final ServerPlayer viewer;
    private final EnterpriseCoreMenu core;
    private final SimpleContainer display;
    private final UUID[] shown=new UUID[ResidentWorkPages.SIZE];
    private int page, last;

    public static boolean open(ServerPlayer viewer, EnterpriseCoreMenu core) {
        if(!allowed(viewer,core))return false;
        viewer.openMenu(new SimpleMenuProvider((id,inventory,player)->
                new KingdomWorkRoster(id,viewer,core,new SimpleContainer(27)),
                windowTitle(WorkPage.ROSTER,"Сотрудники и заявки")));
        return true;
    }

    private static boolean allowed(ServerPlayer player,EnterpriseCoreMenu core) {
        return core.stillValid(player) && KingdomEnterpriseData.get(player.getServer())
                .mayManage(player.getUUID(),core.enterpriseId());
    }

    private KingdomWorkRoster(int id,ServerPlayer viewer,EnterpriseCoreMenu core,SimpleContainer display) {
        super(MenuType.GENERIC_9x3,id,viewer.getInventory(),display,3);
        this.viewer=viewer;
        this.core=core;
        this.display=display;
        refresh();
    }

    private void icon(int slot, Item item, String title) {
        var stack=new ItemStack(item);
        stack.setHoverName(Component.literal(KingdomResidentNeedsView.tooltip(title)));
        display.setItem(slot,stack);
    }

    private void refresh() {
        display.clearContent();
        java.util.Arrays.fill(shown,null);
        var server=viewer.getServer();
        var payroll=KingdomEnterprisePayrollData.get(server);
        var team=KingdomNpcData.get(server).all().stream().filter(w->{
            var contract=payroll.contract(core.enterpriseId(),w.entityId);
            return contract!=null && contract.active();
        }).sorted(Comparator.comparingInt(w->w.id)).toList();
        last=ResidentWorkPages.last(team.size());
        page=Math.min(page,last);
        for(int slot=0;slot<shown.length;slot++){
            int index=ResidentWorkPages.index(page,slot,team.size());
            if(index<0)break;
            var w=team.get(index);
            shown[slot]=w.entityId;
            var entity=viewer.serverLevel().getEntity(w.entityId);
            String state="Житель вне зоны загрузки";
            Item symbol=Items.GRAY_DYE;
            if(entity instanceof net.minecraft.world.entity.npc.Villager resident && resident.isAlive()){
                var status=KingdomNpcWorkDiagnostics.forWorker(viewer.serverLevel(),resident,w);
                symbol=status.warning()?Items.RED_DYE:Items.LIME_DYE;
                state=status.message()+" | "+(viewer.distanceToSqr(resident)<=64?
                        "ЛКМ: управление рядом с жителем":"Для управления подойдите к жителю");
            }
            icon(slot,symbol,w.name+" | "+KingdomProfessionRegistry.title(w.job)+" | "+state+" | "
                    +ResidentWorkPages.supply(w.supplyStatus));
        }
        if(page>0)icon(18,Items.ARROW,"Предыдущая страница");
        icon(22,Items.BOOK,"Жителей по договору: "+team.size()+" | Страница "+(page+1)+" из "+(last+1)+" | Обновить");
        if(page<last)icon(25,Items.ARROW,"Следующая страница");
        icon(26,Items.OAK_DOOR,"Закрыть");
        broadcastChanges();
    }

    @Override public boolean stillValid(Player player){return player==viewer && allowed(viewer,core);}
    @Override public ItemStack quickMoveStack(Player player,int index){return ItemStack.EMPTY;}
    @Override public void clicked(int slot,int button,ClickType type,Player player){
        if(!stillValid(player) || button!=0 || type!=ClickType.PICKUP)return;
        if(slot==26){viewer.closeContainer();return;}
        if(slot==18 && page>0)page--;
        else if(slot==25 && page<last)page++;
        else if(slot>=0 && slot<shown.length && shown[slot]!=null){
            UUID id=shown[slot];
            var w=KingdomNpcData.get(viewer.getServer()).findByEntity(id);
            var contract=KingdomEnterprisePayrollData.get(viewer.getServer()).contract(core.enterpriseId(),id);
            var entity=viewer.serverLevel().getEntity(id);
            if(w!=null && contract!=null && contract.active() && entity!=null && entity.isAlive()
                    && viewer.distanceToSqr(entity)<=64 && (viewer.getUUID().equals(w.employer)||viewer.hasPermissions(2))){
                KingdomNpcMod.openNpcManagement(viewer,w.id);
                return;
            }
            viewer.sendSystemMessage(Component.literal("Управление доступно работодателю рядом с сотрудником."));
        } else if(slot!=22)return;
        refresh();
    }

    @Override protected WorkPage workPage(){
        return WorkPage.ROSTER;
    }
}
