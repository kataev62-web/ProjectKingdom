package ru.projectkingdom.npc;

import java.util.HashSet;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ResidentWorkPagesTest {
    @Test void eachTradeIsReachableExactlyOnce() {
        var all=KingdomProfessionRegistry.all();
        var seen=new HashSet<String>();
        for(int p=0;p<=ResidentWorkPages.last(all.size());p++){
            for(int s=0;s<27;s++){
                int i=ResidentWorkPages.index(p,s,all.size());
                if(s>=18)assertEquals(-1,i);
                if(i<0)continue;
                String id=all.get(i).id();
                assertTrue(seen.add(id));
                if(!id.equals("free"))assertNotEquals("Свободный житель",ResidentWorkPages.section(id));
            }
        }
        assertEquals(all.size(),seen.size());
        assertTrue(seen.contains("innkeeper"));
    }
    @Test void navigationCannotAssignJobs(){
        for(int count:new int[]{0,1,18,19,27,36,37}){
            assertEquals(-1,ResidentWorkPages.index(-1,0,count));
            assertEquals(-1,ResidentWorkPages.index(0,-1,count));
            assertEquals(-1,ResidentWorkPages.index(0,26,count));
            assertEquals(-1,ResidentWorkPages.index(ResidentWorkPages.last(count)+1,0,count));
            assertEquals(-1,ResidentWorkPages.index(count/18,count%18,count));
        }
    }
    @Test void pendingSupplyIsDistinctFromStockAndPaymentProblems() {
        var statuses=new HashSet<String>();
        for(String code:new String[]{"IDLE","OUT_OF_STOCK","WAITING_DELIVERY","INSUFFICIENT_CASH",
                "CASH_DENOMINATIONS_MISSING","RETURNING_TO_WORK","WALKING_TO_WAREHOUSE"})
            assertTrue(statuses.add(ResidentWorkPages.supply(code)));
    }
}
