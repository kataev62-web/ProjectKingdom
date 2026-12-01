package ru.projectkingdom.map;
import java.util.List;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import ru.projectkingdom.network.KingdomNetwork;
import ru.projectkingdom.network.LandLeaseRequestPacket;

/**
 * Review of the selected parcels.
 *
 * <p>The screen asks the server: it has no authority over land. The reservation is confirmed
 * by the server, and a lease is only granted when the price was really paid at the city
 * bank.
 */
final class KingdomLandSelectionScreen extends Screen {
    private final Screen parent;
    private final List<KingdomCityMapContract.Chunk> chunks;
    private int offset, selected;
    private Button lease;
    KingdomLandSelectionScreen(Screen parent,List<KingdomCityMapContract.Chunk> chunks){
        super(Component.literal("Резервирование и аренда"));this.parent=parent;this.chunks=List.copyOf(chunks);
    }
    private int rows(){return Math.max(1,(height-125)/12);}
    @Override protected void init(){
        int w=Math.min(220,width-16),x=(width-w)/2;
        var reserve=addRenderableWidget(Button.builder(Component.translatable("screen.kingdomnpc.land.reserve"),b->{})
                .bounds(x,height-68,w,20).build());reserve.active=false;
        reserve.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.translatable("screen.kingdomnpc.land.reservation_unavailable")));
        lease=addRenderableWidget(Button.builder(Component.translatable("screen.kingdomnpc.land.lease_selected"),b->send())
                .bounds(x,height-46,w,20).build());lease.active=!chunks.isEmpty();
        addRenderableWidget(Button.builder(Component.literal("К карте"),b->onClose())
                .bounds(x,height-24,w,20).build());
    }
    /** Each payment is explicit: never silently charge for an entire multi-selection. */
    private void send(){
        if(chunks.isEmpty() || selected<0 || selected>=chunks.size())return;
        var chunk=chunks.get(selected);
        KingdomNetwork.CHANNEL.sendToServer(new LandLeaseRequestPacket(chunk.dimension(),chunk.x(),chunk.z(),false));
    }
    @Override public boolean mouseClicked(double x,double y,int button){
        if(button==0 && y>=54 && y<54+rows()*12){
            int index=offset+(int)((y-54)/12);
            if(index<chunks.size()){
                selected=index;
                return true;
            }
        }
        return super.mouseClicked(x,y,button);
    }
    @Override public void render(GuiGraphics g,int mx,int my,float partial){
        renderBackground(g);
        g.drawCenteredString(font,title,width/2,10,0xFFFFE5BB);
        g.drawCenteredString(font,"Выбрано чанков: "+chunks.size(),width/2,25,0xFFFFFFFF);
        g.drawCenteredString(font,"Решение принимает сервер, оплата — в городском банке",width/2,39,0xFFFFBB77);
        for(int i=0;i<rows()&&i+offset<chunks.size();i++){
            var c=chunks.get(i+offset);
            boolean current=i+offset==selected;
            if(current)g.fill(8,53+i*12,width-8,65+i*12,0x805B4930);
            g.drawCenteredString(font,(current?"▸ ":"")+"Чанк "+c.x()+", "+c.z(),width/2,54+i*12,current?0xFFFFE5BB:0xFFFFFFFF);
        }
        super.render(g,mx,my,partial);
    }
    @Override public boolean mouseScrolled(double x,double y,double d){
        offset=Math.max(0,Math.min(Math.max(0,chunks.size()-rows()),offset-(int)Math.signum(d)));return true;
    }
    @Override public void onClose(){if(minecraft!=null)minecraft.setScreen(parent);}
    @Override public boolean isPauseScreen(){return false;}
}
