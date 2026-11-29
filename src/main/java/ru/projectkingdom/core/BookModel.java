package ru.projectkingdom.core;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/** Stable table of contents for the permanent player Book. */
public final class BookModel {
    public enum Status { ACTIVE, PLACEHOLDER }
    public enum Section {
        PLAYER("Игрок"), FINANCE("Финансы"), STATE("Государство"), WORLD("Мир"), QUESTS("Задания");
        private final String title;
        Section(String title) { this.title = title; }
        public String title() { return title; }
    }
    public record Entry(Section section, Status status, String summary) {
        public Entry { Objects.requireNonNull(section); Objects.requireNonNull(status); Objects.requireNonNull(summary); }
    }
    public record Finance(long bankBalance, long totalCapital) {
        public Finance {
            if (bankBalance < 0 || totalCapital < bankBalance) throw new IllegalArgumentException("invalid finance");
        }
    }
    /** The journal of Avalon as it is shown in the book. */
    public record Quests(int completed, int total) {
        public Quests {
            if (completed < 0 || total < 0 || completed > total) throw new IllegalArgumentException("invalid quests");
        }
    }

    private BookModel() {}

    public static List<Entry> contents(PlayerIdentity player, Finance finance) {
        return contents(player, finance, new Quests(0, 0));
    }

    public static List<Entry> contents(PlayerIdentity player, Finance finance, Quests quests) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(finance, "finance");
        Objects.requireNonNull(quests, "quests");
        return Arrays.asList(
                new Entry(Section.PLAYER, Status.ACTIVE, player.characterId().value().toString()),
                new Entry(Section.FINANCE, Status.ACTIVE, finance.bankBalance() + " / " + finance.totalCapital()),
                new Entry(Section.STATE, Status.ACTIVE, "Гражданство и должности"),
                new Entry(Section.WORLD, Status.ACTIVE, "Карты"),
                new Entry(Section.QUESTS, Status.ACTIVE,
                        quests.completed() + " / " + quests.total()));
    }
}
