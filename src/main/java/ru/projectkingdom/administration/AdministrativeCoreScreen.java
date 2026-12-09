package ru.projectkingdom.administration;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import ru.projectkingdom.core.ParchmentIconButton;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import ru.projectkingdom.core.KingdomFonts;
import ru.projectkingdom.network.KingdomNetwork;

public final class AdministrativeCoreScreen extends AbstractContainerScreen<AdministrativeCoreMenu> {
    private static final int INK=0xFF312116,MUTED=0xFF72563A,PARCHMENT=0xFFF1D69C,EDGE=0xFF9E713B,ACCENT=0xFF6E2830;
    private AdministrativeMenuLayout.Tab selected=AdministrativeMenuLayout.Tab.INFO;
    private final List<ParchmentIconButton> tabButtons=new ArrayList<>();
    private final List<ActionButton> actionButtons=new ArrayList<>();
    private final List<AbstractWidget> roleControls=new ArrayList<>();
    private EditBox taxAmount,bankAmount,justiceInput;
    private Button justiceSend,justiceHelp;
    private boolean municipalAccount;
    private Button personalAccountButton,municipalAccountButton,bankDonate,bankClaimFree;
    private final List<Button> officeRows=new ArrayList<>();
    private Button officeCategory,officeBack,officeForward,officeRoleLeft,officeRoleRight;
    private Button officeRoleName,officeAssign,officeRevoke;
    private boolean officeShowNpc;
    private int officePage,officeRoleIndex=1;
    private java.util.UUID officeSelected;
    private Button joinButton,landPayButton,warehouseBack,warehouseForward;
    private int warehousePage;
    private int foodPage;
    private final List<Button> foodTabs=new ArrayList<>();
    private Button foodReload;
    private final List<Button> foodOffers=new ArrayList<>();
    private EditBox foodResidents,foodQuantity;
    private Button foodSave,foodBuy,foodRations;
    private String selectedFood;
    /** Which service section of the town hall is open: 0 finance, 1 storage, 2 lease. */
    private int serviceSection;
    private AdministrativeMenuLayout.Tab bankTab,taxTab,warehouseTab,leaseTab;
    private final List<Button> leaseButtons=new ArrayList<>();
    private final List<Button> serviceButtons=new ArrayList<>();
    public AdministrativeCoreScreen(AdministrativeCoreMenu menu,Inventory inventory,Component title){
        super(menu,inventory,KingdomFonts.readable(title));imageWidth=AdministrativeMenuLayout.WIDTH;imageHeight=AdministrativeMenuLayout.HEIGHT;
        if(!menu.foodView().notice().isBlank()
                && !menu.foodView().notice().startsWith("Городские пайки NPC:"))
            selected=AdministrativeMenuLayout.Tab.FOOD;
        else if(menu.kind()==AdministrativeKind.TREASURY || menu.kind()==AdministrativeKind.BANK)
            selected=AdministrativeMenuLayout.Tab.FINANCE;
    }
    @Override protected void init(){
        super.init();
        var tabs=menu.kind()==AdministrativeKind.TOWN_HALL&&!menu.manager()
                ?List.of(AdministrativeMenuLayout.Tab.INFO,AdministrativeMenuLayout.Tab.CITIZENS,
                        AdministrativeMenuLayout.Tab.FOOD)
                :AdministrativeMenuLayout.tabs(menu.kind(),menu.rankIndex());
        var rects=AdministrativeMenuLayout.tabRects(tabs);
        for(int i=0;i<tabs.size();i++){
            var tab=tabs.get(i);var rect=rects.get(i);
            tabButtons.add(addRenderableWidget(new ParchmentIconButton(
                    leftPos+rect.x(),topPos+rect.y(),rect.width(),rect.height(),
                    tabIcon(tab),title(tab),()->{selected=tab;updateVisibility();},()->selected==tab)));
        }
        if(menu.kind()==AdministrativeKind.TOWN_HALL&&!menu.manager()){
            landPayButton=addRenderableWidget(Button.builder(KingdomFonts.readable("Оплатить бронь земли через банк"),
                    ignored->KingdomNetwork.CHANNEL.sendToServer(new AdministrativeActionPacket(
                        menu.townId(),AdministrativeKind.TOWN_HALL,AdministrativeActionPacket.PAY_RESERVED_LAND)))
                    .bounds(leftPos+60,topPos+170,245,20).build());
        }
        if(menu.kind()==AdministrativeKind.TOWN_HALL&&!menu.manager()&&menu.canJoin()){
            joinButton=addRenderableWidget(Button.builder(KingdomFonts.readable("Вступить в город"),
                    ignored->KingdomNetwork.CHANNEL.sendToServer(new AdministrativeActionPacket(
                            menu.townId(),AdministrativeKind.TOWN_HALL,AdministrativeActionPacket.JOIN_TOWN)))
                    .bounds(leftPos+74,topPos+132,204,22).build());
        }
        if(menu.kind()==AdministrativeKind.TOWN_HALL&&menu.manager()){
            initOfficePicker();
            if(menu.rankIndex()<3){
                Button promotion=addRenderableWidget(Button.builder(
                        KingdomFonts.readable("Повысить до: "+menu.nextRankTitle()),
                        ignored->KingdomNetwork.CHANNEL.sendToServer(new AdministrativeActionPacket(
                                menu.townId(),AdministrativeKind.TOWN_HALL,AdministrativeActionPacket.PROMOTE_TOWN)))
                        .bounds(leftPos+59,topPos+180,239,19).build());
                promotion.active=menu.canPromote();
                actionButtons.add(new ActionButton(AdministrativeMenuLayout.Tab.INFO,promotion,true,0));
            }
        }
        switch(menu.kind()){
            case TREASURY->{initTaxControls(AdministrativeMenuLayout.Tab.FINANCE);
                initLeaseControls(AdministrativeMenuLayout.Tab.LEASE);}
            case BANK->{initBankControls(AdministrativeMenuLayout.Tab.FINANCE);
                initLeaseControls(AdministrativeMenuLayout.Tab.LEASE);}
            case CENTRAL_WAREHOUSE->initWarehouseControls(AdministrativeMenuLayout.Tab.STORAGE);
            case TOWN_HALL->{if(menu.hallServices())initHallServices();}
            case CITY_MARKET->addAction("Добавить склад рынка",AdministrativeMenuLayout.Tab.TRADE,AdministrativeActionPacket.BIND_MARKET,78,146,190,true);
            case PRISON->addAction("Добавить камеру",AdministrativeMenuLayout.Tab.SETTINGS,AdministrativeActionPacket.BIND_PRISON_CELL,78,146,190,true);
            default->{}
        }
        if(menu.kind()==AdministrativeKind.TOWN_HALL || menu.kind()==AdministrativeKind.BANK
                || menu.kind()==AdministrativeKind.CENTRAL_WAREHOUSE)
            initFoodControls();
        if(ru.projectkingdom.justice.KingdomJusticeActions.service(menu.kind())){
            justiceInput=addRenderableWidget(new EditBox(font,leftPos+56,topPos+162,260,18,KingdomFonts.readable("Команда правосудия")));
            justiceInput.setMaxLength(96);
            justiceSend=addRenderableWidget(Button.builder(KingdomFonts.readable("Выполнить"),b->sendText("justice",justiceInput.getValue())).bounds(leftPos+56,topPos+182,124,20).build());
            justiceHelp=addRenderableWidget(Button.builder(KingdomFonts.readable("Команды"),b->sendText("justice","помощь")).bounds(leftPos+184,topPos+182,132,20).build());
        }
        updateVisibility();
    }
    /** A hamlet keeps the bank, the treasury and the warehouse inside the town hall. */
    private void initHallServices(){
        AdministrativeMenuLayout.Tab tab=AdministrativeMenuLayout.Tab.SERVICES;
        serviceButtons.add(addRenderableWidget(Button.builder(KingdomFonts.readable("Финансы"),
                ignored->{serviceSection=0;updateVisibility();})
                .bounds(leftPos+56,topPos+64,80,18).build()));
        serviceButtons.add(addRenderableWidget(Button.builder(KingdomFonts.readable("Склад"),
                ignored->{serviceSection=1;updateVisibility();})
                .bounds(leftPos+140,topPos+64,80,18).build()));
        serviceButtons.add(addRenderableWidget(Button.builder(KingdomFonts.readable("Аренда"),
                ignored->{serviceSection=2;updateVisibility();})
                .bounds(leftPos+224,topPos+64,80,18).build()));
        initTaxControls(tab);
        initBankControls(tab);
        initWarehouseControls(tab);
        initLeaseControls(tab);
    }
    private void initTaxControls(AdministrativeMenuLayout.Tab tab){
        taxTab=tab;
        taxAmount=new EditBox(font,leftPos+136,topPos+120,145,18,
                KingdomFonts.readable("Сумма в медных"));
        taxAmount.setMaxLength(7);
        taxAmount.setFilter(value->value.matches("[0-9]*"));
        taxAmount.setValue(Long.toString(Math.min(menu.taxDebt(),100)));
        addRenderableWidget(taxAmount);
        Button full=addRenderableWidget(Button.builder(KingdomFonts.readable("Оплатить весь долг"),
                ignored->sendText("pay_taxes","all"))
                .bounds(leftPos+56,topPos+146,123,20).build());
        actionButtons.add(new ActionButton(tab,full,false,1));
        Button part=addRenderableWidget(Button.builder(KingdomFonts.readable("Оплатить часть"),
                ignored->sendText("pay_taxes",taxAmount.getValue()))
                .bounds(leftPos+185,topPos+146,119,20).build());
        actionButtons.add(new ActionButton(tab,part,false,1));
    }
    private void initBankControls(AdministrativeMenuLayout.Tab tab){
        bankTab=tab;
        personalAccountButton=addRenderableWidget(Button.builder(KingdomFonts.readable("Личный счёт"),b->{municipalAccount=false;updateVisibility();})
                .bounds(leftPos+58,topPos+96,118,19).build());
        if(menu.manager())municipalAccountButton=addRenderableWidget(Button.builder(KingdomFonts.readable("Счёт поселения"),b->{municipalAccount=true;updateVisibility();})
                .bounds(leftPos+182,topPos+96,122,19).build());
        bankAmount=new EditBox(font,leftPos+150,topPos+120,132,18,KingdomFonts.readable("Сумма"));
        bankAmount.setMaxLength(7);
        bankAmount.setFilter(value->value.matches("[0-9]*"));
        bankAmount.setValue("100");
        addRenderableWidget(bankAmount);
        Button deposit=addRenderableWidget(Button.builder(KingdomFonts.readable("Внести"),
                ignored->sendText(municipalAccount?"bank_town_deposit":"bank_deposit",bankAmount.getValue()))
                .bounds(leftPos+58,topPos+142,108,20).build());
        Button withdraw=addRenderableWidget(Button.builder(KingdomFonts.readable("Снять"),
                ignored->sendText(municipalAccount?"bank_town_withdraw":"bank_withdraw",bankAmount.getValue()))
                .bounds(leftPos+180,topPos+142,108,20).build());
        actionButtons.add(new ActionButton(tab,deposit,false,1));
        actionButtons.add(new ActionButton(tab,withdraw,false,1));
        if(menu.manager()){
            bankDonate=addRenderableWidget(Button.builder(KingdomFonts.readable("Из личного — поселению"),
                    ignored->sendText("bank_to_town",bankAmount.getValue()))
                    .bounds(leftPos+58,topPos+165,246,18).build());
            bankClaimFree=addRenderableWidget(Button.builder(KingdomFonts.readable("Свободные монеты сейфа — поселению"),
                    ignored->sendText("bank_vault_to_town",bankAmount.getValue()))
                    .bounds(leftPos+58,topPos+187,246,17).build());
        }
        if(menu.kind()==AdministrativeKind.BANK){
            addAction("Отметить комнату хранилища",AdministrativeMenuLayout.Tab.INFO,
                AdministrativeActionPacket.BIND_BANK,58,143,246,true);
            addAction("Перенести монеты старой казны",AdministrativeMenuLayout.Tab.INFO,
                AdministrativeActionPacket.CONSOLIDATE_BANK,58,165,246,true);
            addAction("Сверить старые остатки (пустой сейф)",AdministrativeMenuLayout.Tab.INFO,
                AdministrativeActionPacket.RECONCILE_BANK,58,187,246,true);
        }else{
            addAction("Отметить комнату хранилища",AdministrativeMenuLayout.Tab.INFO,
                AdministrativeActionPacket.BIND_BANK,58,143,246,true);
            addAction("Перенести монеты старой казны",AdministrativeMenuLayout.Tab.INFO,
                AdministrativeActionPacket.CONSOLIDATE_BANK,58,165,246,true);
        }
    }
    private void initWarehouseControls(AdministrativeMenuLayout.Tab tab){
        warehouseTab=tab;
        warehouseBack=addRenderableWidget(Button.builder(KingdomFonts.readable("◀"),ignored->{
            warehousePage=Math.max(0,warehousePage-1);updateVisibility();
        }).bounds(leftPos+251,topPos+96,24,17).build());
        warehouseForward=addRenderableWidget(Button.builder(KingdomFonts.readable("▶"),ignored->{
            warehousePage++;updateVisibility();
        }).bounds(leftPos+279,topPos+96,24,17).build());
        addAction("Новая обычная комната",tab,
            AdministrativeActionPacket.WAREHOUSE_ROOM_GENERAL,54,124,250,true,2);
        addAction("Новая продовольственная",tab,
            AdministrativeActionPacket.WAREHOUSE_ROOM_FOOD,54,149,250,true,2);
        addAction("Новая холодильная камера",tab,
            AdministrativeActionPacket.WAREHOUSE_ROOM_COLD,54,174,250,true,2);
    }
    private void initLeaseControls(AdministrativeMenuLayout.Tab tab){
        leaseTab=tab;
        int rows=Math.min(menu.leaseRows().size(),6);
        for(int i=0;i<rows;i++){
            final var row=menu.leaseRows().get(i);
            Button button=addRenderableWidget(Button.builder(KingdomFonts.readable(
                            (row.renewal()?"Продлить: ":"Оплатить: ")+row.label()),
                    ignored->sendText("lease_pay",row.dimension()+"|"+row.x()+"|"+row.z()+"|"+row.renewal()))
                    .bounds(leftPos+54,topPos+96+i*19,250,18).build());
            leaseButtons.add(button);
        }
    }
    private void initFoodControls() {        String[] labels={"Запасы","Предложения","Доставки"};
        for(int i=0;i<labels.length;i++) {
            final int page=i;
            Button button=addRenderableWidget(Button.builder(KingdomFonts.readable(labels[i]),
                    ignored->{foodPage=page;updateVisibility();})
                    .bounds(leftPos+57+i*83,topPos+81,78,20).build());
            foodTabs.add(button);
        }
        foodReload=addRenderableWidget(Button.builder(KingdomFonts.readable("⟳"),
                ignored->sendText("food_refresh","refresh"))
                .bounds(leftPos+304,topPos+81,25,20).build());
        foodResidents=addRenderableWidget(new EditBox(font,leftPos+156,topPos+173,
                74,18,KingdomFonts.readable("Жители")));
        foodResidents.setMaxLength(6);
        foodResidents.setFilter(value->value.matches("[0-9]*"));
        foodResidents.setValue(Integer.toString(
                menu.foodView().configured()?menu.foodView().residents():50));
        foodSave=addRenderableWidget(Button.builder(KingdomFonts.readable("Сохранить"),
                ignored->sendText("food_config",foodResidents.getValue()))
                .bounds(leftPos+235,topPos+172,75,19).build());
        foodQuantity=addRenderableWidget(new EditBox(font,leftPos+135,topPos+178,
                49,18,KingdomFonts.readable("Количество")));
        foodQuantity.setMaxLength(2);
        foodQuantity.setFilter(value->value.matches("[0-9]*"));
        foodQuantity.setValue("1");
        foodBuy=addRenderableWidget(Button.builder(KingdomFonts.readable("Купить в казну"),
                ignored->{
                    if(selectedFood!=null)
                        sendText("food_buy",selectedFood+"|"+foodQuantity.getValue());
                }).bounds(leftPos+192,topPos+177,117,20).build());
        for(int i=0;i<menu.foodView().offers().size();i++) {
            final int index=i;
            Button button=addRenderableWidget(Button.builder(KingdomFonts.readable("Выбрать"),
                    ignored->{selectedFood=menu.foodView().offers().get(index).itemId();
                        updateVisibility();})
                    .bounds(leftPos+257,topPos+108+i*15,53,14).build());
            foodOffers.add(button);
        }
        foodRations=addRenderableWidget(Button.builder(KingdomFonts.readable("Пайки NPC: вкл/выкл"),
                ignored->sendText("food_rations","toggle"))
                .bounds(leftPos+125,topPos+182,178,17).build());
        if(!menu.foodView().offers().isEmpty())
            selectedFood=menu.foodView().offers().get(0).itemId();
    }
    private Button officeButton(String name,int x,int y,int w,int h,java.util.function.Consumer<Button> onClick){
        Button button=addRenderableWidget(Button.builder(KingdomFonts.readable(name),pressed->onClick.accept(pressed))
                .bounds(leftPos+x,topPos+y,w,h).build());
        roleControls.add(button);return button;
    }
    private void initOfficePicker(){
        officeCategory=officeButton("Игроки",58,82,110,17,b->{
            officeShowNpc=!officeShowNpc;officePage=0;officeSelected=null;syncOfficePicker();
        });
        officeBack=officeButton("◀",241,82,24,17,b->{officePage=Math.max(0,officePage-1);
            officeSelected=null;syncOfficePicker();});
        officeForward=officeButton("▶",273,82,24,17,b->{officePage++;officeSelected=null;syncOfficePicker();});
        for(int i=0;i<3;i++){
            int row=i;
            officeRows.add(officeButton("—",58,103+i*18,240,17,b->{
                var candidates=visibleCandidates();int position=officePage*3+row;
                if(position<candidates.size()){officeSelected=candidates.get(position).id();syncOfficePicker();}
            }));
        }
        officeRoleLeft=officeButton("◀",58,166,25,18,b->{
            officeRoleIndex=Math.floorMod(officeRoleIndex-1,MunicipalRole.values().length);syncOfficePicker();
        });
        officeRoleName=officeButton("",86,166,178,18,b->{
            officeRoleIndex=(officeRoleIndex+1)%MunicipalRole.values().length;syncOfficePicker();
        });
        officeRoleRight=officeButton("▶",271,166,27,18,b->{
            officeRoleIndex=(officeRoleIndex+1)%MunicipalRole.values().length;syncOfficePicker();
        });
        officeAssign=officeButton("Назначить",58,188,116,18,b->sendSelectedOffice(true));
        officeRevoke=officeButton("Снять",182,188,116,18,b->sendSelectedOffice(false));
        syncOfficePicker();
    }
    private static String officeRoleName(MunicipalRole role){
        return switch(role){
            case MAYOR->"Мэр";
            case TREASURER->"Казначей";
            case LAND_MANAGER->"Земельный управляющий";
            case JUDGE->"Судья";
            case GUARD_CHIEF->"Начальник стражи";
            case WAREHOUSE_MANAGER->"Управляющий складом";
        };
    }
    private List<KingdomTownHallCandidates.Candidate> visibleCandidates(){
        return menu.appointmentCandidates().stream().filter(c->c.npc()==officeShowNpc).toList();
    }
    private void syncOfficePicker(){
        if(officeCategory==null)return;
        var candidates=visibleCandidates();
        int pages=Math.max(1,(candidates.size()+2)/3);
        officePage=Math.max(0,Math.min(officePage,pages-1));
        officeCategory.setMessage(KingdomFonts.readable(officeShowNpc?"NPC":"Игроки"));
        officeBack.active=officePage>0;officeForward.active=officePage+1<pages;
        for(int i=0;i<officeRows.size();i++){
            int index=officePage*3+i;Button row=officeRows.get(i);
            row.visible=selected==AdministrativeMenuLayout.Tab.OFFICES&&index<candidates.size();
            if(index>=candidates.size())continue;
            var c=candidates.get(index);
            String name=(c.id().equals(officeSelected)?"● ":"  ")+c.name()+(c.mayor()?" (мэр)":"");
            row.setMessage(KingdomFonts.readable(font.plainSubstrByWidth(name,218)));
        }
        var role=MunicipalRole.values()[officeRoleIndex];
        officeRoleName.setMessage(KingdomFonts.readable(officeRoleName(role)));
        var target=menu.appointmentCandidates().stream()
                .filter(c->c.id().equals(officeSelected)).findFirst().orElse(null);
        boolean selectedValid=target!=null&&target.npc()==officeShowNpc;
        boolean mayorAllowed=role!=MunicipalRole.MAYOR
                ||minecraft!=null&&minecraft.player!=null
                        &&menu.founder().equals(minecraft.player.getUUID());
        officeAssign.active=selectedValid&&mayorAllowed&&(role!=MunicipalRole.MAYOR||!target.mayor());
        officeRevoke.active=selectedValid&&role!=MunicipalRole.MAYOR&&
                (target.roleMask()&(1<<role.ordinal()))!=0;
    }
    private void sendSelectedOffice(boolean appoint){
        if(officeSelected==null)return;
        MunicipalRole role=MunicipalRole.values()[officeRoleIndex];
        if(role==MunicipalRole.MAYOR){
            if(appoint)sendText("appoint_mayor",officeSelected.toString());
        }else sendText(appoint?"appoint_role":"revoke_role",
                officeSelected.toString()+"|"+role.name());
    }
    private void sendText(String field,String value){KingdomNetwork.CHANNEL.sendToServer(new AdministrativeTextPacket(menu.townId(),menu.kind(),field,value));}
    private void addAction(String label,AdministrativeMenuLayout.Tab tab,int action,int x,int y,int width,boolean managerOnly){
        Button button=addRenderableWidget(Button.builder(KingdomFonts.readable(label),ignored->KingdomNetwork.CHANNEL.sendToServer(
                new AdministrativeActionPacket(menu.townId(),menu.kind(),action))).bounds(leftPos+x,topPos+y,width,20).build());
        actionButtons.add(new ActionButton(tab,button,managerOnly,0));
    }
    private void addAction(String label,AdministrativeMenuLayout.Tab tab,int action,int x,int y,int width,boolean managerOnly,int section){
        Button button=addRenderableWidget(Button.builder(KingdomFonts.readable(label),ignored->KingdomNetwork.CHANNEL.sendToServer(
                new AdministrativeActionPacket(menu.townId(),menu.kind(),action))).bounds(leftPos+x,topPos+y,width,20).build());
        actionButtons.add(new ActionButton(tab,button,managerOnly,section));
    }
    /** The town hall keeps its services in one tab with switchable sections. */
    private boolean visibleInTab(AdministrativeMenuLayout.Tab tab,int section){
        if(tab==null||selected!=tab)return false;
        if(tab!=AdministrativeMenuLayout.Tab.SERVICES)return true;
        return section==serviceSection+1;
    }
    private void updateVisibility(){
        if(justiceInput!=null){
            boolean visible=selected==AdministrativeMenuLayout.Tab.CASES||selected==AdministrativeMenuLayout.Tab.CELLS||selected==AdministrativeMenuLayout.Tab.GUARDS;
            justiceInput.setVisible(visible);justiceSend.visible=visible;justiceHelp.visible=visible;
        }
        for(ActionButton entry:actionButtons)entry.button.visible=entry.tab==selected&&(!entry.managerOnly||menu.manager())
                &&(entry.tab!=AdministrativeMenuLayout.Tab.SERVICES||entry.section()==serviceSection+1);
        for(Button b:serviceButtons)b.visible=selected==AdministrativeMenuLayout.Tab.SERVICES;
        boolean food=selected==AdministrativeMenuLayout.Tab.FOOD&&menu.member();
        for(Button b:foodTabs)b.visible=food;
        if(foodReload!=null)foodReload.visible=food;
        for(Button b:foodOffers)b.visible=food&&foodPage==1;
        if(foodResidents!=null)foodResidents.setVisible(food&&foodPage==0&&menu.foodView().canConfigure());
        if(foodSave!=null)foodSave.visible=food&&foodPage==0&&menu.foodView().canConfigure();
        if(foodQuantity!=null)foodQuantity.setVisible(food&&foodPage==1&&menu.kind()==AdministrativeKind.BANK&&menu.manager());
        if(foodBuy!=null){foodBuy.visible=food&&foodPage==1&&menu.kind()==AdministrativeKind.BANK&&menu.manager();
            foodBuy.active=selectedFood!=null&&menu.foodView().complete();}
        if(foodRations!=null)foodRations.visible=food&&foodPage==2
            &&menu.foodView().canConfigure();

        for(AbstractWidget widget:roleControls)widget.visible=selected==AdministrativeMenuLayout.Tab.OFFICES&&menu.manager();
        if(officeCategory!=null)syncOfficePicker();
        if(taxAmount!=null)taxAmount.setVisible(visibleInTab(taxTab,1));
        if(bankAmount!=null)bankAmount.setVisible(visibleInTab(bankTab,1));
        boolean bankFinance=visibleInTab(bankTab,1);
        if(personalAccountButton!=null){personalAccountButton.visible=bankFinance;personalAccountButton.active=municipalAccount;}
        if(municipalAccountButton!=null){municipalAccountButton.visible=bankFinance;municipalAccountButton.active=!municipalAccount;}
        if(bankDonate!=null){bankDonate.visible=bankFinance;bankDonate.active=menu.bankAccount()>0;}
        if(bankClaimFree!=null){bankClaimFree.visible=bankFinance;}
        if(joinButton!=null)joinButton.visible=selected==AdministrativeMenuLayout.Tab.CITIZENS&&menu.canJoin();
        if(landPayButton!=null)landPayButton.visible=selected==AdministrativeMenuLayout.Tab.CITIZENS;
        int pages=Math.max(1,(menu.warehouseRooms().size()+1)/2);
        warehousePage=Math.max(0,Math.min(warehousePage,pages-1));
        if(warehouseBack!=null){warehouseBack.visible=visibleInTab(warehouseTab,2);
            warehouseBack.active=warehousePage>0;}
        if(warehouseForward!=null){warehouseForward.visible=visibleInTab(warehouseTab,2);
            warehouseForward.active=warehousePage+1<pages;}
        boolean leaseVisible=visibleInTab(leaseTab,3);
        for(Button b:leaseButtons)b.visible=leaseVisible;
    }
    @Override protected void renderBg(GuiGraphics g,float partial,int mouseX,int mouseY){
        g.fill(leftPos+36,topPos+4,leftPos+imageWidth-4,topPos+imageHeight-4,EDGE);
        g.fill(leftPos+41,topPos+9,leftPos+imageWidth-9,topPos+imageHeight-9,PARCHMENT);
        g.fill(leftPos+53,topPos+43,leftPos+imageWidth-20,topPos+44,EDGE);
    }
    @Override protected void renderLabels(GuiGraphics g,int mouseX,int mouseY){
        g.drawCenteredString(font,KingdomFonts.readable(menu.kind().russianName()),190,18,ACCENT);
        line(g,"Город: "+menu.townName(),58,51,INK);line(g,"Раздел: "+title(selected),58,68,MUTED);
        switch(selected){
            case INFO->{
                if(menu.kind()==AdministrativeKind.BANK){
                    line(g,"Архив старого личного счёта: "+menu.legacyPersonal()+" мед.",58,80,MUTED);
                    if(menu.manager()){
                        line(g,"Архив банка: "+menu.legacyBank()+" мед.",58,98,MUTED);
                        line(g,"Архив казны: "+menu.legacyTown()+" мед.",58,115,MUTED);
                        line(g,menu.vaultCopper()<0?"Комната недоступна — загрузи чанки.":
                                "Настоящие монеты в комнате: "+menu.vaultCopper(),58,132,MUTED);
                    }else line(g,"Архив — на сверке. Снять его нельзя.",58,105,ACCENT);
                }else{
                    line(g,font.plainSubstrByWidth("Основатель: "+menu.founderName(),258),58,90,MUTED);
                    line(g,font.plainSubstrByWidth("Мэр: "+menu.mayorName(),258),58,108,MUTED);
                    if(menu.kind()==AdministrativeKind.TOWN_HALL){
                        line(g,"Статус: "+menu.rankTitle(),58,123,INK);
                        line(g,font.plainSubstrByWidth(menu.growthSummary(),271),58,141,MUTED);
                        line(g,font.plainSubstrByWidth(menu.growthRequirements(),271),58,159,MUTED);
                        // The unified summary of the settlement: population, plots, buildings, enterprises.
                        String[] settlement=menu.settlementSummary().split(" \\| ");
                        for(int i=0;i<settlement.length&&i<2;i++)
                            line(g,font.plainSubstrByWidth(settlement[i],271),58,177+i*14,MUTED);
                    }else line(g,"Состояние: активно",58,126,MUTED);
                }
                if(menu.kind()==AdministrativeKind.TOWN_HALL&&!menu.manager())
                    line(g,"Вкладка «Граждане» — вступление в город",58,205,MUTED);
            }
            case CITIZENS->{
                if(menu.kind()==AdministrativeKind.TOWN_HALL&&!menu.manager()){
                    line(g,"Гражданство",58,91,INK);
                    if(menu.member())line(g,"Вы уже состоите в этом городе.",58,112,MUTED);
                    else if(menu.canJoin())line(g,"Чтобы стать жителем, нажмите кнопку ниже.",58,112,MUTED);
                    else line(g,"Вы уже состоите в другом городе.",58,112,MUTED);
                } else renderRows(g,"Граждане города",menu.pageRows());
            }
            case OFFICES->{
                if(menu.manager()){
                    var visible=visibleCandidates();
                    line(g,"Выберите игрока или NPC:",58,74,MUTED);
                    line(g,"Всего: "+visible.size()+" | страница "+(officePage+1),170,88,MUTED);
                    var selectedCandidate=menu.appointmentCandidates().stream()
                            .filter(c->c.id().equals(officeSelected)).findFirst().orElse(null);
                    line(g,selectedCandidate==null?"Не выбран житель":
                            "Выбран: "+font.plainSubstrByWidth(selectedCandidate.name(),215),58,157,INK);
                }else placeholder(g,"Только просмотр должностей",90);
            }
            case FINANCE->{
                if(menu.kind()==AdministrativeKind.BANK){
                    line(g,(municipalAccount?"Поселение: "+menu.municipalAccount():"Личные деньги: "+menu.bankAccount())+" мед.",58,103,INK);
                    if(menu.manager())line(g,(municipalAccount?"Личный счёт: "+menu.bankAccount():"Счёт поселения: "+menu.municipalAccount())+" мед.",58,115,MUTED);
                    line(g,"Личный кошелёк: "+menu.walletCoins()+" мед.",58,126,MUTED);
                    line(g,"Сумма:",58,140,MUTED);
                }else if(menu.kind()==AdministrativeKind.TREASURY){
                    line(g,"Ваш долг городу: "+menu.taxDebt()+" медных",58,82,INK);
                    line(g,"Монет в кошельке: "+menu.walletCoins()+" медных",58,102,MUTED);
                    line(g,"Оплатить часть:",58,127,MUTED);
                    line(g,"Все платежи поступают в городской банк.",58,188,MUTED);
                }else placeholder(g,"Физические резервы и обязательства",90);
            }
            case STORAGE->{
                if(menu.kind()==AdministrativeKind.CENTRAL_WAREHOUSE){                    line(g,"Комнат: "+menu.warehouseRooms().size()+" | стр. "+(warehousePage+1),58,84,MUTED);
                    for(int i=0;i<2;i++){
                        int index=warehousePage*2+i;
                        if(index<menu.warehouseRooms().size()){
                            String label=menu.warehouseRooms().get(index);
                            if(font.width(label)>258)
                                label=font.plainSubstrByWidth(label,249)+"…";
                            line(g,label,58,105+i*14,MUTED);
                        }
                    }
                    if(menu.warehouseRooms().isEmpty())line(g,"Построй комнату и отметь два угла.",58,105,MUTED);
                }else placeholder(g,"Привязанные реальные контейнеры",90);
            }
            case SERVICES->renderServices(g);
            case LEASE->renderLease(g);
            case FOOD->renderFood(g);
            case TRADE->placeholder(g,"Торговые места и заказы",90);
            case LAND->renderRows(g,"Участки, продажа и аренда",menu.pageRows());
            case CASES->renderRows(g,menu.kind()==AdministrativeKind.GUARD_ADMINISTRATION?"Ордера и розыск":"Судебные дела",menu.pageRows());
            case CELLS->renderRows(g,"Записи камер",menu.pageRows());
            case GUARDS->renderRows(g,"Стража",menu.pageRows());
            case LOG->placeholder(g,"Журнал административных действий",90);
            case SETTINGS->placeholder(g,menu.manager()?"Настройки службы":"Нет прав управления",90);
        }
        if(selected!=AdministrativeMenuLayout.Tab.FOOD)
            line(g,menu.manager()?"Права управления подтверждены сервером.":"Доступен разрешённый просмотр.",58,204,MUTED);
    }
    /** The services a hamlet keeps inside its town hall. */
    private void renderServices(GuiGraphics g){
        if(!menu.hallServices()){
            line(g,"Банк, казначейство и склад вынесены в отдельные здания.",58,103,INK);
            line(g,"Отдельные службы доступны с уровня «Деревня».",58,124,MUTED);
            return;
        }
        switch(serviceSection){
            case 0->{
                line(g,(municipalAccount?"Поселение: "+menu.municipalAccount():"Личные деньги: "+menu.bankAccount())+" мед.",58,103,INK);
                if(menu.manager())line(g,(municipalAccount?"Личный счёт: "+menu.bankAccount():"Счёт поселения: "+menu.municipalAccount())+" мед.",58,115,MUTED);
                line(g,"Личный кошелёк: "+menu.walletCoins()+" мед.",58,127,MUTED);
                line(g,"Ваш долг городу: "+menu.taxDebt()+" медных",58,139,MUTED);
                line(g,"Сумма:",58,151,MUTED);
            }
            case 1->{
                line(g,"Комнат: "+menu.warehouseRooms().size()+" | стр. "+(warehousePage+1),58,103,MUTED);
                for(int i=0;i<2;i++){
                    int index=warehousePage*2+i;
                    if(index<menu.warehouseRooms().size())
                        line(g,font.plainSubstrByWidth(menu.warehouseRooms().get(index),258),58,125+i*14,MUTED);
                }
                if(menu.warehouseRooms().isEmpty())line(g,"Построй комнату и отметь два угла.",58,125,MUTED);
            }
            default->{
                line(g,"Участков в аренде и на продлении: "+menu.leaseRows().size(),58,103,INK);
                int i=0;
                for(var row:menu.leaseRows()){
                    if(i>=5)break;
                    line(g,font.plainSubstrByWidth(row.label(),258),58,125+i*15,MUTED);i++;
                }
                if(i==0)line(g,"Нет участков в аренде и на продлении.",58,125,MUTED);
                line(g,"Оплата и продление — в банке, деньги идут в городскую казну.",58,196,MUTED);
            }
        }
    }
    private void renderLease(GuiGraphics g){
        line(g,"Оплата и продление аренды участков города",58,86,MUTED);
        line(g,"Деньги поступают в городскую казну.",58,103,INK);
        int i=0;
        for(var row:menu.leaseRows()){
            if(i>=6)break;
            line(g,font.plainSubstrByWidth(row.label(),258),58,125+i*15,MUTED);i++;
        }
        if(i==0)line(g,"Нет участков в аренде и на продлении.",58,125,MUTED);
    }
    private void renderFood(GuiGraphics g){        if(!menu.member()){line(g,"Доступно только гражданам этого города.",58,110,ACCENT);return;}
        var v=menu.foodView();
        if(foodPage==0){
            if(!v.configured()){
                line(g,"План продовольствия ещё не настроен.",58,113,ACCENT);
            }else{
                line(g,"Жителей: "+v.residents()+" | день TFC: "+v.day()+" | запас на "+v.coverage()+" д.",58,109,INK);
                if(!v.complete())line(g,"СКЛАД НЕДОСТУПЕН: закупка заблокирована",58,125,ACCENT);
                else{
                    line(g,"Годных порций: "+v.edible()+" / цель: "+v.target(),58,125,INK);
                    line(g,"Испорчено: "+v.rotten()+" | не хватает: "+v.missing(),58,141,v.missing()>0?ACCENT:MUTED);
                    var diet=v.diet();
                    line(g,"Рацион: цель "+diet.groupTarget()+" на группу, нехватка: "+
                        (diet.greatestDeficit()<0?"нет":ru.projectkingdom.npc.KingdomMunicipalDietPlan
                            .groupName(diet.greatestDeficit())),58,157,diet.greatestDeficit()<0?MUTED:ACCENT);
                    line(g,"З "+v.groups().get(0)+" Ф "+v.groups().get(1)
                        +" О "+v.groups().get(2)+" Б "+v.groups().get(3)
                        +" М "+v.groups().get(4),58,169,INK);
                }
            }
            if(v.canConfigure())line(g,"Население:",58,177,MUTED);
        }else if(foodPage==1){
            line(g,"По дефициту рациона — проверенные товары рынка",58,103,MUTED);
            for(int i=0;i<v.offers().size();i++){
                var offer=v.offers().get(i);
                String prefix=offer.itemId().equals(selectedFood)?"● ":"  ";
                String name=prefix+offer.itemId();
                if(font.width(name)>174)name=font.plainSubstrByWidth(name,169)+"…";
                line(g,name,58,111+i*15,INK);
                line(g,offer.unitPrice()+" м.",230,111+i*15,MUTED);
            }
            if(v.offers().isEmpty())line(g,"Нет доступных предложений с реальной едой.",58,131,ACCENT);
            if(menu.kind()==AdministrativeKind.BANK&&menu.manager())
                line(g,"Количество (1–16):",58,183,MUTED);
            else line(g,"Оплата: в меню банка, уполномоченным казначеем.",58,184,MUTED);
        }else{
            line(g,"Последние заказы (обновятся при открытии):",58,108,MUTED);
            int i=0;
            for(String entry:v.shipments()){
                String text=font.plainSubstrByWidth(entry,242);
                line(g,text,58,125+i*16,MUTED);i++;
            }
            if(i==0)line(g,"Оплаченных заявок пока нет.",58,130,MUTED);
        }
        if(!v.notice().isBlank()){
            String notice=font.plainSubstrByWidth(v.notice(),245);
            line(g,notice,58,204,ACCENT);
        }else line(g,"Проверки и оплата выполняются только сервером.",58,204,MUTED);
    }
    private void placeholder(GuiGraphics g,String text,int y){line(g,text,58,y,MUTED);line(g,"Подробные действия подключаются по этапам.",58,y+18,MUTED);}
    private void renderRows(GuiGraphics g,String heading,List<String> rows){line(g,heading,58,82,MUTED);int y=100;for(String row:rows){if(justiceInput!=null&&y>=158)break;line(g,font.plainSubstrByWidth(row,258),58,y,MUTED);y+=15;}if(rows.isEmpty())line(g,"Нет записей.",58,y,MUTED);}
    private void line(GuiGraphics g,String text,int x,int y,int color){g.drawString(font,KingdomFonts.readable(text),x,y,color,false);}
    private static Item tabIcon(AdministrativeMenuLayout.Tab tab){return switch(tab){
        case INFO -> Items.BOOK;
        case CITIZENS -> Items.VILLAGER_SPAWN_EGG;
        case OFFICES -> Items.WRITABLE_BOOK;
        case SERVICES -> Items.EMERALD;
        case FINANCE -> Items.GOLD_INGOT;
        case LEASE -> Items.OAK_SIGN;
        case STORAGE -> Items.CHEST;
        case FOOD -> Items.BREAD;
        case TRADE -> Items.EMERALD;
        case LAND -> Items.GRASS_BLOCK;
        case CASES -> Items.PAPER;
        case CELLS -> Items.IRON_BARS;
        case GUARDS -> Items.SHIELD;
        case LOG -> Items.WRITABLE_BOOK;
        case SETTINGS -> Items.COMPARATOR;
    };}
    private static String title(AdministrativeMenuLayout.Tab tab){return switch(tab){
        case INFO->"Сведения";case CITIZENS->"Граждане";case OFFICES->"Должности";case SERVICES->"Службы";
        case FINANCE->"Финансы";case LEASE->"Аренда";case STORAGE->"Склад";case FOOD->"Продовольствие";
        case TRADE->"Рынок";case LAND->"Земля";case CASES->"Дела";case CELLS->"Камеры";case GUARDS->"Стража";case LOG->"Журнал";case SETTINGS->"Настройки";};}
    private record ActionButton(AdministrativeMenuLayout.Tab tab,Button button,boolean managerOnly,int section){}
    @Override public void render(GuiGraphics g,int mouseX,int mouseY,float partial){renderBackground(g);super.render(g,mouseX,mouseY,partial);renderTooltip(g,mouseX,mouseY);}
}
