package ru.projectkingdom.validation;

import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import ru.projectkingdom.npc.KingdomCivicsData;
import ru.projectkingdom.npc.KingdomTerritories;
import ru.projectkingdom.settlement.KingdomSettlementGrowth;
import ru.projectkingdom.state.KingdomSettlementExpansion;

/** Real server SavedData registry proof; invoke only in the isolated validation world. */
public final class LandRegistryProbe {
    private LandRegistryProbe() {}
    public static void run(ServerLevel level) {
        var server=level.getServer();
        var civics=KingdomCivicsData.get(server);
        var territory=KingdomTerritories.get(server);
        String dimension=level.dimension().location().toString();
        UUID mayor=UUID.randomUUID();
        var town=civics.foundTown(mayor,"Проверка земли "+mayor.toString().substring(0,8));
        require(town!=null,"validation town created");
        int x=12000,z=12000;
        require(civics.plot(dimension,x,z)==null&&territory.legacyClaimOwner(dimension,x,z)==null,
                "isolated validation location is unclaimed");
        require(territory.claimByChunk(dimension,x,z,mayor)&&civics.claim(mayor,dimension,x,z),"seed claim");
        var report=KingdomSettlementExpansion.apply(server,town.id(),KingdomSettlementGrowth.Rank.HAMLET);
        require(report.added()==63,"hamlet founding helper adds 63 real claims");
        var restored=KingdomCivicsData.load(((net.minecraft.world.level.saveddata.SavedData)civics).save(new CompoundTag()));
        int count=0;
        for(int page=0;page<2;page++)for(var plot:restored.townPlots(town.id(),page,32)){
            require(mayor.equals(territory.legacyClaimOwner(plot.dimension(),plot.x(),plot.z())),
                    "persisted civic plot has matching real protection claim");
            count++;
        }
        require(count==64,"actual hamlet has 64 protected civic chunks after serialization");
        System.out.println("[NPC-RUNTIME] LAND_REGISTRY_PASS actualClaims="+count+" town="+town.id());
    }
    private static void require(boolean value,String message){
        if(!value)throw new AssertionError(message);
    }
}
