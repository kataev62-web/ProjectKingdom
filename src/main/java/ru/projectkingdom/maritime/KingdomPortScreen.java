package ru.projectkingdom.maritime;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;

/** Russian management UI for the seven port sections. */
@OnlyIn(Dist.CLIENT)
public final class KingdomPortScreen extends AbstractContainerScreen<KingdomPortMenu> {
    private static final String[] TABS={"Общее","Склады","Суда","Маршруты","Грузы","Тарифы","Финансы"};
    private final List<Button> actions=new ArrayList<>();
    private final List<Integer> actionTabs=new ArrayList<>();
    public KingdomPortScreen(KingdomPortMenu menu, Inventory inventory, Component title) {
        super(menu,inventory,title); imageWidth=360; imageHeight=240; titleLabelX=94; titleLabelY=6;
    }
    @Override protected void init() {
        super.init();
        for(int tab=0;tab<TABS.length;tab++) {
            final int selected=tab;
            addRenderableWidget(Button.builder(Component.literal(TABS[tab]),button->send(selected))
                    .bounds(leftPos+5,topPos+22+22*tab,80,20).build());
        }
        if(menu.manager()) {
            action("Привязать к поселению",0,10,KingdomPortMenu.BIND_SETTLEMENT);
            action("Гос. статус",0,33,KingdomPortMenu.TOGGLE_GOVERNMENT);
            action("Зарегистрировать судно",2,10,KingdomPortMenu.REGISTER_SHIP);
            action("Выбрать отправление",3,10,KingdomPortMenu.ROUTE_ORIGIN);
            action("Погрузить / выгрузить",4,10,KingdomPortMenu.TRANSFER_CARGO);
            action("Тариф +10",5,10,KingdomPortMenu.FARE_UP);
            action("Тариф −10",5,33,KingdomPortMenu.FARE_DOWN);
            action("Сбор +5",5,56,KingdomPortMenu.FEE_UP);
            action("Сбор −5",5,79,KingdomPortMenu.FEE_DOWN);
            action("Открытый порт",5,102,KingdomPortMenu.TOGGLE_PUBLIC);
            action("Вывести доход",6,10,KingdomPortMenu.WITHDRAW);
        }
        action("Выгрузить мой рейс",4,10,KingdomPortMenu.TRANSFER_CARGO);
        action("Назначить получение",3,33,KingdomPortMenu.ROUTE_DESTINATION);
        updateActions();
    }
    private void action(String label,int tab,int y,int id) {
        Button button=Button.builder(Component.literal(label),b->send(id))
                .bounds(leftPos+96,topPos+30+y,142,20).build();
        actions.add(button); actionTabs.add(tab); addRenderableWidget(button);
    }
    private void send(int action) {
        if(minecraft!=null&&minecraft.gameMode!=null) minecraft.gameMode.handleInventoryButtonClick(menu.containerId,action);
        if(action>=0&&action<=KingdomPortMenu.TAB_FINANCE) menu.setClientTab(action);
        updateActions();
    }
    private void updateActions(){for(int i=0;i<actions.size();i++)actions.get(i).visible=actionTabs.get(i)==menu.tab();}
    @Override public void containerTick(){super.containerTick();updateActions();}
    @Override protected void renderBg(GuiGraphics graphics,float partialTick,int mouseX,int mouseY) {
        graphics.fill(leftPos,topPos,leftPos+imageWidth,topPos+imageHeight,0xF0101018);
        graphics.fill(leftPos+2,topPos+20,leftPos+88,topPos+imageHeight-4,0xFF202830);
        graphics.fill(leftPos+90,topPos+20,leftPos+imageWidth-4,topPos+112,0xFF182027);
        if(menu.tab()==KingdomPortMenu.TAB_WAREHOUSES) {
            graphics.fill(leftPos+90,topPos+43,leftPos+imageWidth-4,topPos+103,0xFF303840);
        }
    }
    @Override protected void renderLabels(GuiGraphics graphics,int mouseX,int mouseY) {
        graphics.drawString(font,Component.literal(menu.portName()),94,6,0xFFFFFF,false);
        switch(menu.tab()) {
            case KingdomPortMenu.TAB_INFO -> {
                line(graphics,"Владелец: "+(menu.manager()?"вы управляете портом":"публичный доступ"),96,34);
                line(graphics,"Поселение: "+menu.townName(),96,51);
                line(graphics,"Тип: "+(menu.governmentPort()?"государственный":"частный"),96,68);
                line(graphics,"Предприятие транспорта Kingdom зарегистрировано.",96,85);
            }
            case KingdomPortMenu.TAB_WAREHOUSES -> line(graphics,"Физический склад отправления / получения",96,31);
            case KingdomPortMenu.TAB_SHIPS -> {
                line(graphics,"Транспорт: Small Ships (грузовое судно с инвентарём)",96,34);
                line(graphics,"Регистрация привязывает UUID судна к владельцу.",96,51);
                line(graphics,"Суда и вместимость принадлежат Small Ships.",96,68);
            }
            case KingdomPortMenu.TAB_ROUTES -> {
                line(graphics,"Маршрут: "+menu.routeSummary(),96,34);
                line(graphics,"1. Выберите отправление у исходного порта.",96,51);
                line(graphics,"2. В публичном порту подтвердите получение.",96,68);
                line(graphics,"Данные маршрута также передаются якорю Currents.",96,85);
            }
            case KingdomPortMenu.TAB_CARGO -> {
                line(graphics,"Загружает физические предметы и их NBT.",96,34);
                line(graphics,"Манифест ограничивает выгрузку этим грузом.",96,51);
                line(graphics,"Свободные предметы судна остаются на борту.",96,68);
            }
            case KingdomPortMenu.TAB_TARIFFS -> {
                line(graphics,"Перевозка за слот: "+menu.fare()+" медных монет",96,31);
                line(graphics,"Сбор исходного порта: "+menu.fee()+" медных монет",96,48);
                line(graphics,"Открыт для маршрутов: "+(menu.publicPort()?"да":"нет"),96,65);
                line(graphics,"Порт прибытия взимает собственный сбор.",96,82);
            }
            case KingdomPortMenu.TAB_FINANCE -> {
                line(graphics,"Наличные в кассе: "+menu.cashValue()+" медных монет",96,31);
                int y=50; for(String entry:menu.financeSummary()){line(graphics,entry,96,y);y+=12;}
                if(menu.financeSummary().isEmpty())line(graphics,"Операций пока нет.",96,50);
            }
            default -> { }
        }
        graphics.drawString(font,"Инвентарь игрока",94,118,0x404040,false);
    }
    private void line(GuiGraphics graphics,String text,int x,int y){graphics.drawString(font,Component.literal(text),x,y,0xE0E0E0,false);}
    @Override public void render(GuiGraphics graphics,int mouseX,int mouseY,float partialTick){super.render(graphics,mouseX,mouseY,partialTick);renderTooltip(graphics,mouseX,mouseY);}
}
