package ru.projectkingdom.npc.compat;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TownsteadNativeSystemPolicyTest {
    @Test void employmentDoesNotFreezeNeedsOrPersonalLife() {
        for (String system : new String[]{"hunger", "thirst", "fatigue", "temperature", "clothing",
                "roots", "reactions", "conversation", "family"}) {
            assertFalse(TownsteadNpcCompatibility.deferNativeSystem(system, true, true), system);
        }
        assertFalse(TownsteadNpcCompatibility.deferNativeSystem(null, true, true));
        assertTrue(TownsteadNpcCompatibility.deferNativeSystem("work", true, false));
        assertTrue(TownsteadNpcCompatibility.deferNativeSystem("careers", true, false));
    }
    @Test void unemployedUncontrolledResidentsKeepNativeCareers() {
        assertFalse(TownsteadNpcCompatibility.deferNativeSystem("work", false, false));
        assertFalse(TownsteadNpcCompatibility.deferNativeSystem("careers", false, false));
        assertTrue(TownsteadNpcCompatibility.deferNativeSystem("work", false, true));
    }
}
