package ru.projectkingdom.justice;

import java.util.*;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;
import ru.projectkingdom.administration.*;
import static org.junit.jupiter.api.Assertions.*;

class JusticeLifecycleTest {
    @Test void importedMcaIdNeverDuplicatesAndSurvivesSave(){
        var data=new JusticeEvidenceData();
        UUID city=UUID.randomUUID(),crime=UUID.randomUUID(),accused=UUID.randomUUID();
        assertTrue(data.link(city,crime,accused,"mcacrime:theft"));
        assertFalse(data.link(city,crime,accused,"mcacrime:theft"));
        assertFalse(data.link(UUID.randomUUID(),crime,accused,"mcacrime:theft"));
        var restored=JusticeEvidenceData.load(data.save(new CompoundTag()));
        assertEquals(crime,restored.page(city,0).get(0).id());
        assertFalse(restored.link(city,crime,accused,"mcacrime:theft"));
    }
    @Test void verdictPaymentAndIntakeAreSingleUse(){
        UUID city=UUID.randomUUID(),mayor=UUID.randomUUID(),victim=UUID.randomUUID(),accused=UUID.randomUUID();
        var data=new KingdomAdministrationData();data.ensureFounder(city,mayor);
        var c=data.observeCrime(city,victim,accused,"Попытка кражи",1);
        assertEquals(c.id(),data.observeCrime(city,victim,accused,"Попытка кражи",2).id());
        assertTrue(data.decideCase(city,mayor,mayor,Set.of(),c.id(),"Виновен",100));
        assertFalse(data.decideCase(city,mayor,mayor,Set.of(),c.id(),"Повтор",200));
        assertFalse(data.settleJusticeFine(city,c.id(),victim,100));
        assertFalse(data.settleJusticeFine(city,c.id(),accused,99));
        assertTrue(data.settleJusticeFine(city,c.id(),accused,100));
        assertFalse(data.settleJusticeFine(city,c.id(),accused,100));
        assertTrue(data.bindContainer(city,AdministrativeBindingRole.PRISON_CELL,"minecraft:overworld",123));
        assertTrue(data.sentence(city,mayor,mayor,Set.of(),accused,c.id(),"minecraft:overworld",123,10,110,"Приговор"));
        assertFalse(data.sentence(city,mayor,mayor,Set.of(),accused,c.id(),"minecraft:overworld",123,10,110,"Повтор"));
        var saved=KingdomAdministrationData.fromTag(data.save(new CompoundTag()));
        var p=saved.activePrisoners().get(0);
        assertTrue(saved.managedSentence(p));assertTrue(saved.awaitsIntake(p));
        saved.expireSentence(p,1000);assertEquals(1,saved.activePrisoners().size());
        var admitted=saved.admit(p,1000);assertNotNull(admitted);
        assertEquals(1100,admitted.sentenceEnd());assertNull(saved.wanted(city,accused));
        assertNull(saved.admit(p,1001));
        saved.expireSentence(admitted,1099);assertEquals(1,saved.activePrisoners().size());
        saved.expireSentence(admitted,1100);assertTrue(saved.activePrisoners().isEmpty());
    }
    @Test void defendantCannotDecideTheirOwnCase(){
        UUID city=UUID.randomUUID(),mayor=UUID.randomUUID(),victim=UUID.randomUUID();
        var data=new KingdomAdministrationData();data.ensureFounder(city,mayor);
        var c=data.observeCrime(city,victim,mayor,"Попытка кражи",1);
        assertFalse(data.decideCase(city,mayor,mayor,Set.of(),c.id(),"Оправдан",0));
    }
}
