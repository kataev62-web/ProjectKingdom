package ru.projectkingdom.network;

import java.util.function.Supplier;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraftforge.network.NetworkEvent;
import ru.projectkingdom.npc.KingdomBankData;
import ru.projectkingdom.npc.KingdomCivicsData;
import ru.projectkingdom.npc.KingdomLandReservations;

/**
 * A request from the city map to reserve a plot or to take a lease on it.
 *
 * <p>The client has no authority over land: the server checks the plot, the offer and the
 * rights of the player. A lease is paid at the city bank with real coins, so the request
 * from the map is only confirmed when the player stands at a bank counter.
 */
public final class LandLeaseRequestPacket {
    private final String dimension;
    private final int x, z;
    private final boolean reserve;

    public LandLeaseRequestPacket(String dimension, int x, int z, boolean reserve) {
        this.dimension = dimension == null ? "" : dimension;
        this.x = x;
        this.z = z;
        this.reserve = reserve;
    }

    public static void encode(LandLeaseRequestPacket p, FriendlyByteBuf buf) {
        buf.writeUtf(p.dimension, 64);
        buf.writeVarInt(p.x);
        buf.writeVarInt(p.z);
        buf.writeBoolean(p.reserve);
    }

    public static LandLeaseRequestPacket decode(FriendlyByteBuf buf) {
        return new LandLeaseRequestPacket(buf.readUtf(64), buf.readVarInt(), buf.readVarInt(), buf.readBoolean());
    }

    public static void handle(LandLeaseRequestPacket p, Supplier<NetworkEvent.Context> supplier) {
        var ctx = supplier.get();
        ctx.enqueueWork(() -> {
            var player = ctx.getSender();
            if (player == null || player.getServer() == null) return;
            var civics = KingdomCivicsData.get(player.getServer());
            if (civics.plot(p.dimension, p.x, p.z) == null) {
                player.sendSystemMessage(Component.literal("[Земля] Участок не принадлежит городу."));
                return;
            }
            if (p.reserve) {
                boolean ok = KingdomLandReservations.get(player.getServer())
                        .reserve(player, p.dimension, p.x, p.z);
                player.sendSystemMessage(Component.literal(ok
                        ? "[Земля] Участок зарезервирован за вами. Оплата брони — в ратуше города."
                        : "[Земля] Зарезервировать этот участок нельзя: он уже предложен к продаже или занят."));
                return;
            }
            var bank = KingdomBankData.get(player.getServer());
            if (!bank.atBranch(player)) {
                player.sendSystemMessage(Component.literal("[Земля] Оплата аренды проходит через городской банк. "
                        + "Подойдите к банку своего города с монетами."));
                return;
            }
            if (bank.payLeaseCash(player, p.dimension, p.x, p.z, false))
                player.sendSystemMessage(Component.literal("[Земля] Аренда оплачена, права на участок получены."));
            else
                player.sendSystemMessage(Component.literal("[Земля] Оплата не прошла: проверьте сумму, место в кошельке "
                        + "и наличие предложения аренды."));
        });
        ctx.setPacketHandled(true);
    }
}
