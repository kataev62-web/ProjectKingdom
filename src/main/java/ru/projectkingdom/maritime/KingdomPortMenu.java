package ru.projectkingdom.maritime;

import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.SimpleContainerData;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import ru.projectkingdom.npc.KingdomEnterpriseData;
import ru.projectkingdom.npc.KingdomPhysicalCash;

/** Seven-section port console; all state changes are validated again server-side. */
public final class KingdomPortMenu extends AbstractContainerMenu {
    public static final int TAB_INFO=0, TAB_WAREHOUSES=1, TAB_SHIPS=2, TAB_ROUTES=3,
            TAB_CARGO=4, TAB_TARIFFS=5, TAB_FINANCE=6;
    public static final int ROUTE_ORIGIN=10, ROUTE_DESTINATION=11, FARE_UP=12, FARE_DOWN=13,
            FEE_UP=14, FEE_DOWN=15, TOGGLE_PUBLIC=16, TOGGLE_GOVERNMENT=17,
            BIND_SETTLEMENT=18, WITHDRAW=19, REGISTER_SHIP=20, TRANSFER_CARGO=21;

    private final BlockPos pos;
    private final KingdomPortBlockEntity port;
    private final boolean manager;
    private final SimpleContainerData data = new SimpleContainerData(5);
    private final String portName, townName, routeSummary;
    private final long cashValue;
    private final java.util.List<String> financeSummary;

    /** Client constructor. */
    public KingdomPortMenu(int id, Inventory inventory, FriendlyByteBuf buffer) {
        this(id, inventory, buffer.readBlockPos(), null,
                buffer.readBoolean(), buffer.readUtf(40), buffer.readInt(), buffer.readInt(), buffer.readBoolean(),
                buffer.readBoolean(), buffer.readUtf(48), buffer.readUtf(120), buffer.readLong(), readFinance(buffer));
    }
    private static java.util.List<String> readFinance(FriendlyByteBuf buffer) {
        int count = buffer.readVarInt(); java.util.List<String> result = new java.util.ArrayList<>();
        for (int i=0;i<count;i++) result.add(buffer.readUtf(48)+" — "+buffer.readLong()+" мед." );
        return result;
    }
    public KingdomPortMenu(int id, Inventory inventory, KingdomPortBlockEntity port, boolean manager) {
        this(id, inventory, port.getBlockPos(), port, manager, port.portName(), port.farePerStack(), port.portFee(),
                port.publicPort(), port.governmentPort(), port.townName(),
                port.routeSummary(inventory.player), KingdomPhysicalCash.value(port.cashbox()),
                latestFinance(port, inventory.player.getServer()));
    }
    private static java.util.List<String> latestFinance(KingdomPortBlockEntity port, net.minecraft.server.MinecraftServer server) {
        if (server == null) return java.util.List.of();
        var entries = KingdomMaritimeData.get(server).financeFor(port.key());
        int from = Math.max(0, entries.size()-7); java.util.List<String> result = new java.util.ArrayList<>();
        for (int i=from;i<entries.size();i++) result.add(entries.get(i).type()+" — "+entries.get(i).copper()+" мед.");
        return result;
    }
    private KingdomPortMenu(int id, Inventory inventory, BlockPos pos, KingdomPortBlockEntity port, boolean manager,
                            String portName, int fare, int fee, boolean publicPort, boolean government,
                            String townName, String routeSummary, long cashValue, java.util.List<String> financeSummary) {
        super(KingdomPortRegistry.MENU.get(), id);
        this.pos=pos.immutable(); this.port=port; this.manager=manager; this.portName=portName;
        this.townName=townName; this.routeSummary=routeSummary; this.cashValue=cashValue; this.financeSummary=financeSummary;
        data.set(0,TAB_INFO); data.set(1,fare); data.set(2,fee); data.set(3,publicPort?1:0); data.set(4,government?1:0);
        addDataSlots(data);
        Container cargo = port == null ? new net.minecraft.world.SimpleContainer(27) : port.cargo();
        for (int row=0; row<3; row++) for (int col=0; col<9; col++)
            addSlot(new PortSlot(cargo,col+row*9,94+col*18,53+row*18,this,manager));
        for (int row=0; row<3; row++) for (int col=0; col<9; col++)
            addSlot(new Slot(inventory,col+row*9,94+col*18,128+row*18));
        for (int col=0; col<9; col++) addSlot(new Slot(inventory,col+27,94+col*18,186));
    }
    private static final class PortSlot extends Slot {
        private final KingdomPortMenu menu; private final boolean manager;
        PortSlot(Container container,int slot,int x,int y,KingdomPortMenu menu,boolean manager){super(container,slot,x,y);this.menu=menu;this.manager=manager;}
        @Override public boolean isActive(){return manager && menu.tab()==TAB_WAREHOUSES;}
        @Override public boolean mayPlace(ItemStack stack){return isActive() && super.mayPlace(stack);}
        @Override public boolean mayPickup(Player player){return isActive() && super.mayPickup(player);}
    }
    public int tab(){return data.get(0);} public int fare(){return data.get(1);} public int fee(){return data.get(2);}
    void setClientTab(int value){if(value>=0&&value<=TAB_FINANCE)data.set(0,value);}
    public boolean publicPort(){return data.get(3)!=0;} public boolean governmentPort(){return data.get(4)!=0;}
    public BlockPos portPos(){return pos;} public String portName(){return portName;} public String townName(){return townName;}
    public String routeSummary(){return routeSummary;} public long cashValue(){return cashValue;}
    public java.util.List<String> financeSummary(){return financeSummary;}
    public boolean manager(){return manager;}

    @Override public boolean clickMenuButton(Player player,int action) {
        if (!stillValid(player) || port == null || !(player instanceof ServerPlayer server)) return false;
        if (action>=0 && action<=TAB_FINANCE) { data.set(0,action); return true; }
        if (!port.canManage(server) && action != ROUTE_DESTINATION && action != TRANSFER_CARGO) return false;
        var ledger=KingdomMaritimeData.get(server.getServer());
        switch(action) {
            case ROUTE_ORIGIN -> {
                if (ledger.selectRouteOrigin(server.getUUID(),port.owner(),port.key()))
                    server.sendSystemMessage(net.minecraft.network.chat.Component.literal("[Порт] Порт отправления выбран. Откройте порт назначения и подтвердите маршрут."));
            }
            case ROUTE_DESTINATION -> {
                String source=ledger.selectedRouteOrigin(server.getUUID());
                if (source!=null && ledger.linkRouteDestination(server.getUUID(),port.key())) {
                    KingdomMaritimeEvents.mirrorCurrentsRoute(server,source,port.key());
                    server.sendSystemMessage(net.minecraft.network.chat.Component.literal("[Порт] Маршрут сохранён в Kingdom и передан навигационному адаптеру Currents of Trade."));
                } else server.sendSystemMessage(net.minecraft.network.chat.Component.literal("[Порт] Назначение недоступно: выберите свой порт отправления и используйте публичный порт назначения."));
            }
            case FARE_UP -> port.adjustFare(server,10);
            case FARE_DOWN -> port.adjustFare(server,-10);
            case FEE_UP -> port.adjustPortFee(server,5);
            case FEE_DOWN -> port.adjustPortFee(server,-5);
            case TOGGLE_PUBLIC -> port.togglePublic(server);
            case TOGGLE_GOVERNMENT -> port.toggleGovernment(server);
            case BIND_SETTLEMENT -> port.bindSettlement(server);
            case WITHDRAW -> withdraw(server,port,ledger);
            case REGISTER_SHIP -> KingdomPortLogistics.registerNearby(server,port);
            case TRANSFER_CARGO -> KingdomPortLogistics.transferAtPort(server,port);
            default -> { return false; }
        }
        return true;
    }
    private static void withdraw(ServerPlayer player, KingdomPortBlockEntity port, KingdomMaritimeData ledger) {
        if (!player.getUUID().equals(port.owner())) {
            player.sendSystemMessage(net.minecraft.network.chat.Component.literal("[Порт] Получить доход из кассы может только владелец порта."));
            return;
        }
        long balance=KingdomPhysicalCash.value(port.cashbox());
        if (balance<1) { player.sendSystemMessage(net.minecraft.network.chat.Component.literal("[Порт] В кассе нет наличных монет.")); return; }
        long amount=Math.min(balance,1_000_000L);
        if (!KingdomPhysicalCash.withdraw(player,port.cashbox(),amount)) {
            player.sendSystemMessage(net.minecraft.network.chat.Component.literal("[Порт] Не удалось поместить монеты в ваш кошелёк.")); return;
        }
        ledger.recordFinance(java.util.UUID.randomUUID(),port.key(),player.getUUID(),"Выдача дохода владельцу",amount,
                player.serverLevel().getGameTime());
        player.sendSystemMessage(net.minecraft.network.chat.Component.literal("[Порт] Получено "+amount+" медных монет."));
    }
    @Override public ItemStack quickMoveStack(Player player,int index) {
        if(index<0||index>=slots.size())return ItemStack.EMPTY;
        Slot slot=slots.get(index); if(!slot.hasItem()||!slot.isActive())return ItemStack.EMPTY;
        ItemStack original=slot.getItem(), copy=original.copy();
        int cargoSlots=27, playerStart=cargoSlots, playerEnd=slots.size();
        boolean moved=index<cargoSlots ? moveItemStackTo(original,playerStart,playerEnd,true)
                : moveItemStackTo(original,0,cargoSlots,false);
        if(!moved)return ItemStack.EMPTY;
        if(original.isEmpty())slot.set(ItemStack.EMPTY);else slot.setChanged();
        return copy;
    }
    @Override public boolean stillValid(Player player) {
        return port!=null && port.stillValid(player) && (manager ? port.canManage(player) : port.canView(player));
    }
}
