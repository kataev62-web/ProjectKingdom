package ru.projectkingdom.npc;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class KingdomGeologistSurveysTest {
    @Test void savesLocalQualitativeResultAndPreservesSampleAcrossOrderChange(){
        var data=new KingdomGeologistSurveys();UUID mine=UUID.randomUUID();
        var sample=new KingdomGeologistSurveys.Request("minecraft:overworld",new BlockPos(10,50,10),new BlockPos(9,50,10),0);
        assertTrue(data.request(mine,sample));
        assertTrue(data.due(mine,100));data.record(mine,100,Map.of("tfc:ore/normal_native_copper/granite","SMALL"));
        assertFalse(data.due(mine,200));assertTrue(data.due(mine,1300));
        assertTrue(data.request(mine,new KingdomGeologistSurveys.Request("minecraft:overworld",new BlockPos(12,50,10),new BlockPos(11,50,10),0)));
        var loaded=KingdomGeologistSurveys.load(data.save(new CompoundTag()));
        assertEquals(sample,loaded.result(mine).request());
        assertEquals("UNKNOWN",loaded.result(mine).direction());
        assertEquals(Map.of("tfc:ore/normal_native_copper/granite","SMALL"),loaded.result(mine).ores());
    }
    @Test void rejectsRemoteApproach(){
        var data=new KingdomGeologistSurveys();
        assertFalse(data.request(UUID.randomUUID(),new KingdomGeologistSurveys.Request("minecraft:overworld",BlockPos.ZERO,new BlockPos(100,50,100),0)));
    }
    @Test void usesNativeAbundanceThresholds(){
        assertEquals("TRACES",KingdomGeologistWork.abundance(9));
        assertEquals("SMALL",KingdomGeologistWork.abundance(10));
        assertEquals("MEDIUM",KingdomGeologistWork.abundance(20));
        assertEquals("LARGE",KingdomGeologistWork.abundance(40));
        assertEquals("VERY_LARGE",KingdomGeologistWork.abundance(80));
    }
}
