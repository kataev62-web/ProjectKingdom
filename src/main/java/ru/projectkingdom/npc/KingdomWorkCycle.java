package ru.projectkingdom.npc;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.npc.Villager;

/**
 * The state of the work cycle of a resident in the world.
 *
 * <p>The automaton of the work cycle knows nothing about the professions: it
 * asks what the resident really has and returns the state and the reason.
 * This class gathers that truth from the world: the goods of the enterprise in
 * the bag, the tool in the hands, the storage of the enterprise and the real
 * reason of its refusal.
 *
 * <p>The profession stays the master of its own work: the cycle reports the
 * physical part of the work, the profession reports what it does.
 */
public final class KingdomWorkCycle {
    private KingdomWorkCycle() {}

    /**
     * The step of the work cycle of the resident right now.
     *
     * @param level the world of the resident.
     * @param npc the resident itself.
     * @param worker the record of the resident.
     * @return the step with its reason, null when there is no data.
     */
    public static KingdomWorkMachine.Step step(ServerLevel level, Villager npc,
                                                KingdomNpcData.Worker worker) {
        if (level == null || npc == null || worker == null) return null;
        var facts = new KingdomWorkMachine.Facts();
        facts.rest(worker.energy < 25 || worker.hunger < 30);
        facts.cargo(KingdomProfessionWork.hasDeliverable(worker));
        facts.tool(!worker.fieldTool.isEmpty());
        // The requirement of the resolver is the one true reason of the stop:
        // the sign, the window and the state of the cycle never disagree.
        var blocker=KingdomNpcRequests.blocking(KingdomNpcRequests.of(level,npc,worker));
        if (blocker!=null) {
            facts.blocked(blocker.title());
        } else if (worker.fieldTool.isEmpty()) {
            // The storage is only asked when the resident needs it: the access
            // of a storage is repaired on the first use, and the repair writes.
            var raw = KingdomWorkerWarehouse.raw(level, worker);
            if (!raw.ok()) facts.storageProblem(KingdomWorkerWarehouse.message(raw.problem()));
        }
        var finished = KingdomWorkerWarehouse.finished(level, worker);
        facts.atStorage(finished.ok() && KingdomWorkerWarehouse.inReach(npc, finished.pos()));
        // The material and the workplace belong to the profession: the cycle
        // reports the physical part of the work, and the profession reports
        // what it does with it.
        facts.material(true);
        facts.atWorkSite(atWorkSite(npc, worker));
        facts.workable(true);
        return KingdomWorkMachine.step(KingdomWorkState.WORK, facts.context());
    }

    /**
     * Whether the resident stands at the place of its work.
     *
     * <p>A profession with a workstation knows where it must stand: the
     * resident is at its place when it is near that machine. A profession
     * without a workstation chooses the place itself, the forest or the
     * mine, and the cycle does not judge it.</p>
     */
    private static boolean atWorkSite(Villager npc, KingdomNpcData.Worker worker) {
        if (npc == null || worker == null || !worker.hasWorkstation) return true;
        double x = worker.workX + 0.5;
        double y = worker.workY + 0.5;
        double z = worker.workZ + 0.5;
        return npc.distanceToSqr(x, y, z) <= 16.0;
    }
}
