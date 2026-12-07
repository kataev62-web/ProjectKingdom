package ru.projectkingdom.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import ru.projectkingdom.engine.proto.AssignWorkPlan;
import ru.projectkingdom.engine.proto.DeliverGoodsPlan;
import ru.projectkingdom.engine.proto.PayWagePlan;
import ru.projectkingdom.engine.proto.Plan;
import ru.projectkingdom.engine.proto.PlanAck;
import ru.projectkingdom.engine.proto.PlanKind;
import ru.projectkingdom.engine.proto.ResourceAmount;

final class KingdomEngineExecutorTest {

    /** World of the tests: simple maps instead of Minecraft. */
    private static final class FakeWorld implements KingdomEngineWorld {
        final Map<String, Boolean> alive = new LinkedHashMap<>();
        final Map<String, String> tools = new LinkedHashMap<>();
        final Map<String, Long> cash = new LinkedHashMap<>();
        final Map<String, Long> paid = new LinkedHashMap<>();
        final Map<String, Boolean> assigned = new LinkedHashMap<>();
        final Map<String, Integer> stocks = new LinkedHashMap<>();
        final java.util.Set<String> booked = new java.util.LinkedHashSet<>();

        @Override
        public boolean residentExists(String npcId) {
            return alive.containsKey(npcId);
        }

        @Override
        public boolean residentAlive(String npcId) {
            return Boolean.TRUE.equals(alive.get(npcId));
        }

        @Override
        public String residentName(String npcId) {
            return npcId;
        }

        @Override
        public boolean residentHasTool(String npcId, String toolId) {
            return toolId != null && toolId.equals(tools.get(npcId));
        }

        @Override
        public boolean assignWork(String npcId, String enterpriseId, String workplaceId, String kind, String taskId) {
            Boolean previous = assigned.put(npcId, Boolean.TRUE);
            return previous == null;
        }

        @Override
        public Map<String, Integer> deliverGoods(String carrierId, String fromStorage, String toStorage,
                                                 Map<String, Integer> items) {
            Map<String, Integer> missing = new LinkedHashMap<>();
            for (Map.Entry<String, Integer> entry : items.entrySet()) {
                int stored = stocks.getOrDefault(entry.getKey(), 0);
                int moved = Math.min(stored, entry.getValue());
                stocks.put(entry.getKey(), stored - moved);
                if (moved < entry.getValue()) {
                    missing.put(entry.getKey(), entry.getValue() - moved);
                }
            }
            return missing;
        }

        @Override
        public long cashDeskValue(String enterpriseId) {
            return cash.getOrDefault(enterpriseId, 0L);
        }

        @Override
        public boolean wageBookedByMod(String npcId) {
            return booked.contains(npcId);
        }

        @Override
        public long payResident(String npcId, String enterpriseId, long copper) {
            long available = cashDeskValue(enterpriseId);
            long amount = Math.min(available, copper);
            if (amount > 0) {
                cash.put(enterpriseId, available - amount);
                paid.merge(npcId, amount, Long::sum);
            }
            return amount;
        }

        @Override
        public long nowMillis() {
            return 0L;
        }
    }

    private static Plan assignWorkPlan(String npcId, String tool) {
        return Plan.newBuilder()
                .setPlanId("plan-1")
                .setDedupKey("key-1")
                .setIssuedTick(7L)
                .setKind(PlanKind.PLAN_KIND_ASSIGN_WORK)
                .setAssignWork(AssignWorkPlan.newBuilder()
                        .setNpcId(npcId)
                        .setEnterpriseId("enterprise-1")
                        .setWorkplaceId("wp-1")
                        .setKind("dig")
                        .setRequiredTool(tool)
                        .build())
                .build();
    }

    @Test void workIsAssignedWhenTheResidentIsAliveAndHasTheTool() {
        FakeWorld world = new FakeWorld();
        world.alive.put("7", Boolean.TRUE);
        world.tools.put("7", "tfc:metal/pickaxe/steel");
        KingdomEngineExecutor executor = new KingdomEngineExecutor(world);
        PlanAck ack = executor.execute(assignWorkPlan("7", "tfc:metal/pickaxe/steel"));
        assertTrue(ack.getApplied(), ack.getReason());
        assertEquals(Boolean.TRUE, world.assigned.get("7"));
    }

    @Test void workIsRefusedForAnUnknownResident() {
        FakeWorld world = new FakeWorld();
        KingdomEngineExecutor executor = new KingdomEngineExecutor(world);
        PlanAck ack = executor.execute(assignWorkPlan("99", ""));
        assertFalse(ack.getApplied());
        assertTrue(ack.getReason().contains("unknown resident"), ack.getReason());
    }

    @Test void workIsRefusedForADeadResident() {
        FakeWorld world = new FakeWorld();
        world.alive.put("7", Boolean.FALSE);
        KingdomEngineExecutor executor = new KingdomEngineExecutor(world);
        PlanAck ack = executor.execute(assignWorkPlan("7", ""));
        assertFalse(ack.getApplied());
        assertTrue(ack.getReason().contains("dead"), ack.getReason());
    }

    @Test void workIsRefusedWithoutTheRequiredTool() {
        FakeWorld world = new FakeWorld();
        world.alive.put("7", Boolean.TRUE);
        KingdomEngineExecutor executor = new KingdomEngineExecutor(world);
        PlanAck ack = executor.execute(assignWorkPlan("7", "tfc:metal/pickaxe/steel"));
        assertFalse(ack.getApplied());
        assertTrue(ack.getReason().contains("tfc:metal/pickaxe/steel"), ack.getReason());
    }

    @Test void wagesArePaidOutOfTheCashDeskOnly() {
        FakeWorld world = new FakeWorld();
        world.alive.put("7", Boolean.TRUE);
        world.cash.put("enterprise-1", 40L);
        KingdomEngineExecutor executor = new KingdomEngineExecutor(world);
        Plan plan = Plan.newBuilder()
                .setPlanId("plan-2")
                .setKind(PlanKind.PLAN_KIND_PAY_WAGE)
                .setPayWage(PayWagePlan.newBuilder()
                        .setNpcId("7")
                        .setEnterpriseId("enterprise-1")
                        .setAmount(100L)
                        .build())
                .build();
        PlanAck ack = executor.execute(plan);
        assertFalse(ack.getApplied(), "the cash desk holds less than the wage");
        assertTrue(ack.getReason().contains("40"), ack.getReason());
        assertEquals(40L, world.cash.get("enterprise-1"), "no coins may leave the cash desk");
    }

    @Test void wagesMoveRealCoins() {
        FakeWorld world = new FakeWorld();
        world.alive.put("7", Boolean.TRUE);
        world.cash.put("enterprise-1", 100L);
        KingdomEngineExecutor executor = new KingdomEngineExecutor(world);
        Plan plan = Plan.newBuilder()
                .setPlanId("plan-3")
                .setKind(PlanKind.PLAN_KIND_PAY_WAGE)
                .setPayWage(PayWagePlan.newBuilder()
                        .setNpcId("7")
                        .setEnterpriseId("enterprise-1")
                        .setAmount(30L)
                        .build())
                .build();
        PlanAck ack = executor.execute(plan);
        assertTrue(ack.getApplied(), ack.getReason());
        assertEquals(30L, ack.getActualAmount());
        assertEquals(70L, world.cash.get("enterprise-1"));
        assertEquals(30L, world.paid.get("7"));
    }

    @Test void wagesAreNotPaidTwice() {
        FakeWorld world = new FakeWorld();
        world.alive.put("7", Boolean.TRUE);
        world.cash.put("enterprise-1", 100L);
        // The ledger of the mod already owes a wage to the resident.
        world.booked.add("7");
        KingdomEngineExecutor executor = new KingdomEngineExecutor(world);
        Plan plan = Plan.newBuilder()
                .setPlanId("plan-6")
                .setKind(PlanKind.PLAN_KIND_PAY_WAGE)
                .setPayWage(PayWagePlan.newBuilder()
                        .setNpcId("7")
                        .setEnterpriseId("enterprise-1")
                        .setAmount(30L)
                        .build())
                .build();
        PlanAck ack = executor.execute(plan);
        assertFalse(ack.getApplied(), "the wage of the ledger must not be paid a second time");
        assertTrue(ack.getReason().contains("ledger"), ack.getReason());
        assertEquals(100L, world.cash.get("enterprise-1"), "no coins may leave the cash desk");
    }

    @Test void deliveriesAreNotConfirmedBeforeTheRealHandover() {
        FakeWorld world = new FakeWorld();
        world.alive.put("7", Boolean.TRUE);
        world.stocks.put("minecraft:iron_ore", 5);
        KingdomEngineExecutor executor = new KingdomEngineExecutor(world);
        Plan plan = Plan.newBuilder()
                .setPlanId("plan-4")
                .setKind(PlanKind.PLAN_KIND_DELIVER_GOODS)
                .setDeliverGoods(DeliverGoodsPlan.newBuilder()
                        .setNpcId("7")
                        .setFromStorage("a")
                        .setToStorage("b")
                        .addResources(ResourceAmount.newBuilder()
                                .setResource("minecraft:iron_ore")
                                .setAmount(8)
                                .build())
                        .build())
                .build();
        PlanAck ack = executor.execute(plan);
        assertFalse(ack.getApplied(),
                "the delivery is confirmed only after the goods really lie in the destination");
        assertTrue(ack.getReason().contains("delivery"), ack.getReason());
        assertEquals(5, world.stocks.get("minecraft:iron_ore"),
                "the goods stay in the source until the carrier really takes them");
    }

    @Test void planKindsWithoutAnExecutorAreRefusedExplicitly() {
        FakeWorld world = new FakeWorld();
        KingdomEngineExecutor executor = new KingdomEngineExecutor(world);
        Plan plan = Plan.newBuilder()
                .setPlanId("plan-5")
                .setKind(PlanKind.PLAN_KIND_COLLECT_TAX)
                .build();
        PlanAck ack = executor.execute(plan);
        assertFalse(ack.getApplied());
        assertTrue(ack.getReason().contains("not executable"), ack.getReason());
    }
}
