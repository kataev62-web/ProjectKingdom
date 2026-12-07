package ru.projectkingdom.npc;

import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class KingdomEnterpriseAttendancePayrollTest {
    private final UUID firm=UUID.randomUUID(), worker=UUID.randomUUID();
    private KingdomEnterprisePayrollData contract(long rate,long owed) {
        var root=new CompoundTag();var jobs=new ListTag();var job=new CompoundTag();
        job.putUUID("Firm",firm);job.putUUID("Worker",worker);job.putLong("Rate",rate);
        job.putLong("Owed",owed);job.putBoolean("Active",true);jobs.add(job);root.put("Jobs",jobs);
        return KingdomEnterprisePayrollData.load(root);
    }
    @Test void hourlyRateEarnsOnlyObservedWorkAndNeverReplaysAfterSave() {
        var payroll=contract(24,7);var attendance=new KingdomResidentAttendance();
        attendance.observe(worker,0,true);
        assertEquals(7,payroll.accrueObservedWork(firm,worker,attendance.ticks(worker),0));
        for(int tick=20;tick<=1000;tick+=20)attendance.observe(worker,tick,true);
        assertEquals(8,payroll.accrueObservedWork(firm,worker,attendance.ticks(worker),9));
        assertEquals(8,payroll.accrueObservedWork(firm,worker,attendance.ticks(worker),9));
        attendance.observe(worker,100000,true); // unloaded gap is not work
        assertEquals(8,payroll.accrueObservedWork(firm,worker,attendance.ticks(worker),99));
        var restored=KingdomEnterprisePayrollData.load(payroll.save(new CompoundTag()));
        assertEquals(8,restored.accrueObservedWork(firm,worker,attendance.ticks(worker),99));
    }
    @Test void legacyOneCopperDailyRemainsOneCopperPer24000WorkTicks() {
        var payroll=contract(1,2);
        assertEquals(2,payroll.accrueObservedWork(firm,worker,90000,0));
        assertEquals(2,payroll.accrueObservedWork(firm,worker,113999,1));
        payroll=KingdomEnterprisePayrollData.load(payroll.save(new CompoundTag()));
        assertEquals(3,payroll.accrueObservedWork(firm,worker,114000,1));
        assertFalse(payroll.contract(firm,worker).active()); // three daily rates arrears
    }
    @Test void rollbackRetainsDebtAndDoesNotReplayPreviouslyCountedTicks() {
        var payroll=contract(24,0);payroll.accrueObservedWork(firm,worker,0,0);
        assertEquals(1,payroll.accrueObservedWork(firm,worker,1500,2));
        assertEquals(1,payroll.accrueObservedWork(firm,worker,500,0));
        assertEquals(2,payroll.accrueObservedWork(firm,worker,2000,0));
    }
    @Test void renewalBaselinesHistoricalWorkAndRateChangeKeepsFractionalEarnedCopper() {
        var payroll=contract(24,0);payroll.accrueObservedWork(firm,worker,0,0);
        payroll.accrueObservedWork(firm,worker,500,0);
        var saved=payroll.save(new CompoundTag());
        saved.getList("Jobs",10).getCompound(0).putLong("Rate",48);
        payroll=KingdomEnterprisePayrollData.load(saved);
        payroll.resetObservedWork(firm,worker,90000);
        assertEquals(0,payroll.accrueObservedWork(firm,worker,90000,0));
        assertEquals(1,payroll.accrueObservedWork(firm,worker,90250,0));
    }
    @Test void migrationRetainsOldFractionalCopperWithoutHistoricalCatchup() {
        var payroll=contract(24,7);var saved=payroll.save(new CompoundTag());
        var fractions=new ListTag();var row=new CompoundTag();
        row.putUUID("Firm",firm);row.putUUID("Worker",worker);row.putLong("Rest",12);
        fractions.add(row);saved.put("Remainders",fractions);
        payroll=KingdomEnterprisePayrollData.load(saved);
        assertEquals(7,payroll.accrueObservedWork(firm,worker,100000,0));
        assertEquals(8,payroll.accrueObservedWork(firm,worker,100500,0));
    }
    @Test void enormousObservedDeltaCapsLiabilityWithoutOverflow() {
        var payroll=contract(9984,0);payroll.accrueObservedWork(firm,worker,0,0);
        assertEquals(29952,payroll.accrueObservedWork(firm,worker,Long.MAX_VALUE,0));
        assertFalse(payroll.contract(firm,worker).active());
    }
    @Test void existingWorkerCanChangeRateAtFullCapacityWithoutCreatingExtraWorkplace() {
        var contracts=java.util.List.of(new KingdomEnterprisePayrollData.Employment(firm,worker,24,0,3,true));
        assertTrue(KingdomEnterprisePayrollData.hasCapacity(contracts,firm,worker,1));
        assertFalse(KingdomEnterprisePayrollData.hasCapacity(contracts,firm,UUID.randomUUID(),1));
        assertFalse(KingdomEnterprisePayrollData.hasCapacity(contracts,firm,worker,0));
    }
}
