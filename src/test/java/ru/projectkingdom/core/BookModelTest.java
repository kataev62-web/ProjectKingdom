package ru.projectkingdom.core;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class BookModelTest {
    private static PlayerIdentity player() {
        return PlayerIdentity.create(new IdentityIds.AccountId("account"), UUID.randomUUID());
    }

    @Test void bookAlwaysHasFiveStableSections() {
        var entries = BookModel.contents(player(), new BookModel.Finance(120, 450));
        assertEquals(5, entries.size());
        assertArrayEquals(BookModel.Section.values(), entries.stream().map(BookModel.Entry::section).toArray(BookModel.Section[]::new));
    }

    @Test void financeIsCombinedAndTheQuestJournalIsLive() {
        var entries = BookModel.contents(player(), new BookModel.Finance(120, 450));
        assertEquals(BookModel.Status.ACTIVE, entries.get(1).status());
        assertEquals("120 / 450", entries.get(1).summary());
        assertEquals(BookModel.Status.ACTIVE, entries.get(2).status());
        assertEquals(BookModel.Status.ACTIVE, entries.get(3).status());
        // The journal of Avalon is connected, so the section is no longer a placeholder.
        assertEquals(BookModel.Status.ACTIVE, entries.get(4).status());
    }

    @Test void theQuestSectionShowsHowMuchIsDone() {
        var entries = BookModel.contents(player(), new BookModel.Finance(120, 450), new BookModel.Quests(7, 33));
        assertEquals("7 / 33", entries.get(4).summary());
    }

    @Test void financeCannotClaimLessCapitalThanBankBalance() {
        assertThrows(IllegalArgumentException.class, () -> new BookModel.Finance(10, 9));
    }
}
