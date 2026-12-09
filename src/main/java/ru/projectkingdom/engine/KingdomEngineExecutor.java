package ru.projectkingdom.engine;

import java.util.LinkedHashMap;
import java.util.Map;

import ru.projectkingdom.engine.proto.AssignWorkPlan;
import ru.projectkingdom.engine.proto.BankPlan;
import ru.projectkingdom.engine.proto.CollectTaxPlan;
import ru.projectkingdom.engine.proto.ConstructionPlan;
import ru.projectkingdom.engine.proto.DeliverGoodsPlan;
import ru.projectkingdom.engine.proto.DevelopmentPlan;
import ru.projectkingdom.engine.proto.PayWagePlan;
import ru.projectkingdom.engine.proto.Plan;
import ru.projectkingdom.engine.proto.PlanAck;
import ru.projectkingdom.engine.proto.ResourceAmount;
import ru.projectkingdom.engine.proto.TradePlan;

/**
 * Executes the plans of the Kingdom Engine in the physical world.
 *
 * <p>The executor is deliberately strict: a plan is only confirmed when the world really allowed
 * the operation. Every refusal is reported back to the engine with a reason, so that the engine
 * can correct its model instead of assuming a success that never happened.</p>
 *
 * <p>A delivery is the exception: the goods travel with the carrier, so the plan stays open until
 * the goods really lie in the destination. The open deliveries live in the delivery journal and
 * survive the restart of the server.</p>
 *
 * <p>Supported plan kinds: {@code ASSIGN_WORK}, {@code DELIVER_GOODS}, {@code PAY_WAGE},
 * {@code TRADE}, {@code COLLECT_TAX}, {@code CONSTRUCTION}, {@code BANK} and {@code DEVELOPMENT}.
 * Every other kind is confirmed as "not executable in this build" instead of being silently
 * ignored.</p>
 */
public final class KingdomEngineExecutor {

    private final KingdomEngineWorld world;
    private final KingdomEngineOperations operations;
    private final KingdomEngineDeliveryJournal deliveries;

    public KingdomEngineExecutor(KingdomEngineWorld world) {
        this(world, null, null);
    }

    public KingdomEngineExecutor(KingdomEngineWorld world, KingdomEngineOperations operations,
                                 KingdomEngineDeliveryJournal deliveries) {
        this.world = world;
        this.operations = operations;
        this.deliveries = deliveries;
    }

    /** Executes one plan and returns the acknowledgement for the engine. */
    public PlanAck execute(Plan plan) {
        return execute(plan, 0L);
    }

    /** Executes one plan on the given tick of the server. */
    public PlanAck execute(Plan plan, long serverTick) {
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
                if (operations == null || deliveries == null) {
                    // Without the operations the goods cannot be confirmed: the plan
                    // must not be reported as done.
                    return builder.setReason("not executable in this build: the mod cannot confirm a delivery").build();
                }
                KingdomEngineDeliveryJournal.Delivery open =
                        deliveries.open(body.getNpcId(), body.getFromStorage(), body.getToStorage());
                if (open != null) {
                    // The carrier is already on the way: the same route is never
                    // dispatched twice.
                    return builder.setReason("the delivery is already on its way").build();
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
                // The carrier takes the goods with his own hands: the engine is told
                // about the delivery only when the goods lie in the destination.
                Map<String, Integer> baseline = operations.storageContents(body.getToStorage());
                deliveries.remember(new KingdomEngineDeliveryJournal.Delivery(
                        plan.getPlanId(), body.getNpcId(), body.getFromStorage(), body.getToStorage(),
                        items, baseline, serverTick));
                return builder.setReason("the carrier was sent for the goods").build();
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
            case PLAN_KIND_TRADE: {
                TradePlan body = plan.getTrade();
                if (operations == null) {
                    return builder.setReason("not executable in this build: the mod cannot execute a trade").build();
                }
                if (body.getQuantity() <= 0) {
                    return builder.setReason("nothing to trade").build();
                }
                long money;
                int quantity = (int) Math.max(0L, body.getQuantity());
                if (body.getIsBuy()) {
                    money = operations.buyAtMarket(body.getEnterpriseId(), body.getSettlementId(),
                            body.getResource(), quantity, body.getMaxTotalPrice());
                    if (money <= 0L) {
                        return builder.setReason("the market did not sell the goods").build();
                    }
                } else {
                    money = operations.sellAtMarket(body.getEnterpriseId(), body.getSettlementId(),
                            body.getResource(), quantity, body.getMaxTotalPrice());
                    if (money <= 0L) {
                        return builder.setReason("the market did not buy the goods").build();
                    }
                }
                return builder.setApplied(true).setReason("traded").setActualAmount(money).build();
            }
            case PLAN_KIND_COLLECT_TAX: {
                CollectTaxPlan body = plan.getCollectTax();
                if (operations == null) {
                    return builder.setReason("not executable in this build: the mod cannot collect a tax").build();
                }
                long collected = operations.collectSettlementTax(body.getSettlementId(), body.getAmount());
                if (collected <= 0L) {
                    return builder.setReason("the treasury of the settlement does not pay this tax").build();
                }
                return builder.setApplied(true).setReason("tax collected").setActualAmount(collected).build();
            }
            case PLAN_KIND_CONSTRUCTION: {
                ConstructionPlan body = plan.getConstruction();
                if (operations == null || deliveries == null) {
                    return builder.setReason("not executable in this build: the mod cannot deliver the materials").build();
                }
                Map<String, Integer> items = new LinkedHashMap<>();
                for (ResourceAmount amount : body.getDeliverList()) {
                    items.merge(amount.getResource(), Math.max(0, (int) amount.getAmount()), Integer::sum);
                }
                if (items.isEmpty()) {
                    return builder.setReason("the site waits for nothing").build();
                }
                String carrier = carrierOf(body.getEnterpriseId(), body.getSettlementId());
                if (carrier.isEmpty()) {
                    return builder.setReason("no carrier is free for the site").build();
                }
                String depot = operations.deliverConstructionMaterials(body.getSiteId(), body.getEnterpriseId(),
                        carrier, items);
                if (depot.isEmpty()) {
                    return builder.setReason("the site has no depot or no carrier").build();
                }
                Map<String, Integer> baseline = operations.storageContents(depot);
                deliveries.remember(new KingdomEngineDeliveryJournal.Delivery(
                        plan.getPlanId(), carrier, body.getSiteId(), depot, items, baseline, serverTick));
                return builder.setReason("the carrier was sent for the materials").build();
            }
            case PLAN_KIND_BANK: {
                BankPlan body = plan.getBank();
                if (operations == null) {
                    return builder.setReason("not executable in this build: the mod cannot move the money of the bank").build();
                }
                if (body.getAmount() <= 0L) {
                    return builder.setReason("nothing to move").build();
                }
                String action = switch (body.getAction()) {
                    case BANK_ACTION_GRANT_LOAN -> "grant_loan";
                    case BANK_ACTION_REPAY_LOAN -> "repay_loan";
                    case BANK_ACTION_DEPOSIT_RESERVE -> "deposit_reserve";
                    case BANK_ACTION_WITHDRAW_RESERVE -> "withdraw_reserve";
                    default -> "";
                };
                if (action.isEmpty()) {
                    return builder.setReason("the action of the bank is unknown").build();
                }
                String enterprise = enterpriseOf(body.getAccountId());
                long moved = operations.bankOperation(body.getBankId(), body.getAccountId(), action,
                        body.getAmount(), enterprise);
                if (moved <= 0L) {
                    return builder.setReason("the bank did not move the money").build();
                }
                return builder.setApplied(true).setReason("the money of the bank moved").setActualAmount(moved).build();
            }
            case PLAN_KIND_DEVELOPMENT: {
                DevelopmentPlan body = plan.getDevelopment();
                if (operations == null) {
                    return builder.setReason("not executable in this build: the mod cannot develop the enterprise").build();
                }
                if (body.getCost() <= 0L) {
                    return builder.setReason("the development is free").build();
                }
                if (!operations.developEnterprise(body.getEnterpriseId(), body.getSettlementId(),
                        body.getFeature(), body.getCost())) {
                    return builder.setReason("the enterprise cannot pay for the development").build();
                }
                return builder.setApplied(true).setReason("the enterprise was developed")
                        .setActualAmount(body.getCost()).build();
            }
            case PLAN_KIND_LOGISTICS:
            case PLAN_KIND_UNSPECIFIED:
            default:
                return builder.setReason("plan kind " + plan.getKind() + " is not executable by the mod yet").build();
        }
    }

    /** The resident that carries the goods of an enterprise or of a settlement. */
    private String carrierOf(String enterpriseId, String settlementId) {
        if (operations == null) {
            return "";
        }
        String carrier = operations.carrierOf(enterpriseId, settlementId);
        return carrier == null ? "" : carrier;
    }

    /** The enterprise of a ledger account, empty when the account is another one. */
    private static String enterpriseOf(String accountId) {
        if (accountId == null) {
            return "";
        }
        if (accountId.startsWith("enterprise:")) {
            String rest = accountId.substring("enterprise:".length());
            int colon = rest.indexOf(':');
            return colon > 0 ? rest.substring(0, colon) : rest;
        }
        return "";
    }

    private static PlanAck rejected(String planId, String reason) {
        return PlanAck.newBuilder()
                .setPlanId(planId)
                .setApplied(false)
                .setReason(reason)
                .build();
    }
}
