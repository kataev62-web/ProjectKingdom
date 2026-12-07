package ru.projectkingdom.network;

import java.util.UUID;
import java.util.function.Supplier;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.npc.Villager;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import ru.projectkingdom.npc.KingdomLivingWorldService;
import ru.projectkingdom.npc.KingdomMcaAdapter;
import ru.projectkingdom.npc.KingdomNpcData;
import ru.projectkingdom.npc.KingdomEnterpriseData;
import ru.projectkingdom.npc.NpcIdentity;

/** Company/rate are proposals; only the authoritative hire service can establish a contract. */
public record KingdomMcaHireResidentPacket(UUID residentId, UUID enterpriseId, long dailyCopper) {
    public static void encode(KingdomMcaHireResidentPacket p,FriendlyByteBuf b) {
        b.writeUUID(p.residentId()); b.writeUUID(p.enterpriseId()); b.writeLong(p.dailyCopper());
    }
    public static KingdomMcaHireResidentPacket decode(FriendlyByteBuf b) {
        return new KingdomMcaHireResidentPacket(b.readUUID(),b.readUUID(),b.readLong());
    }
    public static void handle(KingdomMcaHireResidentPacket p,Supplier<NetworkEvent.Context> supplier) {
        var ctx=supplier.get();
        if(ctx.getDirection()==NetworkDirection.PLAY_TO_SERVER) ctx.enqueueWork(() -> {
            var player=ctx.getSender(); if(player==null)return;
            if(!(player.serverLevel().getEntity(p.residentId()) instanceof Villager resident)
                    || !KingdomMcaAdapter.isResident(resident) || !resident.isAlive() || resident.isBaby()
                    || resident.distanceToSqr(player)>64 || !player.hasLineOfSight(resident)) {
                player.sendSystemMessage(Component.literal("[Королевство] Житель недоступен: подойдите ближе к взрослому жителю.")); return;
            }
            var worker=KingdomNpcData.get(player.getServer()).all().stream()
                .filter(w->w.entityId.equals(p.residentId())).findFirst().orElse(null);
            var firm=KingdomEnterpriseData.get(player.getServer()).find(p.enterpriseId());
            if(firm==null || !player.getUUID().equals(firm.owner()) || worker==null
                    || !NpcIdentity.canHire(worker.ageYears) || worker.employer!=null
                    || KingdomLivingWorldService.workplaces(player.getServer(),player.getUUID()).stream()
                        .noneMatch(w->w.id().equals(p.enterpriseId()))) {
                player.sendSystemMessage(Component.literal("[Королевство] Наём недоступен: проверьте возраст, договор и предприятие.")); return;
            }
            var result=KingdomLivingWorldService.hireHourly(player.getServer(),player.getUUID(),p.enterpriseId(),p.residentId(),p.dailyCopper());
            player.sendSystemMessage(Component.literal(result.accepted()
                ? "[Королевство] Договор заключён: "+p.dailyCopper()+" медных монет за отработанный час."
                : "[Королевство] Наём отклонён: проверьте доступность предприятия, свободное место и ставку от 1 до 416 монет в час."));
            if(result.accepted()) ru.projectkingdom.npc.compat.KingdomMcaEmployment.synchronize(resident,worker);
        });
        ctx.setPacketHandled(true);
    }
}
