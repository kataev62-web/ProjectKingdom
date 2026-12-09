package ru.projectkingdom.core;

/** Index math shared by the client journal and regression tests. */
public final class QuestJournalPages {
    public static final int PAGE_SIZE = 8;
    private QuestJournalPages() {}
    public static int pageCount(int count) {
        return count <= 0 ? 1 : 1 + (count - 1) / PAGE_SIZE;
    }
    public static int clamp(int page, int count) {
        return Math.max(0, Math.min(page, pageCount(count) - 1));
    }
    public static int start(int page, int count) {
        return clamp(page, count) * PAGE_SIZE;
    }
    public static int end(int page, int count) {
        return (int)Math.min(Math.max(0, count), (long)start(page, count) + PAGE_SIZE);
    }
}
