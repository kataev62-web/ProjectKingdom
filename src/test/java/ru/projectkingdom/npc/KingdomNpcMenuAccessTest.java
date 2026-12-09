package ru.projectkingdom.npc;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;

/**
 * The management window of a resident.
 *
 * <p>The window must offer the access to the profession, to the labour
 * contract, to the wage, to the working inventory, to the housing, to the
 * money and to the needs. No button may disappear and no label may overlap.
 */
final class KingdomNpcMenuAccessTest {

    private static String source() throws Exception {
        return Files.readString(Path.of("src/main/java/ru/projectkingdom/npc/KingdomNpcMenu.java"));
    }

    @Test void theWindowOffersEveryAccess() throws Exception {
        String menu = source();
        assertTrue(menu.contains("ЖИЛЬЁ И ЛИЧНЫЙ СУНДУК"), "the housing and the personal chest");
        assertTrue(menu.contains("ПРОФЕССИЯ И СПОСОБНОСТИ"), "the profession and the abilities");
        assertTrue(menu.contains("ТРУДОВОЙ ДОГОВОР"), "the labour contract");
        assertTrue(menu.contains("ЗАРПЛАТА"), "the wage");
        assertTrue(menu.contains("РАБОЧИЙ ИНВЕНТАРЬ"), "the working inventory");
        assertTrue(menu.contains("ФИНАНСЫ И КОШЕЛЁК"), "the finances and the purse");
        assertTrue(menu.contains("ПОТРЕБНОСТИ"), "the needs");
    }

    @Test void theNeedsShowTheHungerTheThirstAndTheRest() throws Exception {
        String menu = source();
        assertTrue(menu.contains("KingdomResidentNeedsView.summary(w)"));
        assertTrue(menu.contains("KingdomResidentNeedsView.tooltip(title)"));
    }

    @Test void theLegacyFundDoesNotOverwriteTheEnterprise() throws Exception {
        String menu = source();
        assertFalse(menu.contains("Старый фонд зарплат"),
                "the legacy reserve belongs to the finances, not to a slot of the enterprise");
        assertTrue(menu.contains("icon(16, Items.BARREL, enterpriseText(w))"),
                "the enterprise is always visible");
    }

    @Test void theContractButtonIsAlwaysVisible() throws Exception {
        String menu = source();
        assertTrue(menu.contains("icon(19, hireItem(w, owned), hireText(w, owned))"),
                "the button of the contract never disappears");
        assertTrue(menu.contains("УВОЛИТЬ жителя: доступно только работодателю"));
        assertTrue(menu.contains("ЖИТЕЛЬ НЕСОВЕРШЕННОЛЕТНИЙ"));
    }

    @Test void noSlotIsOutOfTheWindow() throws Exception {
        String menu = source();
        assertTrue(menu.contains("if (slot < 0 || slot >= 27) return;"),
                "a negative slot is never written");
        assertFalse(menu.contains("icon(-"), "no negative slot is ever written");
    }
}
