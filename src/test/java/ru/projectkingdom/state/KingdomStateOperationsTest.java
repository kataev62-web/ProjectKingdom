package ru.projectkingdom.state;

import java.util.*;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static ru.projectkingdom.state.KingdomStateOperations.*;
import static ru.projectkingdom.state.KingdomStateData.Relation.*;

class KingdomStateOperationsTest {
    @Test void peacefulDiplomacyRequiresCompatibleTransitions(){
        assertTrue(KingdomStateGovernment.validTransition(NEUTRAL,ALLY,0,null));
        assertTrue(KingdomStateGovernment.validTransition(WAR,ARMISTICE,0,null));
        assertTrue(KingdomStateGovernment.validTransition(ARMISTICE,NEUTRAL,100,UUID.randomUUID()));
        assertFalse(KingdomStateGovernment.validTransition(WAR,ALLY,0,null));
        assertFalse(KingdomStateGovernment.validTransition(NEUTRAL,ARMISTICE,0,null));
        assertFalse(KingdomStateGovernment.validTransition(TRADE,WAR,1,null));
        assertFalse(KingdomStateGovernment.validTransition(NEUTRAL,TRADE,1,null));
    }
    @Test void persistentTreatyAndShipmentAndNoDuplicateCasualties(){
        var d=new KingdomStateOperations();UUID state=UUID.randomUUID(),enemy=UUID.randomUUID(),commander=UUID.randomUUID();
        UUID army=UUID.randomUUID(),regiment=UUID.randomUUID(),unit=UUID.randomUUID(),prisoner=UUID.randomUUID();
        UUID agreement=UUID.randomUUID(),town=UUID.randomUUID(),dest=UUID.randomUUID(),battle=UUID.randomUUID();
        d.put(new Army(army,state,"Северная",commander));
        d.put(new Regiment(regiment,army,"Первый",commander,100));
        d.put(new Soldier(unit,regiment,1,false,false));d.put(new Soldier(prisoner,regiment,1,false,false));
        d.put(new Treaty(agreement,state,enemy,WAR,NEUTRAL,100,town,Decision.PENDING,1));
        d.put(new Shipment(agreement,commander,town,dest,UUID.randomUUID(),true,false));
        d.put(new Invitation(UUID.randomUUID(),state,town,Decision.PENDING));
        d.put(new Supply(regiment,"minecraft:overworld",123));
        assertFalse(d.applyBattle(new Battle(battle,army,enemy,"Бой",List.of(unit),List.of(unit),null,3)));
        assertEquals(2,d.strength(regiment));
        assertTrue(d.applyBattle(new Battle(battle,army,enemy,"Бой",List.of(unit),List.of(prisoner),town,3)));
        assertFalse(d.applyBattle(new Battle(battle,army,enemy,"Бой",List.of(),List.of(),null,3)));
        var restored=KingdomStateOperations.load(d.save(new CompoundTag()));
        assertEquals(d.treaty(agreement),restored.treaty(agreement));
        assertEquals(d.shipment(agreement),restored.shipment(agreement));
        assertEquals(d.regiment(regiment),restored.regiment(regiment));
        assertEquals(d.supply(regiment),restored.supply(regiment));
        assertEquals(d.invitations(),restored.invitations());
        assertEquals(d.battles(),restored.battles());
        assertEquals(0,restored.strength(regiment));
        assertTrue(restored.soldier(unit).lost());assertTrue(restored.soldier(prisoner).prisoner());
        assertFalse(restored.applyBattle(new Battle(UUID.randomUUID(),army,enemy,"Бой",List.of(unit),List.of(),null,4)));
    }
    @Test void stateMinisterAuthorityIsRevokedImmediately(){
        var d=new KingdomStateData();var id=UUID.randomUUID();var ruler=UUID.randomUUID();var minister=UUID.randomUUID();
        assertTrue(d.createState(id,"Государство",UUID.randomUUID(),ruler,"",1));
        assertTrue(d.grantCitizenship(id,minister,2));
        assertTrue(d.appointOffice(id,KingdomStateData.Office.MINISTER_OF_WAR,minister,3));
        assertTrue(KingdomGovernanceRights.mayState(d,minister,id,KingdomGovernanceRights.Permission.MANAGE_ARMY));
        assertTrue(d.dismissOffice(id,KingdomStateData.Office.MINISTER_OF_WAR));
        assertFalse(KingdomGovernanceRights.mayState(d,minister,id,KingdomGovernanceRights.Permission.MANAGE_ARMY));
    }
}
