package ru.projectkingdom.npc.client;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.glfw.GLFW;
import ru.projectkingdom.npc.KingdomNpcMod;
import ru.projectkingdom.npc.WorkPage;

/** Client presentation only. The server owns the slots, permissions and mutations. */
@Mod.EventBusSubscriber(modid=KingdomNpcMod.MOD_ID,value=Dist.CLIENT,bus=Mod.EventBusSubscriber.Bus.FORGE)
public final class KingdomWorkScreen extends ContainerScreen {
    private static final int GOLD=0xFFD8B472, INK=0xFF35261E, CREAM=0xFFFFEDC1, GREEN=0xFF225347;
    private static final String[] TABS={"Жизнь","Смена","Склад","Договор","Задание"};
    private final WorkPage initial;
    private WorkPage page;
    private WorkLayout box;
    private final List<Integer> rows=new ArrayList<>();
    private final String[] details=new String[27];
    private final String[] labels=new String[27];
    private int first,selected=-1,detailScroll;
    private boolean armed;
    private String chosen="";
    private int revision=-1;
    private List<net.minecraft.util.FormattedCharSequence> lines=List.of();

    @SubscribeEvent public static void opening(ScreenEvent.Opening event){
        if(!(event.getNewScreen() instanceof ContainerScreen screen) || screen instanceof KingdomWorkScreen
                ||screen.getMenu().getRowCount()!=3 || Minecraft.getInstance().player==null)return;
        if(!(screen.getTitle().getContents() instanceof TranslatableContents title)
                || !title.getKey().startsWith(WorkPage.PREFIX))return;
        var kind=WorkPage.read(title.getKey().substring(WorkPage.PREFIX.length()));
        if(kind!=null)event.setNewScreen(new KingdomWorkScreen(screen.getMenu(),screen.getTitle(),kind));
    }

    private KingdomWorkScreen(ChestMenu menu,Component title,WorkPage initial){
        super(menu,Minecraft.getInstance().player.getInventory(),title);
        this.initial=initial;
    }

    @Override protected void init(){
        super.init();
        revision=-1;
        sync();
    }

    private ItemStack item(int slot){return menu.getSlot(slot).getItem();}

    private String describe(ItemStack stack){
        var result=new StringBuilder(stack.getHoverName().getString().replace(" | ","\n"));
        var display=stack.getTagElement("display");
        if(display!=null){
            var lore=display.getList("Lore",8);
            for(int i=0;i<Math.min(32,lore.size());i++){
                try{
                    var line=Component.Serializer.fromJson(lore.getString(i));
                    if(line!=null)result.append('\n').append(line.getString());
                }catch(com.google.gson.JsonParseException ignored){}
            }
        }
        return result.toString();
    }

    private void sync(){
        if(revision==menu.getStateId() && !rows.isEmpty())return;
        revision=menu.getStateId();
        WorkPage next=initial;
        if(initial==WorkPage.DIALOGUE){
            for(int s=0;s<27;s++){
                var tag=item(s).getTag();
                if(tag==null)continue;
                var value=WorkPage.read(tag.getString(WorkPage.TAG));
                if(value!=null){next=value;break;}
            }
        }
        boolean changed=page!=next;
        page=next;
        box=WorkLayout.of(width,height,page.resident());
        rows.clear();
        chosen="";
        if(page==WorkPage.MANAGEMENT && !item(14).isEmpty())rows.add(14);
        for(int s=0;s<27;s++){
            var stack=item(s);
            if(stack.isEmpty())continue;
            details[s]=describe(stack);
            labels[s]=WorkLabels.label(page,s,details[s]);
            if(plot(s) && details[s].startsWith("[ВЫБРАН")){
                chosen=switch(page){case FIELDS -> "Поле ";case FOREST -> "Участок ";default -> "Загон ";};
                chosen+=s+1;
                labels[s]="✓ "+chosen;
            }
            if(page.resident() && (s>=1&&s<=5||s==22||s==26))continue;
            if(page==WorkPage.MANAGEMENT && s==14)continue;
            rows.add(s);
        }
        if(changed || !rows.contains(selected)){
            selected=rows.isEmpty()?-1:rows.get(0);
            first=0;
        }
        first=box.scroll(first,0,rows.size());
        focus(selected);
    }

    private boolean plot(int slot){
        return slot>=0 && switch(page){
            case FIELDS,FOREST -> slot<8;
            case RANCH -> slot<4;
            default -> false;
        };
    }

    private void focus(int slot){
        selected=slot;
        armed=false;
        detailScroll=0;
        lines=slot<0?List.of():font.split(Component.literal(details[slot]),box.detailWidth()-5);
    }

    private boolean can(int button){
        if(selected<0 || (plot(selected) && details[selected].startsWith("[ВЫБРАН")) || page.command(selected,button)<0)return false;
        if(chosen.isEmpty() && !plot(selected)){
            if(page==WorkPage.FIELDS && selected!=17 && selected!=19 && selected!=26)return false;
            if((page==WorkPage.RANCH||page==WorkPage.FOREST)&&selected!=18&&selected!=26)return false;
        }
        if(page==WorkPage.MANAGEMENT){
            if(selected==11 && !details[selected].contains("изменить пол"))return false;
            if(selected==14 && !details[selected].contains("Карточка жителя"))return false;
            if(selected==19 && item(selected).is(net.minecraft.world.item.Items.BARRIER))return false;
        }
        return page!=WorkPage.PRODUCTION || selected!=19 || details[19].contains("Настройка рядом");
    }

    private void send(int slot,int button){
        int action=page.command(slot,button);
        if(action<0 || item(slot).isEmpty() || minecraft.gameMode==null || minecraft.player.containerMenu!=menu)return;
        if(page.confirm(slot,button)&&!armed){armed=true;return;}
        armed=false;
        minecraft.gameMode.handleInventoryButtonClick(menu.containerId,action);
    }

    private String fit(String text,int max){
        return font.width(text)<=max?text:font.plainSubstrByWidth(text,Math.max(1,max-font.width("…")))+"…";
    }

    private void center(GuiGraphics g,String text,int x,int y,int w,int color){
        String visible=fit(text,w-6);
        g.drawString(font,visible,x+(w-font.width(visible))/2,y,color,false);
    }

    private boolean inside(double x,double y,int left,int top,int w,int h){
        return x>=left&&x<left+w&&y>=top&&y<top+h;
    }

    private void button(GuiGraphics g,int mx,int my,int x,int y,int w,String text,boolean active){
        boolean over=inside(mx,my,x,y,w,WorkLayout.BUTTON);
        g.fill(x,y,x+w,y+WorkLayout.BUTTON,active?GOLD:0xFF765839);
        g.fill(x+1,y+1,x+w-1,y+WorkLayout.BUTTON-1,over?0xFF447763:active?GREEN:0xFF473728);
        center(g,text,x,y+5,w,CREAM);
    }

    private void bar(GuiGraphics g,int x,int y,int h,int total,int visible,int offset){
        if(total<=visible)return;
        int thumb=Math.max(6,h*visible/total);
        int start=y+(h-thumb)*offset/(total-visible);
        g.fill(x,y,x+2,y+h,0x5572522D);
        g.fill(x,start,x+2,start+thumb,0xFF987036);
    }

    @Override public void render(GuiGraphics g,int mx,int my,float partialTick){
        sync();
        renderBackground(g);
        var b=box;
        int x=b.x(),y=b.y(),r=b.right(),d=b.divider(),bottom=b.bottom();
        g.fill(x-2,y-2,r+2,bottom+2,0xAA100D09);
        g.fill(x,y,r,bottom,GOLD);
        g.fill(x+1,y+1,r-1,bottom-1,0xFF392A20);
        g.fillGradient(x+3,y+3,r-3,y+25,GREEN,0xFF163930);
        String caption=page.title+(chosen.isEmpty()?"":"   /   "+chosen);
        g.drawString(font,fit("◆  "+caption,b.width()-(page.resident()?138:44)),x+10,y+10,CREAM,false);
        button(g,mx,my,r-27,y+4,22,"×",false);
        if(page.resident()){
            for(int i=0;i<5;i++)button(g,mx,my,b.tabX(i),y+28,b.tabX(i+1)-b.tabX(i)-2,TABS[i],
                    page.ordinal()==WorkPage.LIFE.ordinal()+i);
            button(g,mx,my,r-124,y+4,53,"Назад",false);
            button(g,mx,my,r-69,y+4,39,"↻",false);
        }
        g.fillGradient(d+1,b.top()-2,r-5,bottom-5,0xFFF6E5BC,0xFFDDC396);
        if(selected<0){
            center(g,"Загрузка…",d,b.top()+12,r-d,INK);
            return;
        }
        for(int i=0;i<b.rows() && first+i<rows.size();i++){
            int slot=rows.get(first+i),top=b.top()+i*WorkLayout.ROW;
            boolean pick=selected==slot,hover=b.rowAt(mx,my)==i;
            g.fill(x+5,top,d-5,top+20,pick?GREEN:hover?0xFF765437:0xFF503B2C);
            if(pick)g.fill(x+5,top,x+7,top+20,GOLD);
            g.renderItem(item(slot),x+10,top+2);
            g.drawString(font,fit(labels[slot],b.left()-39),x+30,top+6,pick?CREAM:0xFFE7D3AB,false);
        }
        bar(g,d-4,b.top(),b.rows()*WorkLayout.ROW,rows.size(),b.rows(),first);
        if(rows.size()>b.rows()){
            button(g,mx,my,x+5,b.actionTop(),24,"▲",false);
            button(g,mx,my,d-29,b.actionTop(),24,"▼",false);
        }
        center(g,(first+1)+"–"+Math.min(rows.size(),first+b.rows())+" / "+rows.size(),x+29,b.actionTop()+5,b.left()-58,GOLD);
        int dx=b.detailX(),dw=b.detailWidth();
        g.renderItem(item(selected),dx,b.top()+3);
        g.drawString(font,fit(labels[selected],dw-21),dx+21,b.top()+7,INK,false);
        g.fill(dx,b.top()+22,dx+dw,b.top()+23,0x887D512B);
        for(int i=0;i<b.lines() && i+detailScroll<lines.size();i++)
            g.drawString(font,lines.get(i+detailScroll),dx,b.detailTop()+11*i,INK,false);
        bar(g,r-10,b.detailTop(),b.lines()*11,lines.size(),b.lines(),detailScroll);
        if(page==WorkPage.LIFE && selected>=9 && selected<=14){
            int value=Math.max(0,Math.min(100,item(selected).getTag()==null?0:item(selected).getTag().getInt("KingdomNeed")));
            int meter=b.actionTop()+4;
            g.fill(dx,meter,dx+dw,meter+8,0xFFAD946B);
            g.fill(dx,meter,dx+dw*value/100,meter+8,value<30?0xFF943624:value<60?0xFFBF7F2F:GREEN);
        }
        if(armed){
            button(g,mx,my,dx,b.actionTop(),dw/2-1,"Подтвердить",true);
            button(g,mx,my,dx+dw/2+1,b.actionTop(),dw/2-1,"Отмена",false);
        }else{
            int w=can(0)&&can(1)?dw/2-1:dw;
            if(can(0))button(g,mx,my,dx,b.actionTop(),w,WorkLabels.action(page,selected,0,details[selected]),true);
            if(can(1))button(g,mx,my,dx+dw-w,b.actionTop(),w,WorkLabels.action(page,selected,1,details[selected]),false);
        }
    }

    @Override public boolean mouseClicked(double mx,double my,int button){
        if(button!=0)return true;
        sync();
        var b=box;
        if(inside(mx,my,b.right()-27,b.y()+4,22,19)){onClose();return true;}
        if(selected<0)return true;
        if(page.resident()){
            if(inside(mx,my,b.right()-124,b.y()+4,53,19)){send(26,0);return true;}
            if(inside(mx,my,b.right()-69,b.y()+4,39,19)){send(22,0);return true;}
            for(int i=0;i<5;i++)if(inside(mx,my,b.tabX(i),b.y()+28,b.tabX(i+1)-b.tabX(i)-2,19)){
                send(i+1,0);return true;
            }
        }
        int row=b.rowAt(mx,my);
        if(row>=0 && first+row<rows.size()){
            focus(rows.get(first+row));
            if(plot(selected))send(selected,0);
            return true;
        }
        if(inside(mx,my,b.x()+5,b.actionTop(),24,19))first=b.scroll(first,-b.rows(),rows.size());
        if(inside(mx,my,b.divider()-29,b.actionTop(),24,19))first=b.scroll(first,b.rows(),rows.size());
        if(inside(mx,my,b.detailX(),b.actionTop(),b.detailWidth(),19)){
            boolean right=mx>=b.detailX()+b.detailWidth()/2;
            if(armed && right)armed=false;
            else if(can(0) && (!right||!can(1)))send(selected,0);
            else if(can(1))send(selected,1);
        }
        return true;
    }

    @Override public boolean mouseScrolled(double x,double y,double delta){
        int step=delta<0?1:-1;
        if(x<box.divider())first=box.scroll(first,step,rows.size());
        else detailScroll=Math.max(0,Math.min(detailScroll+step,lines.size()-box.lines()));
        return true;
    }

    @Override public boolean keyPressed(int key,int scan,int mods){
        sync();
        if(key==GLFW.GLFW_KEY_ESCAPE || minecraft.options.keyInventory.matches(key,scan)){
            if(armed)armed=false;else onClose();
        }else if(key==GLFW.GLFW_KEY_UP || key==GLFW.GLFW_KEY_DOWN){
            int index=rows.indexOf(selected)+(key==GLFW.GLFW_KEY_UP?-1:1);
            if(index>=0&&index<rows.size()){
                focus(rows.get(index));
                first=Math.max(index-box.rows()+1,Math.min(first,index));
            }
        }else if(key==GLFW.GLFW_KEY_ENTER || key==GLFW.GLFW_KEY_KP_ENTER){
            int button=hasShiftDown()?1:0;
            if(can(button))send(selected,button);
        }
        return true;
    }

    @Override public boolean mouseReleased(double x,double y,int button){return true;}
    @Override public boolean mouseDragged(double x,double y,int button,double dx,double dy){return true;}
}
