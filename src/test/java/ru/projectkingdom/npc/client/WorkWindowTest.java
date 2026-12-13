package ru.projectkingdom.npc.client;

import java.util.HashSet;
import org.junit.jupiter.api.Test;
import ru.projectkingdom.npc.WorkPage;
import static org.junit.jupiter.api.Assertions.*;

class WorkWindowTest {
    @Test void visibleRowsHaveMatchingHitboxesAtEveryScale(){
        for(int w:new int[]{320,354,427,640,854,1280,1920})
            for(int h:new int[]{240,270,360,480,720,1080})for(boolean tabs:new boolean[]{false,true}){
                var b=WorkLayout.of(w,h,tabs);
                assertTrue(b.x()>=0 && b.y()>=0 && b.right()<=w && b.bottom()<=h);
                assertTrue(b.detailWidth()>=140 && b.lines()>=6);
                assertTrue(b.detailTop()+11*b.lines()<b.actionTop());
                assertTrue(b.top()+b.rows()*WorkLayout.ROW<=b.actionTop());
                assertTrue(b.actionTop()+WorkLayout.BUTTON<b.bottom());
                assertEquals(-1,b.rowAt(b.detailX(),b.top()));
                assertEquals(-1,b.rowAt(b.x()+10,b.actionTop()));
                for(int row=0;row<b.rows();row++)
                    assertEquals(row,b.rowAt(b.x()+20,b.top()+row*WorkLayout.ROW+8));
                for(int i=0;i<5;i++)assertTrue(b.tabX(i+1)-b.tabX(i)>=55);
                assertEquals(27,b.scroll(0,100,27)+b.rows());
                assertEquals(0,b.scroll(0,-1,27));
                assertEquals(0,b.scroll(0,1,1));
            }
    }

    @Test void eachButtonUsesOneSlotAndNeverReferencesThePlayerInventory(){
        for(var page:WorkPage.values()){
            var actions=new HashSet<Integer>();
            for(int slot=0;slot<27;slot++){
                for(int button=0;button<=1;button++){
                    int command=page.command(slot,button);
                    if(command<0)continue;
                    assertTrue(command<128);
                    assertTrue(actions.add(command),page+" duplicate "+command);
                    assertFalse(WorkLabels.action(page,slot,button,"test").isBlank());
                }
            }
            assertFalse(actions.isEmpty());
            assertEquals(-1,page.command(-1,0));
            assertEquals(-1,page.command(27,0));
            assertEquals(-1,page.command(1,2));
        }
    }

    @Test void delayedPageCommandsCannotBecomeFinancialOrEmploymentActions(){
        var admin=WorkPage.MANAGEMENT;
        for(int slot:new int[]{13,19,25,26}){
            assertTrue(admin.confirm(slot,0));
            for(var page:WorkPage.values())if(page.resident()||page.trade()||page==WorkPage.DIALOGUE)
                for(int i=0;i<27;i++)assertNotEquals(admin.command(slot,0),page.command(i,0));
        }
        for(int i=0;i<18;i++)assertNotEquals(WorkPage.PROFESSIONS.command(i,0),WorkPage.PROFESSIONS_MORE.command(i,0));
        assertEquals(-1,WorkPage.LIFE.command(12,0));
        assertTrue(WorkPage.FIELDS.confirm(21,0));
        assertTrue(WorkPage.RANCH.confirm(20,0));
        assertTrue(WorkPage.FOREST.confirm(21,0));
        assertEquals("Уволить",WorkLabels.action(admin,19,0,"УВОЛИТЬ жителя"));
        assertEquals("Нанять",WorkLabels.action(admin,19,0,"НАНЯТЬ"));
    }

    @Test void onlyKnownKingdomWindowsAreRecognized(){
        assertNull(WorkPage.read("Сундук"));
        assertNull(WorkPage.read("Житель Королевства №1"));
        for(var page:WorkPage.values())assertEquals(page,WorkPage.read(page.name()));
        assertEquals("Поле 1",WorkLabels.label(WorkPage.FIELDS,0,"Поле 1\nУчасток 4×8"));
    }
}
