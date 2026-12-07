package ru.projectkingdom.npc;

import java.util.Locale;

/**
 * The profession of a resident changes only by the explicit will of the owner.
 *
 * <p>An autonomous hire under the mandate of an enterprise never rewrites the
 * profession of a resident: a miner stays a miner and is not turned into a
 * builder. A resident without a trade yet receives the first one; a resident
 * with a trade keeps it until the owner decides otherwise.
 *
 * <p>The self-defence of a resident is a temporary state: it never changes the
 * profession of the resident.
 */
public final class KingdomProfessionPolicy {
    private KingdomProfessionPolicy() {}

    /** The profession of a resident without a trade. */
    public static final String NO_PROFESSION = "free";

    /** Reason of a refused hire: the trade of the resident is another one. */
    public static final String MISMATCH = "PROFESSION_MISMATCH";

    /**
     * The profession the resident must have for the contract.
     *
     * @param currentJob the profession the resident has now.
     * @param requestedJob the profession of the workplace.
     * @param explicit whether the owner acts explicitly. A mandate hire of an
     *        appointed manager is not explicit and never rewrites the trade of
     *        the resident; only a resident without a trade receives the first
     *        one.
     */
    public static String resolveJob(String currentJob, String requestedJob, boolean explicit) {
        String current = normalize(currentJob);
        String requested = normalize(requestedJob);
        if (explicit) return requested;
        if (hasProfession(current)) return current;
        return requested;
    }

    /**
     * Whether the resident already has another trade than the workplace asks for.
     *
     * <p>Such a hire is refused: the trade of a working resident is never
     * rewritten by an autonomous decision.
     */
    public static boolean conflicts(String currentJob, String requestedJob) {
        String current = normalize(currentJob);
        String requested = normalize(requestedJob);
        return hasProfession(current) && !current.equals(requested);
    }

    /** The temporary self-defence of a resident keeps the trade of the resident. */
    public static String afterTemporaryDefense(String job) {
        return job == null ? NO_PROFESSION : job;
    }

    /** Whether the identifier is a registered profession. */
    public static boolean known(String job) {
        if (job == null || job.isBlank()) return false;
        return KingdomProfessionRegistry.known(normalize(job));
    }

    /** The canonical identifier of a profession, "free" for an empty one. */
    public static String normalizeJob(String job) {
        return normalize(job);
    }

    /** Whether the resident already has a trade of its own. */
    public static boolean hasProfession(String job) {
        return !NO_PROFESSION.equals(normalize(job));
    }

    private static String normalize(String job) {
        if (job == null || job.isBlank()) return NO_PROFESSION;
        return job.trim().toLowerCase(Locale.ROOT);
    }
}
