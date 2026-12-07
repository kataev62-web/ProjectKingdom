package ru.projectkingdom.enterprise;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import ru.projectkingdom.core.KingdomFonts;
import ru.projectkingdom.network.*;
import ru.projectkingdom.npc.*;

/** Dedicated slot-free, server-backed mine drawing board. */
public final class MinePlanScreen extends AbstractContainerScreen<EnterpriseCoreMenu> {
    private static final int INK=0xff312116,WOOD=0xff916132,READY=0xff719568,PLAN=0xffb5a078;
    private MinePlanSnapshotPacket state;
    private int floor,sectionWidth=3,sectionHeight=3,length=16;
    private KingdomMineSettings.Heading heading=KingdomMineSettings.Heading.NORTH;
    private BlockPos selected;private boolean preview;private Button confirm;
    private double scale=4,centerX,centerZ;
    public MinePlanScreen(EnterpriseCoreMenu menu,Inventory inventory,MinePlanSnapshotPacket state){
        super(menu,inventory,KingdomFonts.readable("Чертёж шахты"));this.state=state;imageWidth=480;imageHeight=290;
        if(state.shaft()!=null){centerX=(state.shaft().minX()+state.shaft().maxX())/2.;centerZ=(state.shaft().minZ()+state.shaft().maxZ())/2.;}
    }
    public static void accept(MinePlanSnapshotPacket packet){
        var mc=Minecraft.getInstance();if(mc.player==null||!(mc.player.containerMenu instanceof EnterpriseCoreMenu menu)
            ||menu.containerId!=packet.containerId()||!menu.enterpriseId().equals(packet.enterprise()))return;
        if(mc.screen instanceof MinePlanScreen screen){screen.state=packet;screen.preview=false;if(screen.confirm!=null)screen.confirm.active=false;}
        else if(mc.screen instanceof EnterpriseCoreScreen)mc.setScreen(new MinePlanScreen(menu,mc.player.getInventory(),packet));
    }
    @Override protected void init(){
        imageWidth=Math.min(480,width-8);imageHeight=Math.min(290,height-8);super.init();
        int footer=(imageWidth-20)/4,control=(imageWidth-128)/3;
        button("Назад",8,imageHeight-25,footer,()->minecraft.setScreen(new EnterpriseCoreScreen(menu,minecraft.player.getInventory(),title)));
        button("Обновить",12+footer,imageHeight-25,footer,()->request(false));
        button("Просмотр",16+footer*2,imageHeight-25,footer,()->{preview=selected!=null;confirm.active=preview;});
        confirm=button("Принять",20+footer*3,imageHeight-25,footer-8,()->{if(preview){request(true);preview=false;confirm.active=false;}});confirm.active=false;
        button("Этаж ◀",8,27,65,()->{floor=Math.max(0,floor-1);reset();});
        button("▶",77,27,30,()->{floor=Math.min(state.levels()-1,floor+1);reset();});
        button(""+heading.label(),116,imageHeight-72,control,()->{heading=heading.next();rebuild();reset();});
        button("Шир.: "+sectionWidth,120+control,imageHeight-72,control,()->{sectionWidth=sectionWidth==9?3:sectionWidth+1;rebuild();invalidatePreview();});
        button("Выс.: "+sectionHeight,124+control*2,imageHeight-72,control,()->{sectionHeight=sectionHeight==9?3:sectionHeight+1;rebuild();invalidatePreview();});
        button("Длина: "+length,116,imageHeight-49,110,()->{length=length>=64?1:length+1;rebuild();invalidatePreview();});
        button("−",230,imageHeight-49,25,()->{length=Math.max(1,length-1);rebuild();invalidatePreview();});
    }
    private void rebuild(){clearWidgets();init();}
    private Button button(String text,int x,int y,int w,Runnable action){return addRenderableWidget(Button.builder(KingdomFonts.readable(text),b->action.run()).bounds(leftPos+x,topPos+y,w,20).build());}
    private void reset(){selected=null;invalidatePreview();}
    private void invalidatePreview(){preview=false;if(confirm!=null)confirm.active=false;}
    private void request(boolean submit){KingdomNetwork.CHANNEL.sendToServer(new MinePlanRequestPacket(menu.enterpriseId(),submit,floor,heading,selected==null?BlockPos.ZERO:selected,sectionWidth,sectionHeight,length));}
    private int mapLeft(){return leftPos+116;}private int mapTop(){return topPos+48;}private int mapRight(){return leftPos+imageWidth-12;}private int mapBottom(){return topPos+imageHeight-110;}
    private int px(double x){return (mapLeft()+mapRight())/2+(int)Math.round((x-centerX)*scale);}
    private int pz(double z){return (mapTop()+mapBottom())/2+(int)Math.round((z-centerZ)*scale);}
    private void cell(GuiGraphics g,BlockPos p,int color){int x=px(p.getX()),z=pz(p.getZ());g.fill(x,z,x+Math.max(1,(int)scale),z+Math.max(1,(int)scale),color);}
    private BlockPos previewOrigin(){
        if(selected==null||state.shaft()==null)return null;
        if(selected.equals(KingdomMineTunnelService.origin(state.shaft(),floor,heading)))return selected;
        for(var r:state.routes())if(r.tunnel().floor()==floor){var pos=KingdomMineTunnelService.branchOrigin(r.tunnel(),selected.below(),heading,r.completed());if(pos!=null)return pos;}
        return null;
    }
    @Override protected void renderBg(GuiGraphics g,float partial,int mouseX,int mouseY){
        g.fill(leftPos,topPos,leftPos+imageWidth,topPos+imageHeight,WOOD);g.fill(leftPos+4,topPos+4,leftPos+imageWidth-4,topPos+imageHeight-4,0xfff1d69c);
        g.fill(mapLeft(),mapTop(),mapRight(),mapBottom(),0xffd4ba85);
        if(state.shaft()==null)return;
        var shaft=state.shaft();
        // Side view: colour is persisted work progress, rather than a fabricated terrain scan.
        int y0=topPos+58,step=Math.max(3,(imageHeight-176)/Math.max(1,state.levels()));
        g.fill(leftPos+43,y0,leftPos+75,y0+state.levels()*step,PLAN);
        g.fill(leftPos+43,y0,leftPos+75,y0+Math.min(state.levels()*step,state.depth()*step/5),READY);
        g.fill(leftPos+46,y0,leftPos+48,y0+state.levels()*step,WOOD);g.fill(leftPos+52,y0,leftPos+54,y0+state.levels()*step,WOOD);
        for(int i=0;i<state.levels();i++){int y=y0+(i+1)*step;g.fill(leftPos+48,y-2,leftPos+53,y-1,WOOD);g.fill(leftPos+55,y-2,leftPos+75,y,WOOD);if(i==floor)g.fill(leftPos+78,y-2,leftPos+83,y+1,INK);g.drawString(font,""+i,leftPos+15,y-4,INK,false);}
        g.enableScissor(mapLeft(),mapTop(),mapRight(),mapBottom());
        for(int x=shaft.minX();x<=shaft.maxX();x++)for(int z=shaft.minZ();z<=shaft.maxZ();z++)cell(g,new BlockPos(x,0,z),WOOD);
        for(var r:state.routes())if(r.tunnel().floor()==floor)drawRoute(g,r.tunnel(),r.completed(),false);
        for(var pos:state.supports())if(state.routes().stream().anyMatch(r->r.tunnel().floor()==floor
            &&pos.getY()>=r.tunnel().origin().getY()+2&&pos.getY()<r.tunnel().origin().getY()+r.tunnel().height()))cell(g,pos,INK);
        if(state.survey()!=null&&Math.abs(state.survey().getY()-(shaft.surfaceY()-(floor+1)*5))<=4)cell(g,state.survey(),0xffa33326);
        var origin=previewOrigin();if(origin!=null){cell(g,origin,0xff3d6c9e);if(preview)drawRoute(g,new KingdomMineSettings.Tunnel(java.util.UUID.randomUUID(),origin,floor,heading,sectionWidth,sectionHeight,length),0,true);}
        g.disableScissor();
    }
    private void drawRoute(GuiGraphics g,KingdomMineSettings.Tunnel t,int completed,boolean ghost){
        var across=t.heading().direction().getClockWise();for(int d=1;d<=t.length();d++)for(int w=-t.width()/2;w<=(t.width()-1)/2;w++)cell(g,t.origin().relative(t.heading().direction(),d).relative(across,w),ghost?0xff7099bb:d<=completed?READY:PLAN);
        var end=t.origin().relative(t.heading().direction(),t.length());
        String direction=switch(t.heading()){case NORTH->"↑";case EAST->"→";case SOUTH->"↓";case WEST->"←";};
        g.drawString(font,KingdomFonts.readable(direction),px(end.getX()),pz(end.getZ()),INK,false);
    }
    @Override protected void renderLabels(GuiGraphics g,int mx,int my){
        line(g,"Чертёж шахты · этаж "+floor,116,14);line(g,"Глубина: "+state.depth()+" м",8,14);
        if(state.shaft()==null){line(g,"Сначала разметьте ствол в предприятии.",116,61);return;}
        g.fill(116,32,122,38,READY);line(g,"Пройдено",126,31);
        g.fill(183,32,189,38,PLAN);line(g,"План",193,31);
        g.fill(229,32,235,38,INK);line(g,"Опоры",239,31);
        String hint=selected==null?"Нажмите выход ствола или готовый тоннель.":"Начало: "+selected.toShortString()+" · "+heading.label();
        line(g,state.message().isEmpty()?hint:state.message(),8,imageHeight-88);
        line(g,state.geology(),8,imageHeight-101);
        line(g,"Красный: проба",264,imageHeight-43);
    }
    private void line(GuiGraphics g,String text,int x,int y){g.drawString(font,KingdomFonts.readable(font.plainSubstrByWidth(text,imageWidth-x-8)),x,y,INK,false);}
    @Override public boolean mouseClicked(double x,double y,int button){
        if(button==0&&x>=mapLeft()&&x<mapRight()&&y>=mapTop()&&y<mapBottom()&&state.shaft()!=null){
            int wx=(int)Math.floor(centerX+(x-(mapLeft()+mapRight())/2.)/scale),wz=(int)Math.floor(centerZ+(y-(mapTop()+mapBottom())/2.)/scale);
            var shaftOrigin=KingdomMineTunnelService.origin(state.shaft(),floor,heading);BlockPos click=new BlockPos(wx,shaftOrigin.getY(),wz);selected=null;
            if(state.shaft().contains(click))selected=shaftOrigin;
            else for(var r:state.routes())if(r.tunnel().floor()==floor){var snapped=MinePlanGeometry.snap(r.tunnel(),r.completed(),click,heading);if(snapped!=null){selected=snapped;break;}}
            preview=false;confirm.active=false;return true;
        }
        return super.mouseClicked(x,y,button);
    }
    @Override public boolean mouseDragged(double x,double y,int button,double dx,double dy){if(button==1&&x>=mapLeft()&&x<mapRight()&&y>=mapTop()&&y<mapBottom()){centerX-=dx/scale;centerZ-=dy/scale;return true;}return super.mouseDragged(x,y,button,dx,dy);}
    @Override public boolean mouseScrolled(double x,double y,double delta){if(x>=mapLeft()&&x<mapRight()&&y>=mapTop()&&y<mapBottom()){scale=Math.max(1,Math.min(12,scale+delta));return true;}return super.mouseScrolled(x,y,delta);}
    @Override public void render(GuiGraphics g,int x,int y,float partial){
        renderBackground(g);super.render(g,x,y,partial);
        if(!state.message().isEmpty()&&x>=leftPos+8&&x<leftPos+imageWidth-8
            &&y>=topPos+imageHeight-90&&y<=topPos+imageHeight-78)
            g.renderTooltip(font,KingdomFonts.readable(state.message()),x,y);
    }
}
