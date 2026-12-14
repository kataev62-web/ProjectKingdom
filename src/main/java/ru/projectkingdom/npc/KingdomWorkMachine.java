package ru.projectkingdom.npc;

/**
 * The automaton of the work cycle of a resident.
 *
 * <p>The rules of the automaton are plain data: the state and the reason of
 * the next step are computed from what the resident really has right now.
 * The automaton invents nothing and moves nobody: it only says what the
 * resident does and why the work stops.
 *
 * <p>The transitions are ordered, and the order is the order of the life of
 * the resident: rest and food come first, then the goods that must be
 * delivered, then the tool, then the material, and only then the work
 * itself. A resident that walks keeps its state and waits, so an unfinished
 * walk never looks like a broken work.
 *
 * <p>The machine is the port of the working automaton of MineColonies: the
 * priority of the transitions, the separate life layer and the idempotent
 * walk are taken from there, the code is our own.
 */
public final class KingdomWorkMachine {
    private KingdomWorkMachine() {}

    /** What the resident really has right now. */
    public record Context(
        /** The resident must eat or sleep before the work. */
        boolean needsRest,
        /** The bag of the resident holds the goods of the enterprise. */
        boolean hasCargo,
        /** The resident holds the tool of the enterprise. */
        boolean hasTool,
        /** The workplace can hand over the material of the work. */
        boolean hasMaterial,
        /** The resident stands at the storage of the enterprise. */
        boolean atStorage,
        /** The resident stands at its workplace. */
        boolean atWorkSite,
        /** The work itself can be done right now. */
        boolean workPossible,
        /** Why the storage cannot be used; empty when it can. */
        String storageReason,
        /** Why the work cannot be done; empty when it can. */
        String workReason,
        /** Why the work cannot continue at all; empty when it can. */
        String blockedReason) {

        public Context {
            storageReason = storageReason == null ? "" : storageReason;
            workReason = workReason == null ? "" : workReason;
            blockedReason = blockedReason == null ? "" : blockedReason;
        }

        /** Whether the storage of the enterprise can be used right now. */
        public boolean storageUsable() {
            return storageReason.isBlank();
        }
    }

    /** The facts of the resident, filled step by step. */
    public static final class Facts {
        private boolean needsRest;
        private boolean hasCargo;
        private boolean hasTool;
        private boolean hasMaterial;
        private boolean atStorage;
        private boolean atWorkSite;
        private boolean workPossible;
        private String storageReason = "";
        private String workReason = "";
        private String blockedReason = "";

        public Facts rest(boolean value) { needsRest = value; return this; }
        public Facts cargo(boolean value) { hasCargo = value; return this; }
        public Facts tool(boolean value) { hasTool = value; return this; }
        public Facts material(boolean value) { hasMaterial = value; return this; }
        public Facts atStorage(boolean value) { atStorage = value; return this; }
        public Facts atWorkSite(boolean value) { atWorkSite = value; return this; }
        public Facts workable(boolean value) { workPossible = value; return this; }
        public Facts storageProblem(String reason) { storageReason = reason == null ? "" : reason; return this; }
        public Facts workProblem(String reason) { workReason = reason == null ? "" : reason; return this; }
        public Facts blocked(String reason) { blockedReason = reason == null ? "" : reason; return this; }

        public Context context() {
            return new Context(needsRest, hasCargo, hasTool, hasMaterial,
                atStorage, atWorkSite, workPossible, storageReason, workReason, blockedReason);
        }
    }

    /** One step of the automaton: the state, the reason of it and the wait. */
    public record Step(KingdomWorkState state, String reason, boolean waiting) {
        /** Whether the work is stopped and the reason names the cause. */
        public boolean blocked() {
            return state == KingdomWorkState.BLOCKED;
        }
    }

    /**
     * The next step of the work cycle.
     *
     * @param current the state of the resident right now.
     * @param facts what the resident really has right now.
     * @return the next state with its Russian reason.
     */
    public static Step step(KingdomWorkState current, Context facts) {
        if (facts == null) {
            return new Step(KingdomWorkState.BLOCKED, "Нет данных о работнике", false);
        }
        // The life of the resident comes before the work: a hungry or tired
        // resident rests, and the work waits for him.
        if (facts.needsRest()) {
            return new Step(KingdomWorkState.REST, "Нужен отдых или еда", false);
        }
        // The requirement of the resolver stops the work before the goods: the
        // cause of the stop is the one of the resolver and nothing else.
        if (!facts.blockedReason().isBlank()) {
            return new Step(KingdomWorkState.BLOCKED, facts.blockedReason(), false);
        }
        // The goods of the enterprise never wait: they go to the finished
        // storage first, so the workplace is never blocked by a full bag.
        if (facts.hasCargo()) {
            if (facts.atStorage()) {
                return new Step(KingdomWorkState.DELIVER, "Сдаёт продукцию на склад продукции", false);
            }
            return new Step(KingdomWorkState.DELIVER, "Несёт продукцию на склад продукции", true);
        }
        // The tool of the enterprise is taken from the raw storage.
        if (!facts.hasTool()) {
            if (!facts.storageUsable()) {
                return new Step(KingdomWorkState.BLOCKED, facts.storageReason(), false);
            }
            if (facts.atStorage()) {
                return new Step(KingdomWorkState.TAKE_TOOL, "Берёт инструмент на складе сырья", false);
            }
            return new Step(KingdomWorkState.TO_STORAGE, "Идёт за инструментом на склад сырья", true);
        }
        // The material of the work comes from the same raw storage.
        if (!facts.hasMaterial()) {
            if (!facts.storageUsable()) {
                return new Step(KingdomWorkState.BLOCKED, facts.storageReason(), false);
            }
            if (facts.atStorage()) {
                return new Step(KingdomWorkState.TAKE_TOOL, "Берёт материал на складе сырья", false);
            }
            return new Step(KingdomWorkState.TO_STORAGE, "Идёт за материалом на склад сырья", true);
        }
        // The work itself.
        if (!facts.atWorkSite()) {
            return new Step(KingdomWorkState.TO_WORK, "Идёт к месту работы", true);
        }
        if (!facts.workPossible()) {
            String reason = facts.workReason().isBlank() ? "Работа невозможна" : facts.workReason();
            return new Step(KingdomWorkState.BLOCKED, reason, false);
        }
        // The state of the resident is kept while the work lasts: a worker that
        // is busy does not change its state every tick.
        return new Step(KingdomWorkState.WORK, "Работает", false);
    }
}
