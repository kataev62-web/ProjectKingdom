package ru.projectkingdom.state;

import java.util.*;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import ru.projectkingdom.network.KingdomNetwork;
import static ru.projectkingdom.state.KingdomStatePanel.*;
import static ru.projectkingdom.state.KingdomStatePanelPacket.Kind;

public final class KingdomStateScreen extends AbstractContainerScreen<KingdomStateMenu> {
    private EditBox input;
    private int action,option;
    private Button actionButton,optionButton;
    private List<Action> actions;
    public KingdomStateScreen(KingdomStateMenu menu,Inventory inv,Component title){super(menu,inv,title);imageWidth=300;imageHeight=248;inventoryLabelY=500;}
    @Override protected void init(){
        super.init();
        actions=Arrays.stream(Action.values()).filter(a->a.tab==menu.tab).toList();
        action=Math.max(0,Math.min(actions.size()-1,menu.action));option=Math.max(0,Math.min(actions.get(action).options().size()-1,menu.option));
        for(int i=0;i<Tab.values().length;i++){Tab t=Tab.values()[i];Button b=btn(t.title,6+(i%3)*96,18+(i/3)*20,94,18,()->send(Kind.TAB,t,0,-1));b.active=t!=menu.tab;}
        for(int i=0;i<menu.rows.size();i++){
            final int row=i;var r=menu.rows.get(i);
            btn(font.plainSubstrByWidth(r.title(),204),6,62+i*18,211,17,()->send(Kind.PRIMARY,menu.tab,menu.page,row));
            btn("Цель 2",220,62+i*18,73,17,()->send(Kind.SECONDARY,menu.tab,menu.page,row));
        }
        btn("◀",7,135,29,17,()->send(Kind.PAGE,menu.tab,menu.page-1,-1)).active=menu.page>0;
        btn("▶",39,135,29,17,()->send(Kind.PAGE,menu.tab,menu.page+1,-1)).active=menu.page+1<menu.pages;
        btn("Сбросить выбор",176,135,117,17,()->send(Kind.CLEAR,menu.tab,menu.page,-1));
        actionButton=btn("",7,156,286,18,()->{action=(action+1)%actions.size();option=0;labels();});
        input=new EditBox(font,leftPos+7,topPos+197,183,18,Component.literal("Значение / название / сумма"));
        input.setMaxLength(128);input.setValue(menu.input);input.setHint(Component.literal("Значение / сумма / название"));addRenderableWidget(input);
        optionButton=btn("",7,176,286,18,()->{option=(option+1)%actions.get(action).options().size();labels();});
        btn("Выполнить",195,197,98,18,()->send(Kind.APPLY,menu.tab,menu.page,-1));labels();
    }
    private Button btn(String label,int x,int y,int w,int h,Runnable run){return addRenderableWidget(Button.builder(Component.literal(label),b->run.run()).bounds(leftPos+x,topPos+y,w,h).build());}
    private void labels(){actionButton.setMessage(Component.literal(font.plainSubstrByWidth("Действие: "+actions.get(action).title,280)));optionButton.setMessage(Component.literal("Выбор: "+actions.get(action).options().get(option)));}
    private void send(Kind kind,Tab tab,int page,int row){KingdomNetwork.CHANNEL.sendToServer(new KingdomStatePanelPacket(menu.containerId,kind,tab,page,row,action,option,input==null?"":input.getValue()));}
    @Override protected void renderBg(GuiGraphics g,float tick,int mx,int my){
        g.fill(leftPos,topPos,leftPos+imageWidth,topPos+248,0xFF29251E);
        g.fill(leftPos+3,topPos+3,leftPos+imageWidth-3,topPos+245,0xFF443A2D);
    }
    @Override protected void renderLabels(GuiGraphics g,int x,int y){
        g.drawString(font,font.plainSubstrByWidth("Государство: "+menu.stateName,286),7,6,0xFFE9CD86,false);
        g.drawString(font,(menu.page+1)+" / "+menu.pages,77,140,0xFFFFFFFF,false);
        g.drawString(font,font.plainSubstrByWidth("1: "+menu.primaryName+" | 2: "+menu.secondaryName,286),7,219,0xFFE9CD86,false);
        g.drawString(font,font.plainSubstrByWidth(menu.notice,286),7,231,0xFFFFFFFF,false);
    }
    @Override public void render(GuiGraphics g,int x,int y,float tick){
        renderBackground(g);super.render(g,x,y,tick);
        for(int i=0;i<menu.rows.size();i++)if(x>=leftPos+6&&x<leftPos+217&&y>=topPos+62+i*18&&y<topPos+79+i*18){
            var row=menu.rows.get(i);g.renderComponentTooltip(font,List.of(Component.literal(row.title()),Component.literal(row.detail())),x,y);break;
        }
    }
    @Override public boolean keyPressed(int key,int scan,int modifiers){if(input!=null&&input.isFocused()&&key!=256)return input.keyPressed(key,scan,modifiers)||input.isFocused();return super.keyPressed(key,scan,modifiers);}
}
