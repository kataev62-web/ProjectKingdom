package ru.projectkingdom.quest;

import java.util.*;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.*;
import net.minecraft.world.item.*;
import ru.projectkingdom.npc.*;
import static ru.projectkingdom.quest.AvalonQuestHooks.Fact.JOB_BOARD;

/** Read-only menu icons; all actions revalidate real positions, rights and stocks on the server. */
public final class AvalonStartMenu extends ChestMenu {
    private final ServerPlayer viewer;private final SimpleContainer content;
    private final Map<Integer,UUID> rows=new HashMap<>();private int page=0;private UUID selection;
    private boolean boardOpened,sea;
    private AvalonStartMenu(int id,Inventory inv,ServerPlayer player,SimpleContainer display){
        super(MenuType.GENERIC_9x3,id,inv,display,3);viewer=player;content=display;draw();
    }
    public static void open(ServerPlayer p){
        if(p==null||p.getServer()==null||!p.getServer().isSameThread())return;
        p.openMenu(new SimpleMenuProvider((id,inv,ignored)->new AvalonStartMenu(id,inv,p,new SimpleContainer(27)),Component.literal("Авалон — помощь и работа")));
    }
    private void icon(int slot,Item item,String name,String... details){
        var stack=new ItemStack(item);stack.setHoverName(Component.literal(name));
        if(details.length>0){var lore=new net.minecraft.nbt.ListTag();for(String d:details)lore.add(net.minecraft.nbt.StringTag.valueOf(Component.Serializer.toJson(Component.literal(d))));stack.getOrCreateTagElement("display").put("Lore",lore);}
        content.setItem(slot,stack);
    }
    private void draw(){
        rows.clear();content.clearContent();
        if(sea){
            var data=AvalonSeaData.get(viewer.getServer());var v=data.voyage(viewer.getUUID());var r=v==null?data.route():v.route;
            if(r!=null){
                var firms=KingdomEnterpriseData.get(viewer.getServer());var a=firms.core(r.source());var b=firms.core(r.destination());
                icon(10,Items.CHEST,"Погрузить реальный товар",r.item()+" × "+r.count(),a==null?"Склад недоступен":a.dimension()+" "+net.minecraft.core.BlockPos.of(a.packedPos()).toShortString());
                icon(13,Items.OAK_CHEST_BOAT,v==null?"Нет накладной":v.done()?"Доставлено":"Плавание: "+(int)v.distance()+"/64 блоков","Не меняйте грузовую лодку и партию.");
                icon(16,Items.GOLD_INGOT,"Разгрузить и получить плату",r.fee()+" медных",b==null?"Склад недоступен":b.dimension()+" "+net.minecraft.core.BlockPos.of(b.packedPos()).toShortString());
            }else icon(13,Items.PAPER,"Морской маршрут не назначен");
            icon(22,Items.MINECART,"Мои обычные доставки");icon(26,Items.ARROW,"Назад");broadcastChanges();return;
        }
        var d=AvalonStartData.get(viewer.getServer());var player=viewer.getUUID();
        icon(0,Items.WRITABLE_BOOK,d.registered(player)?"Вы зарегистрированы":"Регистрация в таверне","Подойдите к стойке Авалона.");
        icon(1,Items.BREAD,d.fed(player)?"Порция получена":"Бесплатная еда и вода","Только один раз и только из реальной кладовой.");
        icon(2,Items.RED_BED,d.rested(player)?"Ночлег получен":"Бесплатный ночлег","Подойдите к гостевой кровати ночью.",d.bed()==null?"Кровать ещё не назначена":d.bed().dimension()+" "+d.bed().block().toShortString());
        icon(3,Items.OAK_SIGN,"Доска вакансий","У стойки: доступные подряды, оплата из настоящих касс.");
        icon(4,Items.GOLD_INGOT,"Банк рядом","Подойдите к настоящему банковскому блоку.");
        icon(5,Items.OAK_DOOR,"Ратуша рядом","Регистрация жителя, должности и развитие города.");
        icon(6,Items.EMERALD,"Рынок рядом","Реальные покупки и продажа товаров.");
        icon(7,Items.PAPER,"Аренда и недвижимость");
        icon(8,Items.SHIELD,"Государство и армия");
        var jobs=d.vacancies().stream().filter(j->d.contract(player,j.id())!=null||boardOpened&&AvalonStartService.available(viewer.getServer(),j)).toList();
        page=Math.max(0,Math.min(page,Math.max(0,(jobs.size()-1)/9)));
        for(int i=0;i<9&&page*9+i<jobs.size();i++){
            var j=jobs.get(page*9+i);rows.put(9+i,j.id());var status=d.contract(player,j.id());var firms=KingdomEnterpriseData.get(viewer.getServer());var firm=firms.find(j.enterprise());var core=firms.core(j.enterprise());
            var item=net.minecraft.core.registries.BuiltInRegistries.ITEM.get(new net.minecraft.resources.ResourceLocation(j.item()));
            icon(9+i,item,(j.id().equals(selection)?"Выбрано: ":"")+j.quantity()+" × "+item.getDescription().getString()+" — "+j.copper()+" мед.",
                    status==null?"Свободный подряд":status==AvalonStartData.Contract.ACTIVE?"Договор принят":"Сдан и оплачен",
                    firm==null?"Предприятие недоступно":firm.name(),core==null?"Нет адреса":core.dimension()+" "+net.minecraft.core.BlockPos.of(core.packedPos()).toShortString());
        }
        icon(18,Items.ARROW,"Предыдущая страница");icon(19,Items.SPECTRAL_ARROW,"Следующая страница");
        icon(20,Items.MAP,"Принять выбранный подряд","Требуется регистрация у стартовой таверны.");
        icon(21,Items.CHEST,"Сдать выбранный подряд","Приходите к предприятию с нужными вещами. Оплата реальными монетами.");
        icon(22,Items.BUNDLE,"Кошелёк");icon(23,Items.COMPASS,"Карты поселений и земли");
        icon(24,Items.OAK_CHEST_BOAT,"Морская торговля и доставки");icon(25,Items.IRON_SWORD,"Маршрут дозора",d.patrol().size()==3?
                d.patrol().stream().map(p->p.dimension()+" "+p.block().toShortString()).reduce((a,b)->a+" → "+b).orElse(""):"Маршрут не назначен",
                "Пройдено "+d.patrolProgress(player)+"/3. Только действующий воин.");
        icon(26,Items.BOOK,"Закрыть; журнал обновится при повторном открытии книги");
        broadcastChanges();
    }
    @Override public boolean stillValid(Player p){return p==viewer&&viewer.isAlive()&&!viewer.isRemoved();}
    @Override public ItemStack quickMoveStack(Player p,int slot){return ItemStack.EMPTY;}
    @Override public void clicked(int slot,int button,ClickType type,Player p){
        if(p!=viewer||!stillValid(p)||type!=ClickType.PICKUP||button!=0||slot<0||slot>=27)return;
        if(sea){
            switch(slot){
                case 10->AvalonStartService.tell(viewer,AvalonSeaDelivery.load(viewer));
                case 16->AvalonStartService.tell(viewer,AvalonSeaDelivery.deliver(viewer));
                case 22->{KingdomMainMenu.openOrders(viewer);return;}
                case 26->sea=false;
                default->{}
            }
            if(viewer.containerMenu==this)draw();return;
        }
        if(rows.containsKey(slot)){selection=rows.get(slot);draw();return;}
        switch(slot){
            case 0->AvalonStartService.tell(viewer,AvalonStartService.register(viewer));
            case 1->AvalonStartService.tell(viewer,AvalonStartService.meal(viewer));
            case 2->AvalonStartService.tell(viewer,AvalonStartService.rest(viewer));
            case 3->{var d=AvalonStartData.get(viewer.getServer());if(AvalonStartService.live(viewer)&&AvalonStartService.atTavern(viewer)&&d.registered(viewer.getUUID())){
                boardOpened=true;AvalonQuestHooks.recordVerified(viewer,JOB_BOARD);AvalonStartService.tell(viewer,"Доска открыта. Выберите доступный подряд.");
            }else AvalonStartService.tell(viewer,"Откройте доску у стойки после регистрации.");}
            case 4->{KingdomMainMenu.openBank(viewer);return;}
            case 5->{KingdomMainMenu.openTownHall(viewer);return;}
            case 6->{KingdomMainMenu.openWarehouse(viewer);return;}
            case 7->{KingdomMainMenu.openRentals(viewer);return;}
            case 8->{ru.projectkingdom.state.KingdomStateMenu.open(viewer);return;}
            case 18->page--;case 19->page++;
            case 20->{if(selection!=null)AvalonStartService.tell(viewer,AvalonStartService.accept(viewer,selection));}
            case 21->{if(selection!=null)AvalonStartService.tell(viewer,AvalonWorkDelivery.submit(viewer,selection));}
            case 22->{KingdomMainMenu.openWallet(viewer);return;}
            case 23->{KingdomMainMenu.openMaps(viewer);return;}
            case 24->sea=true;
            case 25->AvalonStartService.tell(viewer,"Маршрут дозора отмечен в подсказке; посетите три точки по порядку пешком или верхом.");
            case 26->{viewer.closeContainer();return;}
            default->{}
        }
        if(viewer.containerMenu==this)draw();
    }
    @Override public void removed(Player p){super.removed(p);content.clearContent();}
}
