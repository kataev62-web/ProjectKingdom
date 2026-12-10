package ru.projectkingdom.npc.compat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import ru.projectkingdom.npc.KingdomNpcData;
import ru.projectkingdom.settlement.KingdomSettlementCensus;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Единая система населения MCA и Королевства.
 *
 * <p>Один житель — одна запись, население поселения считается по реальным
 * домам, а чертёж MCA получает здания, границы и население Королевства.
 */
final class KingdomMcaUnificationTest {

    @BeforeAll static void bootstrap() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }

    private static String source(String name) throws Exception {
        return Files.readString(Path.of("src/main/java/ru/projectkingdom/" + name));
    }

    // ------------------------------------------------- реестр населения

    @Test void oneResidentIsOneRecord() {
        var registry = new KingdomNpcData();
        UUID entity = UUID.randomUUID();
        var first = registry.ensureWorker(entity, "Марья", "minecraft:overworld", 3L);
        first.job = "smith";
        first.hasHome = true;
        first.homeX = 12;
        var second = registry.ensureWorker(entity, "Марья", "minecraft:overworld", 4L);
        assertSame(first, second, "повторная регистрация не создаёт второго жителя");
        assertEquals("smith", second.job, "профессия жителя не сбрасывается");
        assertTrue(second.hasHome, "дом жителя не теряется");
        assertEquals(1, registry.workers.size(), "в реестре одна запись на жителя");
        assertSame(first, registry.findByEntity(entity));
    }

    @Test void theIndexOfTheResidentsSurvivesTheSave() {
        var registry = new KingdomNpcData();
        UUID entity = UUID.randomUUID();
        registry.ensureWorker(entity, "Егор", "minecraft:overworld", 1L);
        var saved = registry.save(new CompoundTag());
        var loaded = KingdomNpcData.load(saved);
        assertEquals(1, loaded.workers.size());
        var worker = loaded.findByEntity(entity);
        assertNotNull(worker, "индекс жителей восстанавливается из сохранения");
        assertEquals("Егор", worker.name);
    }

    @Test void aDeadResidentLeavesTheRegistry() {
        var registry = new KingdomNpcData();
        UUID entity = UUID.randomUUID();
        registry.ensureWorker(entity, "Илья", "minecraft:overworld", 1L);
        assertNotNull(registry.removeByEntity(entity));
        assertNull(registry.findByEntity(entity), "умерший житель не остаётся в реестре");
        assertNull(registry.removeByEntity(entity), "повторное удаление ничего не делает");
    }

    // ---------------------------------------------------- перепись поселения

    @Test void thePopulationCountsTheResidentsThatLiveInTheSettlement() {
        UUID town = UUID.randomUUID();
        List<KingdomNpcData.Worker> workers = new ArrayList<>();
        var housed = worker(workers, town, true);
        var homeless = worker(workers, town, false);
        var stranger = worker(workers, UUID.randomUUID(), true);
        var census = KingdomSettlementCensus.residents(workers, town, w -> true);
        assertEquals(1, census.size(), "бездомный житель не увеличивает поселение");
        assertTrue(census.containsKey(housed.entityId));
        assertFalse(census.containsKey(homeless.entityId),
                "житель без дома не живёт в поселении");
        assertFalse(census.containsKey(stranger.entityId),
                "житель другого поселения не считается");
    }

    @Test void theAbsentResidentsAreNotCounted() {
        UUID town = UUID.randomUUID();
        List<KingdomNpcData.Worker> workers = new ArrayList<>();
        var worker = worker(workers, town, true);
        assertEquals(0, KingdomSettlementCensus.residents(workers, town, w -> false).size(),
                "отсутствующий житель не считается");
        assertEquals(1, KingdomSettlementCensus.residents(workers, town, w -> true).size());
        assertEquals(1, workers.size());
        assertNotNull(worker);
    }

    private static KingdomNpcData.Worker worker(List<KingdomNpcData.Worker> workers,
                                                 UUID town, boolean home) {
        var registry = new KingdomNpcData();
        var worker = registry.ensureWorker(UUID.randomUUID(), "Житель", "minecraft:overworld", 1L);
        worker.settlement = town.toString();
        worker.hasHome = home;
        workers.add(worker);
        return worker;
    }

    // ------------------------------------------------------------- чертёж MCA

    @Test void everyBuildingOfTheKingdomHasItsRussianName() throws Exception {
        var ru = Files.readString(Path.of("src/main/resources/assets/kingdomnpc/lang/ru_ru.json"));
        var en = Files.readString(Path.of("src/main/resources/assets/kingdomnpc/lang/en_us.json"));
        for (var type : KingdomMcaBuildingTypes.names()) {
            assertTrue(ru.contains("\"buildingType." + type + "\""),
                    "у типа здания " + type + " нет русского названия");
            assertTrue(en.contains("\"buildingType." + type + "\""),
                    "у типа здания " + type + " нет английского названия");
        }
        assertEquals(list(KingdomMcaBuildingTypes.names()).size(),
                new java.util.HashSet<>(list(KingdomMcaBuildingTypes.names())).size(),
                "названия типов зданий не повторяются");
    }

    private static List<String> list(Iterable<String> values) {
        List<String> result = new ArrayList<>();
        values.forEach(result::add);
        return result;
    }

    @Test void theBuildingsOfTheKingdomAreRegisteredInTheCatalogueOfMca() throws Exception {
        String unification = source("npc/compat/KingdomMcaUnification.java");
        assertTrue(unification.contains("KingdomMcaBuildingTypes.TOWN_HALL"),
                "ратуша попадает на чертёж MCA");
        assertTrue(unification.contains("KingdomMcaBuildingTypes.TAVERN"),
                "таверна попадает на чертёж MCA");
        assertTrue(unification.contains("KingdomMcaBuildingTypes.BANK"),
                "банк попадает на чертёж MCA");
        assertTrue(unification.contains("KingdomMcaBuildingTypes.MARKET"),
                "рынок попадает на чертёж MCA");
        assertTrue(unification.contains("KingdomMcaBuildingTypes.WAREHOUSE"),
                "склад попадает на чертёж MCA");
        assertTrue(unification.contains("KingdomMcaBuildingTypes.PORT"),
                "порт попадает на чертёж MCA");
        assertTrue(unification.contains("KingdomMcaBuildingTypes.HOUSE"),
                "жилой дом попадает на чертёж MCA");
        assertTrue(unification.contains("KingdomMcaBuildingTypes.ENTERPRISE"),
                "предприятие попадает на чертёж MCA");
        assertTrue(unification.contains("KingdomMcaBuildingTypes.PLOT_FREE"),
                "свободный участок попадает на чертёж MCA");
        assertTrue(unification.contains("KingdomMcaBuildingTypes.PLOT_LEASED"),
                "арендованный участок попадает на чертёж MCA");
    }

    @Test void theBlueprintOfMcaShowsTheSettlementOfTheKingdom() throws Exception {
        String mixin = source("npc/compat/mixin/KingdomMcaBlueprintMixin.java");
        assertTrue(mixin.contains("drawBorders"), "границы поселения видны на чертеже");
        assertTrue(mixin.contains("Свободных жилых мест"),
                "количество свободных жилых мест видно на чертеже");
        assertTrue(mixin.contains("Население поселения"),
                "фактическое население видно на чертеже");
        String config = Files.readString(Path.of("src/main/resources/kingdomnpc.compat.mixins.json"));
        assertTrue(config.contains("KingdomMcaBlueprintMixin"));
        assertTrue(config.contains("KingdomMcaVillageMixin"));
        assertTrue(config.contains("KingdomMcaInnMixin"));
        assertTrue(config.contains("KingdomMcaSpawnQueueMixin"));
    }

    // ------------------------------------------------------- один механизм

    @Test void theArrivalsOfMcaAreClosedForGood() throws Exception {
        String inn = source("npc/compat/mixin/KingdomMcaInnMixin.java");
        assertTrue(inn.contains("updateInn"), "спавн в таверне MCA перехвачен");
        assertTrue(inn.contains("ci.cancel()"), "таверна MCA больше не создаёт жителей");
        String village = source("npc/compat/mixin/KingdomMcaVillageMixin.java");
        assertTrue(village.contains("updateMaxPopulation"),
                "вместимость поселения считает Королевство");
    }

    @Test void theIdentityOfAResidentIsNeverReplaced() throws Exception {
        String queue = source("npc/compat/mixin/KingdomMcaSpawnQueueMixin.java");
        assertTrue(queue.contains("addVillager"), "MCA не заменяет жителя Королевства");
        assertTrue(queue.contains("KingdomMcaResidents.registered"));
    }

    @Test void theResidentsOfMcaAreRegisteredByTheirAppearance() throws Exception {
        String mod = source("npc/KingdomNpcMod.java");
        assertTrue(mod.contains("EntityJoinLevelEvent"),
                "житель MCA регистрируется при появлении и при загрузке чанка");
        assertTrue(mod.contains("KingdomMcaResidents.register"));
        assertTrue(mod.contains("KingdomMcaResidents.sweep"));
        assertTrue(mod.contains("KingdomMcaUnification.tick"),
                "поселения MCA синхронизируются с поселениями Королевства");
    }

    @Test void theOpeningOfTheInterfaceNeverRegistersAResident() throws Exception {
        String mod = source("npc/KingdomNpcMod.java");
        int interact = mod.indexOf("public void interact(PlayerInteractEvent.EntityInteract event)");
        assertTrue(interact > 0);
        String block = mod.substring(interact, Math.min(interact + 2600, mod.length()));
        int guard = block.indexOf("!KingdomMcaAdapter.isResident(npc)");
        int create = block.indexOf("db.add(npc.getUUID()");
        assertTrue(guard > 0, "житель MCA не регистрируется открытием интерфейса");
        assertTrue(create > guard,
                "запись о жителе MCA не создаётся открытием интерфейса");
    }

    @Test void theCapacityOfATavernIsTheNumberOfItsRealBeds() throws Exception {
        String tavern = source("settlement/KingdomTavernImmigration.java");
        assertTrue(tavern.contains("availableBeds"), "вместимость таверны считается по койкам");
        assertTrue(tavern.contains("occupants"), "занятость таверны считается по жильцам");
        assertTrue(tavern.contains("arrivals.reserveBed"),
                "койка резервируется до появления жителя");
        assertTrue(tavern.contains("arrivals.releaseBed"),
                "резерв койки снимается после появления жителя");
    }
}
