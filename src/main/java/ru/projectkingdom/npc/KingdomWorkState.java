package ru.projectkingdom.npc;

/**
 * The states of the work cycle of a resident.
 *
 * <p>The work of a resident is a cycle and not a chain of ad-hoc checks: the
 * state says what the resident is doing now, and the reason says why the work
 * stops. A resident that walks to its storage keeps the same state and only
 * waits: an unfinished walk is not a failure of the work.
 *
 * <p>The order of the states is the order of the cycle: the goods of the
 * enterprise go to the finished storage first, then the tool and the material
 * are taken from the raw storage, then the work itself is done.
 */
public enum KingdomWorkState {
    /** The resident has no work right now. */
    IDLE("Без работы"),
    /** The resident goes to the raw storage of its enterprise. */
    TO_STORAGE("Идёт на склад сырья"),
    /** The resident takes the tool or the material of its enterprise. */
    TAKE_TOOL("Берёт инструмент на складе сырья"),
    /** The resident goes to its workplace. */
    TO_WORK("Идёт к месту работы"),
    /** The resident does the work of its profession. */
    WORK("Работает"),
    /** The resident carries the goods of its enterprise to the finished storage. */
    DELIVER("Несёт продукцию на склад продукции"),
    /** The resident eats or sleeps. */
    REST("Отдыхает"),
    /** The work cannot continue; the reason names the real cause. */
    BLOCKED("Работа остановлена");

    private final String title;

    KingdomWorkState(String title) {
        this.title = title;
    }

    /** The Russian name of the state, for the operator. */
    public String title() {
        return title;
    }

    /** Whether the state means that the resident is on the way. */
    public boolean walking() {
        return this == TO_STORAGE || this == TO_WORK || this == DELIVER;
    }
}
