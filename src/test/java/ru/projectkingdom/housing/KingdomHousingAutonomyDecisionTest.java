package ru.projectkingdom.housing;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Решение автономии жителя: постоянное жильё, дом, койка таверны или ожидание.
 *
 * <p>Житель таверны продолжает искать постоянный дом, но никогда не занимает
 * вторую койку: одна койка принадлежит одному жителю.
 */
final class KingdomHousingAutonomyDecisionTest {

    @Test void residentWithAPermanentHomeIsLeftAlone() {
        assertEquals(KingdomHousingAutonomy.Intent.KEEP,
                KingdomHousingAutonomy.decide(true, false, true, true));
        assertEquals(KingdomHousingAutonomy.Intent.KEEP,
                KingdomHousingAutonomy.decide(true, false, false, false));
    }

    @Test void residentOfTheTavernMovesIntoAHouseWhenOneIsFree() {
        assertEquals(KingdomHousingAutonomy.Intent.HOUSE,
                KingdomHousingAutonomy.decide(true, true, true, false),
                "житель таверны переезжает в дом");
    }

    @Test void residentOfTheTavernNeverTakesASecondBunk() {
        assertEquals(KingdomHousingAutonomy.Intent.WAIT,
                KingdomHousingAutonomy.decide(true, true, false, true),
                "у жителя таверны уже есть койка");
    }

    @Test void residentWithoutAPlaceTakesABunkOfTheTavern() {
        assertEquals(KingdomHousingAutonomy.Intent.BUNK,
                KingdomHousingAutonomy.decide(false, false, false, true));
    }

    @Test void residentWithoutAPlaceAndWithoutABunkWaits() {
        assertEquals(KingdomHousingAutonomy.Intent.WAIT,
                KingdomHousingAutonomy.decide(false, false, false, false));
    }

    @Test void aFreeHouseIsAlwaysPreferredOverTheTavern() {
        assertEquals(KingdomHousingAutonomy.Intent.HOUSE,
                KingdomHousingAutonomy.decide(false, false, true, true));
    }
}
