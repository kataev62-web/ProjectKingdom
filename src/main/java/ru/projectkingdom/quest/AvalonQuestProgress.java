package ru.projectkingdom.quest;

import java.util.*;
import static ru.projectkingdom.quest.AvalonQuestCatalog.*;

/** Чистая модель журнала, не выдаёт деньги, предметы или права. */
public final class AvalonQuestProgress {
    public enum Status { LOCKED, AVAILABLE, COMPLETED }
    public record Entry(Quest quest, Status status, String reward) {}
    private static final Set<String> EVENTS = new HashSet<>();
    // Army and transport are not released in wave 1. Preserve existing verified facts,
    // but do not advertise unimplemented activities as available.
    private static final Set<String> DEFERRED = Set.of("cargo", "port", "military", "patrol");
    private static final Set<String> CONTRACTS = Set.of("cargo","port","patrol","smith","pottery","bread","mine","farm","herd","wood");
    static { for (Quest q : ALL) EVENTS.add(q.event()); }
    private final Set<String> facts = new HashSet<>();

    public AvalonQuestProgress() {}
    public AvalonQuestProgress(Collection<String> savedFacts) {
        for (String fact : savedFacts) record(fact);
    }
    /** Вызывается исключительно после подтверждения факта серверной системой. */
    public boolean record(String event) {
        return event != null && EVENTS.contains(event) && facts.add(event);
    }
    public Set<String> facts() { return Set.copyOf(facts); }
    public Status status(String id) {
        Quest q = find(id);
        if (q == null) throw new IllegalArgumentException("Неизвестное задание: " + id);
        if (!q.prerequisite().isEmpty() && status(q.prerequisite()) != Status.COMPLETED) return Status.LOCKED;
        if (facts.contains(q.event())) return Status.COMPLETED;
        return DEFERRED.contains(q.id()) ? Status.LOCKED : Status.AVAILABLE;
    }
    public List<Entry> entries() {
        return ALL.stream().map(q -> new Entry(q, status(q.id()), reward(q))).toList();
    }
    private static String reward(Quest q) {
        if (q.id().equals("wage")) return "Фактически полученная зарплата работодателя";
        if (q.id().equals("rest")) return "Ночлег при наличии свободной кровати";
        if (q.id().equals("meal")) return "Простая пища и вода из запасов";
        if (CONTRACTS.contains(q.id())) return "Отметка за сдачу; оплата только по действующему договору из кассы заказчика или казны";
        return "Отметка в журнале; без дополнительных монет";
    }
}
