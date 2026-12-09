package ru.projectkingdom.network;

import java.util.UUID;
import java.util.function.Supplier;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.npc.Villager;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.PacketDistributor;
import ru.projectkingdom.npc.KingdomMcaAdapter;
import ru.projectkingdom.npc.KingdomNpcData;
import ru.projectkingdom.npc.KingdomNpcMod;
import ru.projectkingdom.npc.KingdomLivingWorldService;
import ru.projectkingdom.npc.KingdomEnterpriseData;
import ru.projectkingdom.npc.NpcIdentity;

/** Native MCA screen entry; UUID is only a request, never authority or inventory access. */
public record OpenKingdomMcaManagementPacket(UUID residentId) {
    public static void encode(OpenKingdomMcaManagementPacket p, FriendlyByteBuf b) { b.writeUUID(p.residentId()); }
    public static OpenKingdomMcaManagementPacket decode(FriendlyByteBuf b) { return new OpenKingdomMcaManagementPacket(b.readUUID()); }
    public static void handle(OpenKingdomMcaManagementPacket p, Supplier<NetworkEvent.Context> supplier) {
        var ctx = supplier.get();
        if (ctx.getDirection() == NetworkDirection.PLAY_TO_SERVER) ctx.enqueueWork(() -> {
            var player = ctx.getSender();
            if (player == null) return;
            open(player, p.residentId());
        });
        ctx.setPacketHandled(true);
    }

    /**
     * Opens the management of a resident: the hiring of an idle resident, the
     * menu of the owner of a hired one. The same entry serves the button of
     * the screen of MCA and the button «Работа» of MCA.
     */
    public static void open(ServerPlayer player, UUID residentId) {
        if (player == null || residentId == null) return;
        if (!(player.serverLevel().getEntity(residentId) instanceof Villager resident)
                || !KingdomMcaAdapter.isResident(resident) || !resident.isAlive()
                || resident.distanceToSqr(player) > 64 || !player.hasLineOfSight(resident)) {
            player.sendSystemMessage(Component.literal("[Королевство] Житель недоступен: подойдите ближе.")); return;
        }
        var worker=KingdomNpcData.get(player.getServer()).all().stream()
            .filter(w->w.entityId.equals(residentId)).findFirst().orElse(null);
        if(worker!=null && worker.employer!=null) {
            if(player.getUUID().equals(worker.employer)) KingdomNpcMod.openNpcManagement(player,worker.id);
            else player.sendSystemMessage(Component.literal("[Королевство] Житель уже нанят другим работодателем."));
            return;
        }
        if(resident.isBaby() || worker!=null && !NpcIdentity.canHire(worker.ageYears)) {
            player.sendSystemMessage(Component.literal("[Королевство] Нанимать можно только взрослых жителей.")); return;
        }
        if(worker==null) worker=KingdomNpcMod.enrollResident(player,resident);
        if(worker==null)return;
        if(!NpcIdentity.canHire(worker.ageYears)) {
            player.sendSystemMessage(Component.literal("[Королевство] Нанимать можно только взрослых жителей.")); return;
        }
        var firms=KingdomEnterpriseData.get(player.getServer());
        var choices=KingdomLivingWorldService.workplaces(player.getServer(),player.getUUID()).stream()
            .filter(w->{var firm=firms.find(w.id());return firm!=null&&player.getUUID().equals(firm.owner());})
            .limit(128).map(w->new KingdomMcaEmploymentChoicesPacket.Choice(w.id(),bounded(w.name()),w.profession())).toList();
        KingdomNetwork.CHANNEL.send(PacketDistributor.PLAYER.with(()->player),
            new KingdomMcaEmploymentChoicesPacket(resident.getUUID(),bounded(worker.name),choices));
    }
    private static String bounded(String value){return value.length()>128?value.substring(0,128):value;}
}
