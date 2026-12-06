package ru.projectkingdom.enterprise;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;
import ru.projectkingdom.npc.*;
import ru.projectkingdom.network.MinePlanSnapshotPacket;
import static org.junit.jupiter.api.Assertions.*;

class MinePlanGeometryTest {
    private KingdomMineSettings.Tunnel route(KingdomMineSettings.Heading heading){return new KingdomMineSettings.Tunnel(UUID.randomUUID(),new BlockPos(-20,30,-40),0,heading,3,3,32);}
    @Test void snapsMouseToCompletedFrameGapInEveryDirection(){
        for(var heading:KingdomMineSettings.Heading.values()){
            var route=route(heading);var turn=heading.next();
            var click=route.origin().relative(heading.direction(),7);
            var selected=MinePlanGeometry.snap(route,12,click,turn);
            assertEquals(route.origin().relative(heading.direction(),8),selected);
            assertNotNull(KingdomMineTunnelService.branchOrigin(route,selected.below(),turn,12));
        }
    }
    @Test void rejectsUnbuiltOutsideAndParallelChoices(){
        var r=route(KingdomMineSettings.Heading.NORTH);
        assertNull(MinePlanGeometry.snap(r,3,r.origin().north(3),KingdomMineSettings.Heading.EAST));
        assertNull(MinePlanGeometry.snap(r,12,r.origin().north(8).east(10),KingdomMineSettings.Heading.EAST));
        assertNull(MinePlanGeometry.snap(r,12,r.origin().north(8),KingdomMineSettings.Heading.SOUTH));
    }
    @Test void boundedProtocolRejectsOversizedCollections(){
        assertThrows(IllegalArgumentException.class,()->MinePlanSnapshotPacket.boundedCount(33,32));
        assertThrows(IllegalArgumentException.class,()->MinePlanSnapshotPacket.boundedCount(-1,32));
        assertEquals(32,MinePlanSnapshotPacket.boundedCount(32,32));
    }
    @Test void requestRoundTripPreservesChosenGeometry(){
        var p=new ru.projectkingdom.network.MinePlanRequestPacket(UUID.randomUUID(),true,2,
            KingdomMineSettings.Heading.WEST,new BlockPos(-17,-25,33),7,4,52);
        var buffer=new net.minecraft.network.FriendlyByteBuf(io.netty.buffer.Unpooled.buffer());
        try{ru.projectkingdom.network.MinePlanRequestPacket.encode(p,buffer);
            assertEquals(p,ru.projectkingdom.network.MinePlanRequestPacket.decode(buffer));
        }finally{buffer.release();}
    }
}
