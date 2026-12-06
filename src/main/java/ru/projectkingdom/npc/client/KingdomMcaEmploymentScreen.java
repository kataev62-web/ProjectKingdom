package ru.projectkingdom.npc.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import ru.projectkingdom.network.KingdomMcaEmploymentChoicesPacket;
import ru.projectkingdom.network.KingdomMcaHireResidentPacket;
import ru.projectkingdom.network.KingdomNetwork;

/** A company choice and an explicit daily contract confirmation, without inventory access. */
public final class KingdomMcaEmploymentScreen extends Screen {
    private final KingdomMcaEmploymentChoicesPacket data;
    private int first, selected=-1;
    private boolean confirmation;
    private String rate="2";
    private EditBox rateBox;
    private Button submit;
    public KingdomMcaEmploymentScreen(KingdomMcaEmploymentChoicesPacket data) {
        super(Component.literal("Наём: "+data.name())); this.data=data;
    }
    private int visibleRows() { return Math.max(1,Math.min(6,(height-155)/24)); }
    @Override protected void init() {
        int left=width/2-150;
        if(!confirmation) {
            for(int row=0;row<visibleRows() && first+row<data.choices().size();row++) {
                int index=first+row; var choice=data.choices().get(index);
                addRenderableWidget(Button.builder(Component.literal((selected==index?"✓ ":"")
                    +choice.name()+" — "+jobName(choice.job())), b->{selected=index; rebuild();})
                    .bounds(left,45+row*24,300,20).build());
            }
        }
        int y=confirmation?95:50+visibleRows()*24;
        rateBox=new EditBox(font,left+190,y,110,20,Component.literal("Медных монет в час"));
        rateBox.setMaxLength(5); rateBox.setFilter(s->s.matches("[0-9]*"));rateBox.setValue(rate);
        rateBox.setResponder(s->{rate=s;if(submit!=null)submit.active=validRate()&&selected>=0;});
        addRenderableWidget(rateBox);
        submit=addRenderableWidget(Button.builder(Component.literal(confirmation?"Подтвердить договор":"Продолжить"),b->{
            if(selected<0 || !validRate())return;
            if(!confirmation){confirmation=true;rebuild();return;}
            var choice=data.choices().get(selected);
            KingdomNetwork.CHANNEL.sendToServer(new KingdomMcaHireResidentPacket(data.residentId(),choice.enterpriseId(),Long.parseLong(rate)));
            onClose();
        }).bounds(left,y+32,190,20).build());
        submit.active=validRate()&&selected>=0;
        addRenderableWidget(Button.builder(Component.literal(confirmation?"Назад":"Закрыть"),b->{
            if(confirmation){confirmation=false;rebuild();}else onClose();
        }).bounds(left+200,y+32,100,20).build());
    }
    private boolean validRate(){try {long value=Long.parseLong(rate);return value>=1&&value<=416;}catch(NumberFormatException e){return false;}}
    private void rebuild(){clearWidgets();init();}
    @Override public boolean mouseScrolled(double x,double y,double delta) {
        if(!confirmation && data.choices().size()>visibleRows()) {
            first=Math.max(0,Math.min(data.choices().size()-visibleRows(),first+(delta<0?1:-1)));rebuild();return true;
        }
        return super.mouseScrolled(x,y,delta);
    }
    @Override public void render(GuiGraphics graphics,int mouseX,int mouseY,float partialTick) {
        renderBackground(graphics);
        graphics.drawCenteredString(font,title,width/2,15,0xFFFFFF);
        int left=width/2-150;
        if(confirmation && selected>=0) {
            var choice=data.choices().get(selected);
            graphics.drawString(font,font.plainSubstrByWidth(choice.name()+" — "+jobName(choice.job()),300),left,48,0xFFFFFF);
            graphics.drawString(font,"Ставка: "+rate+" медных монет за час",left,67,0xFFFFAA);
        } else if(data.choices().isEmpty()) {
            graphics.drawString(font,"Нет доступных активных предприятий.",left,47,0xFFFFAA);
        }
        int y=confirmation?95:50+visibleRows()*24;
        graphics.drawString(font,"Медных монет / час:",left,y+6,0xFFFFFF);
        graphics.drawString(font,"Ставка 1–416. Оплата за отработанные часы.",left,y+60,0xAAAAAA);
        if(!confirmation && data.choices().size()>visibleRows())
            graphics.drawString(font,"Прокрутите список колёсиком мыши.",left,32,0xAAAAAA);
        super.render(graphics,mouseX,mouseY,partialTick);
    }
    private static String jobName(String job) {return switch(job){
        case "farmer"->"Фермер";case "miner"->"Шахтёр";case "lumberjack"->"Лесоруб";
        case "smith"->"Кузнец";case "baker"->"Пекарь";case "potter"->"Гончар";
        case "weaver"->"Ткач";case "tanner"->"Кожевник";case "builder"->"Строитель";
        case "courier"->"Курьер";default->job;
    };}
    @Override public boolean isPauseScreen(){return false;}
}
