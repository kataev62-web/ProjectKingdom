package ru.projectkingdom.npc;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.npc.Villager;
import ru.projectkingdom.npc.compat.KingdomMcaUnification;
import ru.projectkingdom.settlement.KingdomSettlementCensus;
import ru.projectkingdom.state.KingdomSettlementDirectory;

/**
 * One settlement: the Kingdom.
 *
 * <p>The village of MCA is not a second settlement: its identity stays an
 * alias of the legal town of the Kingdom, and its data — the number of
 * residents, the number of buildings and the borders — is the data of that one
 * town. The direction of the data is one way only: the Kingdom owns the
 * settlement and MCA draws it. The catalogue of the buildings and the rooms of
 * MCA stays the business of MCA, the centre of the town is the town hall of
 * the Kingdom.
 */
public final class KingdomMcaSettlementBridge {
    private KingdomMcaSettlementBridge() {}

    /** The data of a village of MCA, as it is reported into the town of the Kingdom. */
    public record VillageData(int id, String name, int population, int buildings, List<String> chunks) {
        public VillageData {
            name = name == null ? "" : name;
            chunks = chunks == null ? List.of() : List.copyOf(chunks);
        }
    }

    /**
     * The settlement of a resident of MCA is the settlement of the Kingdom.
     *
     * <p>The registry of the settlements receives the real data of the town:
     * the population of the census, the number of the buildings of the Kingdom
     * and the chunks of the territory of the town. The data of MCA never
     * replaces the data of the Kingdom.
     */
    public static boolean synchronize(MinecraftServer server,Villager npc,KingdomNpcData.Worker worker) {
        if(server==null||npc==null||worker==null) return false;
        if(!KingdomMcaAdapter.isResident(npc)) return false;
        var civics=KingdomCivicsData.get(server);
        var town=civics.townOf(worker.entityId);
        if(town==null) return false;
        var directory=KingdomSettlementDirectory.get(server);
        var legal=directory.entries().stream().filter(e->town.id().equals(e.townId())
            && worker.dimension.equals(e.dimension())).findFirst().orElse(null);
        if(legal==null) return false;
        try {
            // One settlement, one population: the census of the Kingdom.
            var census=KingdomSettlementCensus.of(server,town.id());
            directory.reportPopulation(legal.id(),census.population());
            directory.reportBuildings(legal.id(),buildings(server,civics,town.id(),worker.dimension));
            directory.reportBorders(legal.id(),chunks(civics,worker.dimension,town.id()));
            // One settlement, one name and one level: the town hall of the
            // Kingdom is the centre of management, the map and the blueprint of
            // MCA show the very same settlement.
            directory.rename(legal.id(),town.name());
            directory.reportLevel(legal.id(),level(server,town.id(),worker.dimension));
            // The village of MCA carries the same name.
            Object residency=npc.getClass().getMethod("getResidency").invoke(npc);
            Object home=residency.getClass().getMethod("getHomeVillage").invoke(residency);
            if(home instanceof Optional<?> village && !village.isEmpty())
                renameVillage(village.get(),town.name());
            return true;
        } catch(ReflectiveOperationException | RuntimeException | LinkageError unavailable) {return false;}
    }

    /** The buildings of a town of the Kingdom: the town hall, the enterprises and the houses. */
    static int buildings(MinecraftServer server,KingdomCivicsData civics,UUID town,String dimension){
        int count=0;
        for(ServerLevel level:server.getAllLevels()){
            if(!level.dimension().location().toString().equals(dimension))continue;
            for(var shape:KingdomMcaUnification.shapes(server,level,civics,town))
                if(!shape.plot())count++;
        }
        return count;
    }

    /** The chunks of the territory of a town. */
    static List<String> chunks(KingdomCivicsData civics,String dimension,UUID town){
        List<String> keys=new ArrayList<>();
        for(var plot:civics.mapPlots(dimension))
            if(plot.town()!=null&&plot.town().equals(town))
                keys.add(dimension+"|"+plot.x()+"|"+plot.z());
        return List.copyOf(keys);
    }

    /** The level of a settlement: it follows the real data of the town. */
    static String level(MinecraftServer server,UUID townId,String dimension){
        try {
            var rank=ru.projectkingdom.settlement.KingdomSettlementGrowth.forTown(
                KingdomCivicsData.get(server),KingdomConstructionData.get(server),
                townId,dimension,server);
            return rank.title();
        } catch(RuntimeException unavailable) {
            return ru.projectkingdom.settlement.KingdomSettlementGrowth.Rank.HAMLET.title();
        }
    }

    /**
     * The name of the settlement in the village of MCA.
     *
     * <p>The village of MCA is the same settlement as the town of the Kingdom,
     * so it carries the same name. Nothing else of MCA is touched.
     */
    static void renameVillage(Object village,String name){
        if(village==null||name==null||name.isBlank()) return;
        try {
            Object current=village.getClass().getMethod("getName").invoke(village);
            if(name.equals(current)) return;
            village.getClass().getMethod("setName",String.class).invoke(village,name);
            try { village.getClass().getMethod("markDirty").invoke(village); } catch (ReflectiveOperationException ignored) {}
        } catch(ReflectiveOperationException | RuntimeException unavailable) {
            // The name of the village of MCA stays as it is: the settlement of
            // the Kingdom is still the only legal one.
        }
    }

    /**
     * Reads the data of a village of MCA.
     *
     * <p>The classes of MCA are relocated and their names are not a contract:
     * every value is read reflectively and a missing method only means that
     * the data of this village is not reported.
     */
    static VillageData read(Object village,String dimension){
        try {
            int id=(int)village.getClass().getMethod("getId").invoke(village);
            String name=(String)village.getClass().getMethod("getName").invoke(village);
            int population=(int)village.getClass().getMethod("getPopulation").invoke(village);
            int buildings=0;
            try {
                Object map=village.getClass().getMethod("getBuildings").invoke(village);
                if(map instanceof java.util.Map<?,?> buildings0) buildings=buildings0.size();
            } catch (ReflectiveOperationException ignored) {}
            List<String> chunks=chunks(village,dimension);
            return new VillageData(id,name,population,buildings,chunks);
        } catch (ReflectiveOperationException | RuntimeException unavailable) {
            return new VillageData(-1,"",0,0,List.of());
        }
    }

    /** The chunks of the borders of a village of MCA. */
    private static List<String> chunks(Object village,String dimension){
        try {
            Object box=village.getClass().getMethod("getBox").invoke(village);
            if(box==null) return List.of();
            int minX=field(box,"minX"),maxX=field(box,"maxX");
            int minZ=field(box,"minZ"),maxZ=field(box,"maxZ");
            return chunkKeys(dimension,minX,maxX,minZ,maxZ);
        } catch (ReflectiveOperationException | RuntimeException unavailable) {
            return List.of();
        }
    }

    /**
     * The keys of the chunks of a border.
     *
     * <p>The key of a chunk is {@code dimension|x|z}: the border of MCA is
     * reported to the registry in the very same format the registry uses.
     */
    public static List<String> chunkKeys(String dimension,int minX,int maxX,int minZ,int maxZ){
        List<String> keys=new ArrayList<>();
        if(dimension==null) return keys;
        int fromX=Math.floorDiv(minX,16),toX=Math.floorDiv(maxX,16);
        int fromZ=Math.floorDiv(minZ,16),toZ=Math.floorDiv(maxZ,16);
        for(int x=fromX;x<=toX;x++) for(int z=fromZ;z<=toZ;z++)
            keys.add(dimension+"|"+x+"|"+z);
        return List.copyOf(keys);
    }

    /**
     * A field of the box of MCA.
     *
     * <p>The box of MCA extends the vanilla box of the world, whose fields are
     * protected: the field is searched in the whole hierarchy.
     */
    private static int field(Object box,String name) throws ReflectiveOperationException {
        for(Class<?> type=box.getClass();type!=null;type=type.getSuperclass()){
            try {
                var field=type.getDeclaredField(name);
                field.setAccessible(true);
                return field.getInt(box);
            } catch (NoSuchFieldException absent) {
                // The field is declared in a parent class.
            }
        }
        throw new NoSuchFieldException(name);
    }
}
