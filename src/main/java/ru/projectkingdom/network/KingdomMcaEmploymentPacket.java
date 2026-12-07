package ru.projectkingdom.network;

import java.util.UUID;
import java.util.function.Supplier;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import ru.projectkingdom.npc.compat.KingdomMcaEmployment;

/** Presentation state only; the server always checks the real worker contract. */
public record KingdomMcaEmploymentPacket(UUID residentId, boolean employed) {
    public static void encode(KingdomMcaEmploymentPacket p, FriendlyByteBuf b) { b.writeUUID(p.residentId()); b.writeBoolean(p.employed()); }
    public static KingdomMcaEmploymentPacket decode(FriendlyByteBuf b) { return new KingdomMcaEmploymentPacket(b.readUUID(), b.readBoolean()); }
    public static void handle(KingdomMcaEmploymentPacket p, Supplier<NetworkEvent.Context> supplier) {
        var ctx = supplier.get();
        if (ctx.getDirection() == NetworkDirection.PLAY_TO_CLIENT) ctx.enqueueWork(() ->
                DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> {
                    var level = net.minecraft.client.Minecraft.getInstance().level;
                    if (level == null) return;
                    for (var entity : level.entitiesForRendering()) {
                        if (entity instanceof net.minecraft.world.entity.npc.Villager resident
                                && resident.getUUID().equals(p.residentId())) {
                            KingdomMcaEmployment.applyClient(resident, p.employed());
                            return;
                        }
                    }
                }));
        ctx.setPacketHandled(true);
    }
}
