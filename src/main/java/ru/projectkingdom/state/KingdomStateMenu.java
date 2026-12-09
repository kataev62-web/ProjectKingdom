package ru.projectkingdom.state;

import java.util.*;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.network.NetworkHooks;
import ru.projectkingdom.core.KingdomBookRegistry;
import static ru.projectkingdom.state.KingdomStatePanel.*;

public final class KingdomStateMenu extends AbstractContainerMenu {
    public static final int PAGE_SIZE=4;
    public final Tab tab;
    public final int page,pages;
    public final UUID primary,secondary;
    public final String primaryName,secondaryName,notice,stateName,input;
    public final int action,option;
    public final List<Row> rows;
    public KingdomStateMenu(int id,Inventory inv,FriendlyByteBuf buf){
        this(id,buf.readEnum(Tab.class),buf.readInt(),buf.readInt(),readId(buf),readId(buf),buf.readUtf(128),buf.readUtf(128),buf.readUtf(256),buf.readUtf(128),buf.readUtf(128),buf.readInt(),buf.readInt(),readRows(buf));
    }
    private KingdomStateMenu(int id,Tab tab,int page,int pages,UUID primary,UUID secondary,String primaryName,String secondaryName,String notice,String stateName,String input,int action,int option,List<Row> rows){
        super(KingdomBookRegistry.STATE_MENU.get(),id);
        this.tab=tab;this.page=page;this.pages=pages;this.primary=primary;this.secondary=secondary;
        this.primaryName=primaryName;this.secondaryName=secondaryName;this.notice=notice;this.stateName=stateName;this.input=input;this.action=action;this.option=option;this.rows=List.copyOf(rows);
    }
    public static UUID readId(FriendlyByteBuf b){return b.readBoolean()?b.readUUID():null;}
    public static void writeId(FriendlyByteBuf b,UUID id){b.writeBoolean(id!=null);if(id!=null)b.writeUUID(id);}
    private static List<Row> readRows(FriendlyByteBuf b){
        int size=b.readVarInt();if(size<0||size>PAGE_SIZE)throw new IllegalArgumentException("rows");
        List<Row> list=new ArrayList<>();for(int i=0;i<size;i++)list.add(new Row(b.readUUID(),b.readUtf(128),b.readUtf(256)));return list;
    }
    private static String limit(String v,int n){return v.length()>n?v.substring(0,n):v;}
    public static void open(ServerPlayer p){open(p,Tab.GOVERNMENT,0,null,null,"","", "", "",0,0);}
    static void open(ServerPlayer p,Tab tab,int wanted,UUID primary,UUID secondary,String primaryName,String secondaryName,String notice,String input,int action,int option){
        var state=stateOf(p);var all=rows(p,tab,state);int pages=Math.max(1,(all.size()+PAGE_SIZE-1)/PAGE_SIZE);int page=Math.max(0,Math.min(pages-1,wanted));
        var batch=List.copyOf(all.subList(page*PAGE_SIZE,Math.min(all.size(),(page+1)*PAGE_SIZE)));
        String name=stateName(KingdomStateData.get(p.getServer()),state);
        NetworkHooks.openScreen(p,new MenuProvider(){
            @Override public Component getDisplayName(){return Component.literal("Государство Kingdom");}
            @Override public AbstractContainerMenu createMenu(int id,Inventory inv,Player player){
                return new KingdomStateMenu(id,tab,page,pages,primary,secondary,primaryName,secondaryName,notice,name,input,action,option,batch);
            }
        },b->{
            b.writeEnum(tab);b.writeInt(page);b.writeInt(pages);writeId(b,primary);writeId(b,secondary);
            b.writeUtf(limit(primaryName,128),128);b.writeUtf(limit(secondaryName,128),128);b.writeUtf(limit(notice,256),256);b.writeUtf(limit(name,128),128);b.writeUtf(limit(input,128),128);
            b.writeInt(action);b.writeInt(option);b.writeVarInt(batch.size());
            for(var row:batch){b.writeUUID(row.id());b.writeUtf(limit(row.title(),128),128);b.writeUtf(limit(row.detail(),256),256);}
        });
    }
    @Override public ItemStack quickMoveStack(Player p,int index){return ItemStack.EMPTY;}
    @Override public boolean stillValid(Player p){return true;}
}
