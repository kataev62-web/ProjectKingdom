package ru.projectkingdom.engine;

import java.util.LinkedHashMap;
import java.util.Map;

import ru.projectkingdom.engine.proto.AssignWorkPlan;
import ru.projectkingdom.engine.proto.DeliverGoodsPlan;
import ru.projectkingdom.engine.proto.PayWagePlan;
import ru.projectkingdom.engine.proto.Plan;
import ru.projectkingdom.engine.proto.PlanAck;
import ru.projectkingdom.engine.proto.ResourceAmount;

/**
 * Executes the plans of the Kingdom Engine in the physical world.
 *
 * <p>The executor is deliberately strict: a plan is only confirmed when the world really allowed
 * the operation. Every refusal is reported back to the engine with a reason, so that the engine
 * can correct its model instead of assuming a success that never happened.</p>
 *
 * <p>Supported plan kinds: {@code ASSIGN_WORK}, {@code DELIVER_GOODS} and {@code PAY_WAGE}. Every
 * other kind is confirmed as "not executable in this build" instead of being silently ignored.</p>
 */
public final class KingdomEngineExecutor {

    private final KingdomEngineWorld world;

    public KingdomEngineExecutor(KingdomEngineWorld world) {
        this.world = world;
    }

    /** Executes one plan and returns the acknowledgement for the engine. */
    public PlanAck execute(Plan plan) {
        if (plan == null) {
            return rejected("", "empty plan");
        }
        PlanAck.Builder builder = PlanAck.newBuilder()
                .setPlanId(plan.getPlanId())
                .setDedupKey(plan.getDedupKey())
                .setApplied(false)
                .setEngineTick(plan.getIssuedTick());
        switch (plan.getKind()) {
            case PLAN_KIND_ASSIGN_WORK: {
                AssignWorkPlan body = plan.getAssignWork();
                if (!world.residentExists(body.getNpcId())) {
                    return builder.setReason("unknown resident").build();
                }
                if (!world.residentAlive(body.getNpcId())) {
                    return builder.setReason("resident is dead").build();
                }
                if (!body.getRequiredTool().isEmpty() && !world.residentHasTool(body.getNpcId(), body.getRequiredTool())) {
                    return builder.setReason("resident has no " + body.getRequiredTool()).build();
                }
                boolean assigned = world.assignWork(body.getNpcId(), body.getEnterpriseId(),
                        body.getWorkplaceId(), body.getKind(), body.getTaskId());
                if (!assigned) {
                    return builder.setReason("workplace is busy or unknown").build();
                }
                return builder.setApplied(true).setReason("work assigned").build();
            }
            case PLAN_KIND_DELIVER_GOODS: {
                DeliverGoodsPlan body = plan.getDeliverGoods();
                if (!world.residentExists(body.getNpcId()) || !world.residentAlive(body.getNpcId())) {
                    return builder.setReason("carrier is not available").build();
                }
                Map<String, Integer> items = new LinkedHashMap<>();
                for (ResourceAmount amount : body.getResourcesList()) {
                    items.merge(amount.getResource(), Math.max(0, (int) amount.getAmount()), Integer::sum);
                }
                if (items.isEmpty()) {
                    return builder.setReason("nothing to deliver").build();
                }
                Map<String, Integer> missing = world.deliverGoods(body.getNpcId(), body.getFromStorage(),
                        body.getToStorage(), items);
                long moved = 0L;
                for (ResourceAmount amount : body.getResourcesList()) {
                    int missingAmount = missing.getOrDefault(amount.getResource(), 0);
                    moved += Math.max(0L, amount.getAmount() - missingAmount);
                }
                if (moved <= 0L) {
                    return builder.setReason("the storages do not hold the goods").build();
                }
                // The goods are carried by the resident himself: he walks to the
                // source, takes the goods and brings them to the destination.
                return builder.setApplied(true).setReason("the carrier was sent for the goods")
                        .setActualAmount(moved).build();
            }
            case PLAN_KIND_PAY_WAGE: {
                PayWagePlan body = plan.getPayWage();
                if (!world.residentExists(body.getNpcId()) || !world.residentAlive(body.getNpcId())) {
                    return builder.setReason("resident is not available").build();
                }
                long amount = body.getAmount();
                if (amount <= 0L) {
                    return builder.setReason("nothing to pay").build();
                }
                if (world.wageBookedByMod(body.getNpcId())) {
                    // The wage is booked in the ledger of the mod: paying it here
                    // would pay the same work twice.
                    return builder.setReason("the wage is already booked in the ledger of the mod").build();
                }
                long available = world.cashDeskValue(body.getEnterpriseId());
                if (available < amount) {
                    return builder.setReason("the cash desk holds only " + available + " copper").build();
                }
                long paid = world.payResident(body.getNpcId(), body.getEnterpriseId(), amount);
                if (paid <= 0L) {
                    return builder.setReason("the resident has no room for the coins").build();
                }
                return builder.setApplied(true).setReason("paid").setActualAmount(paid).build();
            }
            case PLAN_KIND_TRADE:
            case PLAN_KIND_COLLECT_TAX:
            case PLAN_KIND_CONSTRUCTION:
            case PLAN_KIND_LOGISTICS:
            case PLAN_KIND_DEVELOPMENT:
            case PLAN_KIND_BANK:
            case PLAN_KIND_UNSPECIFIED:
            default:
                return builder.setReason("plan kind " + plan.getKind() + " is not executable by the mod yet").build();
        }
    }

    private static PlanAck rejected(String planId, String reason) {
        return PlanAck.newBuilder()
                .setPlanId(planId)
                .setApplied(false)
                .setReason(reason)
                .build();
    }
}
