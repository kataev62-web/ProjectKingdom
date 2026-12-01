package ru.projectkingdom.npc;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import ru.projectkingdom.enterprise.EnterpriseKind;
class KingdomLivingWorldServiceTest {
    @Test void worksiteInfersRealProfessionWithoutInventingEquipmentForServiceBuildings(){
        assertEquals("smith",KingdomLivingWorldService.profession(EnterpriseKind.SMITHY));
        assertEquals("lumberjack",KingdomLivingWorldService.profession(EnterpriseKind.LUMBER));
        assertEquals("potter",KingdomLivingWorldService.profession(EnterpriseKind.POTTERY));
        assertNull(KingdomLivingWorldService.profession(EnterpriseKind.HOTEL));
    }
    @Test void experiencedActionCadenceChangesNeitherToolNorLootRequirements(){
        var id=UUID.randomUUID();int aptitude=KingdomLivingWorldService.aptitude(id,"miner");
        assertTrue(aptitude>=0 && aptitude<=100);
        assertEquals(aptitude,KingdomLivingWorldService.aptitude(id,"miner"));
        assertEquals(40,KingdomLivingWorldService.workInterval(0,100));
        assertEquals(20,KingdomLivingWorldService.workInterval(5,100));
        assertEquals(40,KingdomLivingWorldService.workInterval(5,0));
        assertEquals(20,KingdomLivingWorldService.workInterval(100,0));
    }
    @Test void attendanceNeverCreditsUnloadRestartRestDuplicateOrBackwardClock(){
        var log=new KingdomResidentAttendance();var id=UUID.randomUUID();
        log.observe(id,10,true);log.observe(id,20,true);assertEquals(10,log.ticks(id));
        log.observe(id,20,true);assertEquals(10,log.ticks(id));
        log.observe(id,1000,true);assertEquals(10,log.ticks(id));
        log.observe(id,1010,false);log.observe(id,1020,true);assertEquals(10,log.ticks(id));
        log.forget(id);log.observe(id,1030,true);assertEquals(10,log.ticks(id));
        var copy=KingdomResidentAttendance.load(log.save(new CompoundTag()));
        copy.observe(id,1040,true);assertEquals(10,copy.ticks(id));
        copy.observe(id,1050,true);assertEquals(20,copy.ticks(id));
        copy.observe(id,5,true);assertEquals(20,copy.ticks(id));
    }
}
