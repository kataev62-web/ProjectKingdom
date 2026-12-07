package ru.projectkingdom.npc;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The needs of a resident as the player sees them.
 *
 * <p>Every line is short enough for one row of the window, the lines of one
 * resident never repeat themselves and the order is stable.
 */
public final class KingdomResidentNeedsView {
    private KingdomResidentNeedsView() {}

    /** The width of one line of the window. */
    public static final int WIDTH = 32;

    /**
     * The needs of a resident, one short line per need.
     *
     * <p>The lines are unique: a need that repeats the text of another one is
     * dropped instead of being printed twice.
     */
    public static List<String> lines(KingdomNpcData.Worker worker) {
        Set<String> unique = new LinkedHashSet<>();
        if (worker == null) {
            unique.add("Житель не найден");
            return List.copyOf(unique);
        }
        unique.add("Сытость: " + worker.hunger + "/100");
        unique.add("Жажда: " + worker.thirst + "/100");
        unique.add("Энергия: " + worker.energy + "/100");
        unique.add("Настроение: " + worker.morale + "/100");
        unique.add("Безопасность: " + worker.safety + "/100");
        unique.add("Питание: " + KingdomNpcNutrition.quality(worker) + "%");
        return List.copyOf(unique);
    }

    /**
     * The needs of a resident as one block of text.
     *
     * <p>Every line is wrapped, so that no line of the window is longer than
     * the width of the window.
     */
    public static String summary(KingdomNpcData.Worker worker) {
        List<String> parts = new ArrayList<>();
        for (String line : lines(worker)) parts.add(wrap(line, WIDTH));
        return String.join("\n", parts);
    }

    /**
     * The tooltip of one icon of the window.
     *
     * <p>Every line fits the width of the window, no line repeats itself and
     * the parts of the title never overlap each other.
     */
    public static String tooltip(String title) {
        List<String> lines = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        if (title == null) return "";
        for (String part : title.split("\\s*[|\\n]\\s*")) {
            if (part.isBlank()) continue;
            for (String line : wrap(part, WIDTH).split("\n")) {
                String text = line.strip();
                if (text.isEmpty()) continue;
                if (seen.add(text)) lines.add(text);
            }
        }
        return String.join("\n", lines);
    }

    /**
     * Wraps a text into lines of the given width.
     *
     * <p>A word longer than the width is cut, so that no line ever grows
     * beyond the window.
     */
    public static String wrap(String text, int width) {
        if (text == null || text.isBlank()) return "";
        int limit = Math.max(8, width);
        StringBuilder out = new StringBuilder();
        StringBuilder line = new StringBuilder();
        for (String word : text.split("\\s+")) {
            if (word.isEmpty()) continue;
            String piece = word;
            while (piece.length() > limit) {
                if (line.length() > 0) {
                    out.append(line).append('\n');
                    line.setLength(0);
                }
                out.append(piece, 0, limit).append('\n');
                piece = piece.substring(limit);
            }
            if (line.length() > 0 && line.length() + 1 + piece.length() > limit) {
                out.append(line).append('\n');
                line.setLength(0);
            }
            if (line.length() > 0) line.append(' ');
            line.append(piece);
        }
        if (line.length() > 0) out.append(line);
        return out.toString();
    }
}
