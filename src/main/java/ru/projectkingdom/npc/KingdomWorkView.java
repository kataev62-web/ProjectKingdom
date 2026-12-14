package ru.projectkingdom.npc;

import java.util.List;

/**
 * The snapshot of the work of a resident for the menus of Kingdom.
 *
 * <p>The menu reads a snapshot and never the world: the snapshot is plain
 * data that may be shown, cached and compared. Every change of the work goes
 * through the server, which checks the rights and the invariants again: a
 * button of a menu is never an authorisation.
 *
 * <p>The snapshot is the port of the view layer of MineColonies: the state
 * that the menu shows is separated from the code that changes it, and the
 * server sends the fresh state when the menu asks for it.
 */
public record KingdomWorkView(
    /** The number of the resident in the register of Kingdom. */
    int workerId,
    /** The real name of the resident. */
    String name,
    /** The identifier of the profession. */
    String profession,
    /** The Russian name of the profession. */
    String professionTitle,
    /** The state of the work cycle and its reason. */
    KingdomWorkState state,
    /** The Russian reason of the state. */
    String status,
    /** Whether the resident rests or eats right now. */
    boolean resting,
    /** The energy of the resident, 0..100. */
    int energy,
    /** The hunger of the resident, 0..100. */
    int hunger,
    /** The number of the shifts of the resident. */
    int workdays,
    /** The experience of the skill of the resident. */
    int skillXp,
    /** The kind of the enterprise of the resident, empty when he has none. */
    String enterpriseKind,
    /** The name of the owner of the enterprise. */
    String employerName,
    /** The real place of the raw storage, empty when it is not bound. */
    String rawStorage,
    /** The real place of the finished storage, empty when it is not bound. */
    String finishedStorage,
    /** The real reasons that stop the work right now. */
    List<String> problems) {

    public KingdomWorkView {
        problems = problems == null ? List.of() : List.copyOf(problems);
    }

    /** Whether the work of the resident is stopped right now. */
    public boolean blocked() {
        return state == KingdomWorkState.BLOCKED;
    }

    /** The requirements that stop the work: their titles are the causes. */
    private static List<String> problems(List<KingdomNpcRequest> requests, String status) {
        if (requests == null || requests.isEmpty())
            return List.of(status);
        var problems = new java.util.ArrayList<String>();
        for (KingdomNpcRequest request : requests)
            if (request.blocking() && !problems.contains(request.title()))
                problems.add(request.title());
        return problems.isEmpty() ? List.of(status) : List.copyOf(problems);
    }

    /**
     * The snapshot of a resident from his own record.
     *
     * <p>The snapshot never invents anything: the state and the reason come
     * from the automaton of the work cycle, and the numbers come from the
     * record of the resident.
     *
     * @param worker the record of the resident.
     * @param step the step of the automaton of the work cycle.
     * @param enterpriseKind the kind of the enterprise, may be null.
     * @param employerName the name of the owner, may be null.
     * @param rawStorage the place of the raw storage, may be null.
     * @param finishedStorage the place of the finished storage, may be null.
     */
    public static KingdomWorkView of(KingdomNpcData.Worker worker, KingdomWorkMachine.Step step,
                                      String enterpriseKind, String employerName,
                                      String rawStorage, String finishedStorage) {
        return of(worker, step, enterpriseKind, employerName, rawStorage, finishedStorage, List.of());
    }

    /**
     * The snapshot of a resident with the requirements of the resolver.
     *
     * @param requests the requirements of the resident right now.
     */
    public static KingdomWorkView of(KingdomNpcData.Worker worker, KingdomWorkMachine.Step step,
                                      String enterpriseKind, String employerName,
                                      String rawStorage, String finishedStorage,
                                      List<KingdomNpcRequest> requests) {
        if (worker == null) {
            return new KingdomWorkView(0, "", "free", KingdomProfessionRegistry.title("free"),
                KingdomWorkState.IDLE, "Без работы", false, 0, 0, 0, 0, "", null, null, null, List.of());
        }
        String profession = worker.job == null ? "free" : worker.job;
        KingdomWorkState state = step == null ? KingdomWorkState.IDLE : step.state();
        String status = step == null || step.reason() == null || step.reason().isBlank()
            ? state.title() : step.reason();
        return new KingdomWorkView(worker.id, worker.name == null ? "" : worker.name,
            profession, KingdomProfessionRegistry.title(profession), state, status,
            state == KingdomWorkState.REST, worker.energy, worker.hunger,
            (int) worker.workUnits, worker.skillXp,
            enterpriseKind == null ? "" : enterpriseKind,
            employerName == null ? "" : employerName,
            rawStorage == null ? "" : rawStorage,
            finishedStorage == null ? "" : finishedStorage,
            problems(requests, status));
    }
}
