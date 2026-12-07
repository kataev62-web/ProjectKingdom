package ru.projectkingdom.state;

import java.util.UUID;
import java.util.function.Supplier;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.NetworkEvent;
import ru.projectkingdom.core.KingdomBookMenu;
import static ru.projectkingdom.state.KingdomStatePanel.*;

/** All mutations use an active menu and server-side live authority; row IDs are not permission tokens. */
public record KingdomStatePanelPacket(int id,Kind kind,Tab tab,int page,int row,int action,int option,String text) {
    public enum Kind { OPEN, TAB, PAGE, PRIMARY, SECONDARY, CLEAR, APPLY }
    public static void encode(KingdomStatePanelPacket p,FriendlyByteBuf b){
        b.writeInt(p.id);b.writeEnum(p.kind);b.writeEnum(p.tab);b.writeInt(p.page);b.writeInt(p.row);b.writeInt(p.action);b.writeInt(p.option);b.writeUtf(p.text,128);
    }
    public static KingdomStatePanelPacket decode(FriendlyByteBuf b){return new KingdomStatePanelPacket(b.readInt(),b.readEnum(Kind.class),b.readEnum(Tab.class),b.readInt(),b.readInt(),b.readInt(),b.readInt(),b.readUtf(128));}
    public static void handle(KingdomStatePanelPacket packet,Supplier<NetworkEvent.Context> supplier){
        var ctx=supplier.get();ctx.enqueueWork(()->{
            var p=ctx.getSender();if(p==null||p.containerMenu.containerId!=packet.id)return;
            if(packet.kind==Kind.OPEN){if(p.containerMenu instanceof KingdomBookMenu)KingdomStateMenu.open(p);return;}
            if(!(p.containerMenu instanceof KingdomStateMenu m))return;
            UUID first=m.primary,second=m.secondary;String firstName=m.primaryName,secondName=m.secondaryName,notice="";
            Tab tab=m.tab;int page=m.page,action=packet.action,option=packet.option;String input=packet.text;
            switch(packet.kind){
                case TAB->{tab=packet.tab;page=0;first=second=null;firstName=secondName=input="";action=option=0;}
                case PAGE->page=packet.page;
                case PRIMARY,SECONDARY->{
                    if(packet.row<0||packet.row>=m.rows.size())return;
                    var row=m.rows.get(packet.row);
                    if(packet.kind==Kind.PRIMARY){first=row.id();firstName=row.title();}else{second=row.id();secondName=row.title();}
                }
                case CLEAR->{first=second=null;firstName=secondName="";}
                case APPLY->{
                    var list=java.util.Arrays.stream(Action.values()).filter(a->a.tab==m.tab).toList();
                    if(action<0||action>=list.size())return;
                    notice=execute(p,m.tab,list.get(action),stateOf(p),first,second,input,option);
                }
                default->{return;}
            }
            KingdomStateMenu.open(p,tab,page,first,second,firstName,secondName,notice,input,action,option);
        });ctx.setPacketHandled(true);
    }
}
