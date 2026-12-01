package ru.projectkingdom.network;

import java.util.UUID;
import java.util.function.Supplier;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraftforge.network.NetworkEvent;
import ru.projectkingdom.npc.KingdomBankData;
import ru.projectkingdom.npc.KingdomCivicsData;
import ru.projectkingdom.npc.KingdomLandReservations;

/**
 * A land action requested from the single graphical atlas.
 *
 * <p>The client sends only the intent and the chunk; the server resolves the
 * dimension, the plot and every right again. Money is never moved by the
 * client: a lease is paid at a real bank counter and the rent of a city plot
 * becomes city revenue.
 */
public record AtlasLandActionPacket(int action,int x,int z,long price) {
    public static final int OFFER_LEASE=1,ACCEPT_LEASE=2,RESERVE=3,RENEW_LEASE=4,LEASE=5;
    private static final long LEASE_DURATION=7L*24*60*60*1000;

    public static void encode(AtlasLandActionPacket packet,FriendlyByteBuf buffer){
        buffer.writeVarInt(packet.action);
        buffer.writeInt(packet.x());
        buffer.writeInt(packet.z());
        buffer.writeLong(packet.price());
    }
    public static AtlasLandActionPacket decode(FriendlyByteBuf buffer){
        return new AtlasLandActionPacket(buffer.readVarInt(),buffer.readInt(),buffer.readInt(),buffer.readLong());
    }
    public static void handle(AtlasLandActionPacket packet,Supplier<NetworkEvent.Context> supplier){
        NetworkEvent.Context context=supplier.get();
        context.enqueueWork(()->{
            var player=context.getSender();
            if(player==null||player.getServer()==null)return;
            if(packet.x()<-3000000||packet.x()>3000000||packet.z()<-3000000||packet.z()>3000000)return;
            String dimension=player.serverLevel().dimension().location().toString();
            var civics=KingdomCivicsData.get(player.getServer());
            var plot=civics.plot(dimension,packet.x(),packet.z());
            switch(packet.action()){
                case OFFER_LEASE->{
                    if(packet.price()<1||packet.price()>1_000_000)return;
                    if(!player.getUUID().equals(civics.plotOwner(dimension,packet.x(),packet.z()))){
                        player.sendSystemMessage(Component.literal("[Земля] Выставлять участок в аренду может только его владелец."));
                        return;
                    }
                    boolean ok=civics.offerLease(player.getUUID(),dimension,packet.x(),packet.z(),
                            packet.price(),LEASE_DURATION);
                    player.sendSystemMessage(Component.literal(ok
                            ?"[Земля] Аренда объявлена за "+packet.price()+" медных."
                            :"[Земля] Участок занят или вы не владеете им."));
                }
                case LEASE->{
                    if(plot==null){
                        player.sendSystemMessage(Component.literal("[Земля] Участок не принадлежит городу."));return;
                    }
                    var offer=civics.leaseOffer(dimension,packet.x(),packet.z());
                    var contract=civics.leaseContract(dimension,packet.x(),packet.z());
                    boolean owner=player.getUUID().equals(civics.plotOwner(dimension,packet.x(),packet.z()));
                    if(contract!=null&&player.getUUID().equals(contract.tenant())){
                        renewLease(player,dimension,packet.x(),packet.z(),plot.town());
                        return;
                    }
                    if(offer!=null&&!owner){
                        acceptLease(player,dimension,packet.x(),packet.z(),plot.town());
                        return;
                    }
                    if(!owner){
                        player.sendSystemMessage(Component.literal("[Земля] Вы не владелец и не арендатор этого участка."));
                        return;
                    }
                    if(packet.price()<1||packet.price()>1_000_000)return;
                    boolean ok=civics.offerLease(player.getUUID(),dimension,packet.x(),packet.z(),
                            packet.price(),LEASE_DURATION);
                    player.sendSystemMessage(Component.literal(ok
                            ?"[Земля] Аренда объявлена за "+packet.price()+" медных."
                            :"[Земля] Участок занят или вы не владеете им."));
                }
                case ACCEPT_LEASE,RENEW_LEASE->{
                    if(plot==null){
                        player.sendSystemMessage(Component.literal("[Земля] Участок не принадлежит городу."));return;
                    }
                    if(packet.action()==RENEW_LEASE)renewLease(player,dimension,packet.x(),packet.z(),plot.town());
                    else acceptLease(player,dimension,packet.x(),packet.z(),plot.town());
                }
                case RESERVE->{
                    if(plot==null){
                        player.sendSystemMessage(Component.literal("[Земля] Участок не принадлежит городу."));return;
                    }
                    boolean ok=KingdomLandReservations.get(player.getServer()).reserve(player,dimension,packet.x(),packet.z());
                    player.sendSystemMessage(Component.literal(ok
                            ?"[Земля] Участок забронирован. Оплата — в ратуше города-владельца."
                            :"[Земля] Участок не выставлен на продажу или уже забронирован."));
                }
                default->{}
            }
        });
        context.setPacketHandled(true);
    }
    /** Pays a lease offer at a real bank counter of the city that owns the plot. */
    private static void acceptLease(net.minecraft.server.level.ServerPlayer player,String dimension,
                                    int x,int z,UUID townId){
        var bank=KingdomBankData.get(player.getServer());
        if(!bank.atBranch(player)||!townId.equals(bank.bankTown(player))){
            player.sendSystemMessage(Component.literal("[Банк] Оплата аренды проходит в банке города-владельца участка."));
            return;
        }
        boolean ok=bank.payLeaseCash(player,dimension,x,z,false);
        player.sendSystemMessage(Component.literal(ok
                ?"[Банк] Аренда оплачена. Сумма поступила в городскую казну."
                :"[Банк] Оплата не прошла: проверьте сумму, кошелёк и наличие предложения аренды."));
    }
    /** Renews an own lease at a real bank counter of the city that owns the plot. */
    private static void renewLease(net.minecraft.server.level.ServerPlayer player,String dimension,
                                   int x,int z,UUID townId){
        var bank=KingdomBankData.get(player.getServer());
        if(!bank.atBranch(player)||!townId.equals(bank.bankTown(player))){
            player.sendSystemMessage(Component.literal("[Банк] Продление аренды проходит в банке города-владельца участка."));
            return;
        }
        boolean ok=bank.payLeaseCash(player,dimension,x,z,true);
        player.sendSystemMessage(Component.literal(ok
                ?"[Банк] Аренда продлена. Сумма поступила в городскую казну."
                :"[Банк] Оплата не прошла: проверьте сумму, кошелёк и срок договора."));
    }
}
