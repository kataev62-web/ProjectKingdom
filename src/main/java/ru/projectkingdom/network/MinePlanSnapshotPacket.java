package ru.projectkingdom.network;

import java.util.*;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;
import ru.projectkingdom.npc.KingdomMineSettings;

/** Bounded server snapshot; progress is saved construction progress, supports are observed blocks. */
public record MinePlanSnapshotPacket(UUID enterprise,int containerId,KingdomMineSettings.Shaft shaft,
        int levels,int depth,List<Route> routes,List<BlockPos> supports,BlockPos survey,String geology,String message) {
    public record Route(KingdomMineSettings.Tunnel tunnel,int completed) {}
    public static void encode(MinePlanSnapshotPacket p,FriendlyByteBuf b){
        b.writeUUID(p.enterprise);b.writeVarInt(p.containerId);b.writeBoolean(p.shaft!=null);
        if(p.shaft!=null){var s=p.shaft;b.writeInt(s.minX());b.writeInt(s.maxX());b.writeInt(s.minZ());b.writeInt(s.maxZ());b.writeInt(s.surfaceY());b.writeUtf(s.dimension(),128);}
        b.writeVarInt(p.levels);b.writeVarInt(p.depth);b.writeVarInt(p.routes.size());
        for(var r:p.routes){var t=r.tunnel;b.writeUUID(t.id());b.writeBlockPos(t.origin());b.writeVarInt(t.floor());b.writeEnum(t.heading());b.writeVarInt(t.width());b.writeVarInt(t.height());b.writeVarInt(t.length());b.writeVarInt(r.completed);}
        b.writeVarInt(p.supports.size());for(var pos:p.supports)b.writeBlockPos(pos);
        b.writeBoolean(p.survey!=null);if(p.survey!=null)b.writeBlockPos(p.survey);
        b.writeUtf(p.geology,512);b.writeUtf(p.message,256);
    }
    public static int boundedCount(int n,int max){if(n<0||n>max)throw new IllegalArgumentException("Invalid mine snapshot size");return n;}
    public static MinePlanSnapshotPacket decode(FriendlyByteBuf b){
        UUID id=b.readUUID();int container=b.readVarInt();
        var shaft=b.readBoolean()?new KingdomMineSettings.Shaft(b.readInt(),b.readInt(),b.readInt(),b.readInt(),b.readInt(),b.readUtf(128)):null;
        int levels=boundedCount(b.readVarInt(),32),depth=boundedCount(b.readVarInt(),161);
        if(levels==0)throw new IllegalArgumentException("Invalid floor count");
        if(shaft!=null&&(shaft.width()<7||shaft.width()>12||shaft.length()<7||shaft.length()>12))throw new IllegalArgumentException("Invalid shaft");
        int count=boundedCount(b.readVarInt(),32);List<Route> routes=new ArrayList<>();
        for(int i=0;i<count;i++){
            var t=new KingdomMineSettings.Tunnel(b.readUUID(),b.readBlockPos(),b.readVarInt(),b.readEnum(KingdomMineSettings.Heading.class),b.readVarInt(),b.readVarInt(),b.readVarInt());
            int progress=boundedCount(b.readVarInt(),64);if(!t.valid())throw new IllegalArgumentException("Invalid route");routes.add(new Route(t,Math.min(progress,t.length())));
        }
        count=boundedCount(b.readVarInt(),1024);List<BlockPos> supports=new ArrayList<>();for(int i=0;i<count;i++)supports.add(b.readBlockPos());
        BlockPos survey=b.readBoolean()?b.readBlockPos():null;
        return new MinePlanSnapshotPacket(id,container,shaft,levels,depth,List.copyOf(routes),List.copyOf(supports),survey,b.readUtf(512),b.readUtf(256));
    }
    public static void handle(MinePlanSnapshotPacket p,Supplier<NetworkEvent.Context> supplier){
        var ctx=supplier.get();
        if(ctx.getDirection()!=net.minecraftforge.network.NetworkDirection.PLAY_TO_CLIENT){ctx.setPacketHandled(true);return;}
        ctx.enqueueWork(()->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,()->()->ru.projectkingdom.enterprise.MinePlanScreen.accept(p)));ctx.setPacketHandled(true);
    }
}
