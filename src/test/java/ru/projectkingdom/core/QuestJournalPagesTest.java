package ru.projectkingdom.core;

import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.stream.IntStream;
import static org.junit.jupiter.api.Assertions.*;

class QuestJournalPagesTest {
    @Test void all33EntriesAreReachableExactlyOnce() {
        var seen = new ArrayList<Integer>();
        for (int page = 0; page < QuestJournalPages.pageCount(33); page++)
            for (int i = QuestJournalPages.start(page, 33); i < QuestJournalPages.end(page, 33); i++)
                seen.add(i);
        assertEquals(IntStream.range(0, 33).boxed().toList(), seen);
        assertEquals(5, QuestJournalPages.pageCount(33));
    }
    @Test void emptyAndOutOfBoundsPagesAreSafe() {
        assertEquals(0, QuestJournalPages.end(99, 0));
        assertEquals(0, QuestJournalPages.start(-3, 33));
        assertEquals(32, QuestJournalPages.start(99, 33));
        assertEquals(33, QuestJournalPages.end(99, 33));
    }
}
