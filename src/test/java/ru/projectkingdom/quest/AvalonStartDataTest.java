package ru.projectkingdom.quest;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class AvalonStartDataTest {
    @Test void claimsAndWorkSurviveRestart(){
        var d=new AvalonStartData();var p=UUID.randomUUID();var id=UUID.randomUUID();
        assertTrue(d.firstSeen(p));assertFalse(d.markFed(p));assertTrue(d.register(p));
        assertTrue(d.markFed(p));assertTrue(d.markRested(p));
        var job=new AvalonStartData.Vacancy(id,UUID.randomUUID(),UUID.randomUUID(),"minecraft:wheat",4,5,AvalonStartData.Work.FARM);
        assertTrue(d.post(job));assertTrue(d.accept(p,id));assertFalse(d.accept(p,id));assertTrue(d.finish(p,id));
        var saved=AvalonStartData.load(d.save(new CompoundTag()));assertFalse(saved.firstSeen(p));assertFalse(saved.register(p));
        assertFalse(saved.markFed(p));assertFalse(saved.markRested(p));assertFalse(saved.finish(p,id));assertFalse(saved.accept(p,id));
        assertEquals(job,saved.vacancy(id));assertEquals(AvalonStartData.Contract.FINISHED,saved.contract(p,id));
    }
    @Test void checkpointsMustBeOrderedAndPersist(){
        var d=new AvalonStartData();var p=UUID.randomUUID();var a=new AvalonStartData.Point("minecraft:overworld",1);var b=new AvalonStartData.Point("minecraft:overworld",2);var c=new AvalonStartData.Point("minecraft:overworld",3);
        assertTrue(d.addPatrol(a));assertTrue(d.addPatrol(b));assertTrue(d.addPatrol(c));assertFalse(d.checkpoint(p,c));assertEquals(0,d.patrolProgress(p));assertFalse(d.checkpoint(p,a));
        d=AvalonStartData.load(d.save(new CompoundTag()));assertEquals(1,d.patrolProgress(p));assertFalse(d.checkpoint(p,b));assertTrue(d.checkpoint(p,c));assertFalse(d.checkpoint(p,c));
    }
    @Test void seaRequiresSameBoatActualMovementAndSinglePayment(){
        var d=new AvalonSeaData();var p=UUID.randomUUID();var boat=UUID.randomUUID();
        d.configure(new AvalonSeaData.Route(UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),"minecraft:wheat",4,5));
        assertTrue(d.start(p,boat,new CompoundTag()));assertFalse(d.start(UUID.randomUUID(),boat,new CompoundTag()));
        d.sample(p,boat,Vec3.ZERO);d.sample(p,boat,new Vec3(100,0,0));assertFalse(d.ready(p));
        for(int i=1;i<=4;i++)d.sample(p,boat,new Vec3(100+i*16,0,0));
        d=AvalonSeaData.load(d.save(new CompoundTag()));assertTrue(d.ready(p));assertTrue(d.finish(p));assertFalse(d.finish(p));assertFalse(d.start(p,boat,new CompoundTag()));
    }
}
