package ru.projectkingdom.quest;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static ru.projectkingdom.quest.AvalonQuestProgress.Status.*;

class AvalonQuestProgressTest {
    @Test void catalogHasUniqueIdsAndEvents() {
        var quests = AvalonQuestCatalog.ALL;
        assertEquals(38, quests.size());
        assertEquals(quests.size(), quests.stream().map(AvalonQuestCatalog.Quest::id).distinct().count());
        assertEquals(quests.size(), quests.stream().map(AvalonQuestCatalog.Quest::event).distinct().count());
        assertEquals(Set.of(AvalonQuestHooks.Fact.values()).stream().map(Enum::name).collect(java.util.stream.Collectors.toSet()),
                quests.stream().map(AvalonQuestCatalog.Quest::event).collect(java.util.stream.Collectors.toSet()));
    }
    @Test void progressIsIdempotentAndOutOfOrder() {
        var p = new AvalonQuestProgress();
        assertEquals(AVAILABLE,p.status("arrival"));
        assertEquals(LOCKED,p.status("wage"));
        assertTrue(p.record("WAGE_PAID"));
        assertFalse(p.record("WAGE_PAID"));
        assertEquals(LOCKED,p.status("wage"));
        for (String event : List.of("TAVERN_VISIT","JOB_BOARD","EMPLOYED","WORK_ACCEPTED")) assertTrue(p.record(event));
        assertEquals(COMPLETED,p.status("wage"));
        assertEquals(AVAILABLE,p.status("farm"));
    }
    @Test void optionalCareerDoesNotRequireSalaryOrJob() {
        var p = new AvalonQuestProgress();
        p.record("TAVERN_VISIT"); p.record("LAND_RENT"); p.record("SETTLEMENT_FOUNDED");
        assertEquals(COMPLETED,p.status("settlement"));
        assertEquals(AVAILABLE,p.status("board"));
        assertEquals(LOCKED,p.status("job"));
        assertEquals(LOCKED,p.status("wage"));
    }
    @Test void saveRestoreAndUnknownEvents() {
        var p = new AvalonQuestProgress();
        assertFalse(p.record("FAKE_MONEY")); assertFalse(p.record(null));
        p.record("TAVERN_VISIT"); p.record("WALLET_OPENED");
        var loaded = new AvalonQuestProgress(p.facts());
        assertEquals(p.entries(),loaded.entries());
        assertEquals(LOCKED,new AvalonQuestProgress().status("wallet"));
        assertThrows(IllegalArgumentException.class, () -> p.status("invalid"));
    }
    @Test void militaryAndTransportRequireVerifiedFacts() {
        var p = new AvalonQuestProgress(List.of("TAVERN_VISIT"));
        assertEquals(38, p.entries().size());
        for (String id : List.of("cargo", "port", "military"))
            assertEquals(AVAILABLE, p.status(id));
        assertEquals(LOCKED,p.status("patrol"));
        assertEquals(AVAILABLE, p.status("farm"));
        // A later integrated server subsystem may report an actually verified fact.
        assertTrue(p.record("MILITARY_ENLISTED"));
        assertEquals(COMPLETED, p.status("military"));
        assertEquals(AVAILABLE, p.status("patrol"));
    }
    @Test void onlyRealWageEventCompletesWage() {
        var p = new AvalonQuestProgress(List.of("TAVERN_VISIT","JOB_BOARD","EMPLOYED","WORK_ACCEPTED"));
        assertEquals(AVAILABLE,p.status("wage"));
        assertFalse(p.record("WAGE_PROMISED"));
        assertEquals(AVAILABLE,p.status("wage"));
        assertTrue(p.record("WAGE_PAID"));
        assertEquals(COMPLETED,p.status("wage"));
    }
}
