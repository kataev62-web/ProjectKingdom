package ru.projectkingdom.npc;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.npc.Villager;
import ru.projectkingdom.enterprise.*;

/** An appointed manager acts only under a mandate signed by the current owner. */
public final class KingdomEnterpriseManagerBehavior {
    private KingdomEnterpriseManagerBehavior() {}
    public static boolean authorize(MinecraftServer server, UUID owner, UUID enterprise,
                                    long payrollLimit, long dailyWage, int headcount) {
        if (server == null || !KingdomEnterpriseManagerData.get(server).isOwner(server, owner, enterprise)) return false;
        UUID manager = KingdomEnterpriseManagerData.get(server).managerOf(enterprise);
        if (manager == null) return false;
        try {
            KingdomResidentAutonomyData.get(server).mandate(enterprise,
                    new KingdomResidentAutonomyData.Mandate(owner, manager, payrollLimit, dailyWage, headcount));
            return true;
        } catch (IllegalArgumentException invalid) { return false; }
    }
    public static boolean revoke(MinecraftServer server, UUID owner, UUID enterprise) {
        if (server == null || !KingdomEnterpriseManagerData.get(server).isOwner(server, owner, enterprise)) return false;
        KingdomResidentAutonomyData.get(server).mandate(enterprise, null); return true;
    }
    static boolean canHire(int used, int target, long payroll, long wage, long budget, long cash) {
        return used < target && payroll >= 0 && wage > 0 && budget >= wage && cash >= wage
                && payroll <= budget - wage && payroll <= cash - wage;
    }

    /**
     * The vacancies the resident has really asked for.
     *
     * <p>The request of a resident is a real record, not a guess: the manager
     * hires the resident for the place it asked for.
     */
    static java.util.Set<String> appliedVacancies(MinecraftServer server, UUID resident) {
        java.util.Set<String> targets = new java.util.HashSet<>();
        if (server == null || resident == null) return targets;
        for (var goal : KingdomResidentDevelopment.get(server).goalsOf(resident))
            if ("vacancy".equals(goal.kind()) && goal.target() != null) targets.add(goal.target());
        return targets;
    }
    /** One candidate per scheduled resident. Neither a player owner nor an unloaded NPC is impersonated. */
    public static boolean offerJob(MinecraftServer server, ServerLevel level, KingdomNpcData.Worker candidate) {
        if (candidate.ageYears < 18 || candidate.employer != null || candidate.contractPaused) return false;
        var firms = KingdomEnterpriseData.get(server); var payroll = KingdomEnterprisePayrollData.get(server);
        var applied = appliedVacancies(server, candidate.entityId);
        for (var vacancy : KingdomResidentLife.vacancies(server, candidate)) {
            // A resident that has really asked for a place gets exactly that
            // place; a resident without a request takes the best offer.
            if (!applied.isEmpty() && !applied.contains(vacancy.enterprise() + ":" + vacancy.job())
                    && !applied.contains(vacancy.enterprise().toString())) continue;
            var mandate = KingdomResidentAutonomyData.get(server).mandate(vacancy.enterprise());
            if (mandate == null || !mandate.owner().equals(firms.find(vacancy.enterprise()).owner())) continue;
            var managers = KingdomEnterpriseManagerData.get(server);
            if (!mandate.manager().equals(managers.managerOf(vacancy.enterprise()))
                    || !managers.mayAct(server, mandate.manager(), vacancy.enterprise())) continue;
            var entity = level.getEntity(mandate.manager());
            if (!(entity instanceof Villager manager) || !manager.isAlive()) continue;
            long committed = 0; int used = 0; boolean unsafe = false;
            for (var contract : payroll.all()) {
                // A resident with an existing active job or unpaid liability cannot silently change firms.
                if (contract.worker().equals(candidate.entityId) && (contract.active() || contract.owed() > 0)) { unsafe = true; break; }
                if (!contract.enterprise().equals(vacancy.enterprise())) continue;
                try {
                    committed = Math.addExact(committed, contract.owed());
                    if (contract.active()) { used++; committed = Math.addExact(committed, contract.dailyCopper()); }
                } catch (ArithmeticException overflow) { unsafe = true; break; }
            }
            if (unsafe) continue;
            var cash = EnterpriseAccessService.snapshot(level, firms, vacancy.enterprise(), EnterpriseBindingRole.CASHBOX);
            if (cash.status() != EnterpriseAccessService.Status.BOUND_AVAILABLE) continue;
            long funded = Math.min(firms.find(vacancy.enterprise()).cash(), KingdomPhysicalCash.value(cash.container()));
            if (!canHire(used, mandate.workers(), committed, mandate.offeredDailyWage(), mandate.dailyPayrollLimit(), funded)) continue;
            // The mandate hire is autonomous: the trade of the resident is never
            // rewritten here and a resident of another trade is refused.
            if (KingdomLivingWorldService.hire(server, mandate.manager(), vacancy.enterprise(), candidate.entityId,
                    mandate.offeredDailyWage(), false).accepted()) return true;
        }
        return false;
    }
    /** Uses the existing real-lot, duplicate-safe internal supply coordinator. No external unfunded orders. */
    public static void inspectStock(MinecraftServer server, ServerLevel level, KingdomNpcData.Worker worker) {
        if (KingdomNpcData.get(server).all().size() > 512) return;
        var plan = KingdomNpcWorkshopData.get(server).plan(worker.entityId);
        if (plan == null || !worker.hasSource) return;
        UUID managerId = KingdomEnterpriseManagerData.get(server).managerOf(plan.enterprise());
        var mandate = KingdomResidentAutonomyData.get(server).mandate(plan.enterprise());
        var firm = KingdomEnterpriseData.get(server).find(plan.enterprise());
        if (mandate == null || firm == null || !mandate.owner().equals(firm.owner()) || !mandate.manager().equals(managerId)
                || !KingdomEnterpriseManagerData.get(server).mayAct(server, managerId, plan.enterprise())
                || !(level.getEntity(managerId) instanceof Villager manager) || !manager.isAlive()) return;
        BlockPos source = new BlockPos(worker.sourceX, worker.sourceY, worker.sourceZ);
        if (!level.hasChunkAt(source)) return;
        var container = KingdomContainerAccess.resolve(level, source);
        if (container != null) KingdomEnterpriseInternalSupply.request(level, worker, plan, container);
    }
}
