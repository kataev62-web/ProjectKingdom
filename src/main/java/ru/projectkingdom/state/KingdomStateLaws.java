package ru.projectkingdom.state;

import java.util.Locale;

/**
 * Настраиваемые законы государства.
 *
 * <p>Закон хранится строкой: у каждого закона своя небольшая область
 * значений, но формат хранения общий, чтобы новый закон не требовал
 * изменения формата сохранения. Пустое значение означает «закон не задан» и
 * трактуется как значение по умолчанию.
 *
 * <p>Законы не содержат правил наказаний и не отменяют законы других
 * государств: они регулируют только собственную территорию государства.
 */
public final class KingdomStateLaws {
    private KingdomStateLaws() {}

    /** Способы использования земли. */
    public enum LandUse { OPEN, RESTRICTED, CLOSED }
    /** Порядок получения гражданства. */
    public enum Citizenship { OPEN, BY_OFFICE, CLOSED }
    /** Порядок торговли на территории государства. */
    public enum Trade { OPEN, RESTRICTED, CLOSED }
    /** Кто распоряжается административными полномочиями. */
    public enum AdminPowers { RULER_ONLY, DELEGATED, OFFICE_ONLY }
    /** Режим защиты собственности. */
    public enum PropertyProtection { STRICT, STANDARD, OPEN }

    /** Закон государства. */
    public enum Law {
        LAND_USE("Землепользование", LandUse.OPEN),
        TAXATION("Налогообложение", "0"),
        CITIZENSHIP("Гражданство", Citizenship.OPEN),
        TRADE("Торговля", Trade.OPEN),
        ADMIN_POWERS("Административные полномочия", AdminPowers.RULER_ONLY),
        PROPERTY_PROTECTION("Защита собственности", PropertyProtection.STANDARD);

        private final String title;
        private final String fallback;

        Law(String title, Object fallback) {
            this.title = title;
            this.fallback = fallback instanceof Enum<?> constant
                    ? constant.name() : String.valueOf(fallback);
        }

        public String title() { return title; }
        /** Значение по умолчанию, когда закон ещё не задан. */
        public String fallback() { return fallback; }

        /** Проверяет значение закона: неизвестное значение не принимается. */
        public boolean accepts(String value) {
            if (value == null) return false;
            String normalized = value.strip();
            if (normalized.isEmpty()) return false;
            return switch (this) {
                case LAND_USE -> parse(LandUse.class, normalized) != null;
                case CITIZENSHIP -> parse(Citizenship.class, normalized) != null;
                case TRADE -> parse(Trade.class, normalized) != null;
                case ADMIN_POWERS -> parse(AdminPowers.class, normalized) != null;
                case PROPERTY_PROTECTION -> parse(PropertyProtection.class, normalized) != null;
                case TAXATION -> isRate(normalized);
            };
        }

        /** Приводит значение к каноническому виду или возвращает значение по умолчанию. */
        public String normalize(String value) {
            if (value == null || value.isBlank()) return fallback;
            String normalized = value.strip();
            if (!accepts(normalized)) return fallback;
            return switch (this) {
                case LAND_USE -> parse(LandUse.class, normalized).name();
                case CITIZENSHIP -> parse(Citizenship.class, normalized).name();
                case TRADE -> parse(Trade.class, normalized).name();
                case ADMIN_POWERS -> parse(AdminPowers.class, normalized).name();
                case PROPERTY_PROTECTION -> parse(PropertyProtection.class, normalized).name();
                case TAXATION -> Long.toString(Long.parseLong(normalized));
            };
        }

        private static <E extends Enum<E>> E parse(Class<E> type, String value) {
            try {
                return Enum.valueOf(type, value.toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException invalid) {
                return null;
            }
        }

        private static boolean isRate(String value) {
            try {
                long rate = Long.parseLong(value);
                return rate >= 0 && rate <= 1000;
            } catch (NumberFormatException invalid) {
                return false;
            }
        }
    }
}
