package ru.projectkingdom.map;
import java.util.List;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Review selected parcels. Requests stay disabled until the server contract is connected. */
final class KingdomLandSelectionScreen extends Screen {
    private final Screen parent;
    private final List<KingdomCityMapContract.Chunk> chunks;
    private int offset;
    KingdomLandSelectionScreen(Screen parent,List<KingdomCityMapContract.Chunk> chunks){
        super(Component.literal("Резервирование и аренда"));this.parent=parent;this.chunks=List.copyOf(chunks);
    }
    private int rows(){return Math.max(1,(height-125)/12);}
    @Override protected void init(){
        int w=Math.min(220,width-16),x=(width-w)/2;
        var reserve=addRenderableWidget(Button.builder(Component.literal("Зарезервировать"),b->{})
                .bounds(x,height-68,w,20).build());reserve.active=false;
        var lease=addRenderableWidget(Button.builder(Component.literal("Запросить аренду"),b->{})
                .bounds(x,height-46,w,20).build());lease.active=false;
        addRenderableWidget(Button.builder(Component.literal("К карте"),b->onClose())
                .bounds(x,height-24,w,20).build());
    }
    @Override public void render(GuiGraphics g,int mx,int my,float partial){
        renderBackground(g);
        g.drawCenteredString(font,title,width/2,10,0xFFFFE5BB);
        g.drawCenteredString(font,"Выбрано чанков: "+chunks.size(),width/2,25,0xFFFFFFFF);
        g.drawCenteredString(font,"Проверка аренды сервером пока недоступна",width/2,39,0xFFFFBB77);
        for(int i=0;i<rows()&&i+offset<chunks.size();i++){
            var c=chunks.get(i+offset);
            g.drawCenteredString(font,"Чанк "+c.x()+", "+c.z(),width/2,54+i*12,0xFFFFFFFF);
        }
        super.render(g,mx,my,partial);
    }
    @Override public boolean mouseScrolled(double x,double y,double d){
        offset=Math.max(0,Math.min(Math.max(0,chunks.size()-rows()),offset-(int)Math.signum(d)));return true;
    }
    @Override public void onClose(){if(minecraft!=null)minecraft.setScreen(parent);}
    @Override public boolean isPauseScreen(){return false;}
}
