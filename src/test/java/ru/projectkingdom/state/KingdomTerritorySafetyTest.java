package ru.projectkingdom.state;

import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class KingdomTerritorySafetyTest {
    private final UUID attacker = UUID.randomUUID();
    private final UUID defender = UUID.randomUUID();
    private final UUID neutral = UUID.randomUUID();

    @Test void onlyMemberOfTheEnemyStateGetsWarException() {
        assertTrue(KingdomTerritorySafety.isEnemyCombatant(attacker, defender,
                (left, right) -> left.equals(attacker) && right.equals(defender)));
    }

    @Test void warBetweenOtherStatesDoesNotExposeCivilians() {
        assertFalse(KingdomTerritorySafety.isEnemyCombatant(neutral, defender,
                (left, right) -> left.equals(attacker) && right.equals(defender)));
    }

    @Test void neutralOrUnaffiliatedAttackersNeverPassWarException() {
        assertFalse(KingdomTerritorySafety.isEnemyCombatant(null, defender, (left, right) -> true));
        assertFalse(KingdomTerritorySafety.isEnemyCombatant(neutral, defender, (left, right) -> false));
        assertFalse(KingdomTerritorySafety.isEnemyCombatant(defender, defender, (left, right) -> true));
    }
}
