package ru.projectkingdom.map;
import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.UUID;
class KingdomChunkSelectionTest {
    @Test void coordinatesPersistAcrossPanAndToggle(){
        var s=new KingdomChunkSelection();s.dimension("minecraft:overworld");
        assertTrue(s.click(-10,-20,1,11,7,false));assertTrue(s.contains(-10,-20));
        assertTrue(s.click(-9,-20,1,11,7,true));assertEquals(2,s.chunks().size());
        assertTrue(s.click(-9,-20,1,10,7,true));assertFalse(s.contains(-10,-20));
        assertFalse(s.click(0,0,4,0,0,true));assertEquals(1,s.chunks().size());
        s.dimension("minecraft:the_nether");assertTrue(s.chunks().isEmpty());
    }
    @Test void requestCannotMixDimensionsOrRepeatChunks(){
        var a=new KingdomCityMapContract.Chunk("a",0,0);
        var b=new KingdomCityMapContract.Chunk("b",0,0);
        assertThrows(IllegalArgumentException.class,()->new KingdomCityMapContract.Request(UUID.randomUUID(),KingdomCityMapContract.Action.RESERVE,List.of(a,b),1));
        assertThrows(IllegalArgumentException.class,()->new KingdomCityMapContract.Request(UUID.randomUUID(),KingdomCityMapContract.Action.RESERVE,List.of(a,a),1));
        assertEquals(64,KingdomCityMapContract.HAMLET_TARGET_CHUNKS);
    }
}
