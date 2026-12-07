package ru.projectkingdom.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import org.junit.jupiter.api.Test;

import ru.projectkingdom.engine.proto.DeliverGoodsPlan;
import ru.projectkingdom.engine.proto.HealthResponse;
import ru.projectkingdom.engine.proto.ObservationAck;
import ru.projectkingdom.engine.proto.ObservationBatch;
import ru.projectkingdom.engine.proto.Plan;
import ru.projectkingdom.engine.proto.PlanAck;
import ru.projectkingdom.engine.proto.PlanAckResult;
import ru.projectkingdom.engine.proto.PlanBatch;
import ru.projectkingdom.engine.proto.PlanKind;
import ru.projectkingdom.engine.proto.PlanTickRequest;
import ru.projectkingdom.engine.proto.ResourceAmount;

/**
 * The delivery of the engine is confirmed only when the goods really reached
 * the destination: the carrier walks with them, the engine never moves them.
 */
final class KingdomEngineDeliveryTest {

    private static final class FakeTransport implements KingdomEngineTransport {
        final List<PlanAck> acknowledged = new ArrayList<>();

        @Override
        public CompletableFuture<ObservationAck> submitObservations(ObservationBatch batch) {
            return CompletableFuture.completedFuture(ObservationAck.newBuilder().setAccepted(0).build());
        }

        @Override
        public CompletableFuture<PlanBatch> planTick(PlanTickRequest request) {
            return CompletableFuture.completedFuture(plans);
        }

        @Override
        public CompletableFuture<PlanAckResult> acknowledgePlan(PlanAck ack) {
            acknowledged.add(ack);
            return CompletableFuture.completedFuture(PlanAckResult.newBuilder().setAccepted(true).build());
        }

        @Override
        public CompletableFuture<HealthResponse> health() {
            return CompletableFuture.completedFuture(HealthResponse.newBuilder().setHealthy(true).build());
        }

        @Override
        public boolean connected() {
            return true;
        }

        @Override
        public void close() {
        }

        PlanBatch plans = PlanBatch.newBuilder().setEngineTick(1L).build();
    }

    /** The world of the test: the carrier is alive and the goods are in the source. */
    private static final class FakeWorld implements KingdomEngineWorld {
        int dispatches = 0;

        @Override
        public boolean residentExists(String npcId) {
            return true;
        }

        @Override
        public boolean residentAlive(String npcId) {
            return true;
        }

        @Override
        public String residentName(String npcId) {
            return npcId;
        }

        @Override
        public boolean residentHasTool(String npcId, String toolId) {
            return true;
        }

        @Override
        public boolean assignWork(String npcId, String enterpriseId, String workplaceId, String kind, String taskId) {
            return true;
        }

        @Override
        public Map<String, Integer> deliverGoods(String carrierId, String fromStorage, String toStorage,
                                                 Map<String, Integer> items) {
            dispatches++;
            // Nothing is missing: the goods really lie in the source.
            return new LinkedHashMap<>();
        }

        @Override
        public long cashDeskValue(String enterpriseId) {
            return 0L;
        }

        @Override
        public boolean wageBookedByMod(String npcId) {
            return false;
        }

        @Override
        public long payResident(String npcId, String enterpriseId, long copper) {
            return 0L;
        }

        @Override
        public long nowMillis() {
            return 0L;
        }
    }

    /** The physical operations of the test: the goods arrive only when the test says so. */
    private static final class FakeOperations implements KingdomEngineOperations {
        boolean arrived = false;

        @Override
        public int deliveredAmount(String toStorage, Map<String, Integer> expected, Map<String, Integer> baseline) {
            if (!arrived) {
                return 0;
            }
            int total = 0;
            for (Integer amount : expected.values()) {
                total += amount == null ? 0 : amount;
            }
            return total;
        }

        @Override
        public Map<String, Integer> storageContents(String storageId) {
            return new LinkedHashMap<>();
        }

        @Override
        public String carrierOf(String enterpriseId, String settlementId) {
            return "7";
        }

        @Override
        public long buyAtMarket(String enterpriseId, String settlementId, String resource, int quantity,
                                long maxTotalPrice) {
            return 0L;
        }

        @Override
        public long sellAtMarket(String enterpriseId, String settlementId, String resource, int quantity,
                                 long minTotalPrice) {
            return 0L;
        }

        @Override
        public long collectSettlementTax(String settlementId, long amount) {
            return 0L;
        }

        @Override
        public String deliverConstructionMaterials(String siteId, String enterpriseId, String carrierId,
                                                   Map<String, Integer> items) {
            return "";
        }

        @Override
        public long bankOperation(String bankId, String accountId, String action, long amount, String enterpriseId) {
            return 0L;
        }

        @Override
        public boolean developEnterprise(String enterpriseId, String settlementId, String feature, long cost) {
            return false;
        }
    }

    private static KingdomEngineConfig config() {
        java.util.Properties properties = new java.util.Properties();
        properties.setProperty("engine.enabled", "true");
        properties.setProperty("engine.observeIntervalTicks", "20");
        properties.setProperty("engine.planIntervalTicks", "10");
        return KingdomEngineConfig.from(properties);
    }

    private static Plan deliveryPlan(String planId) {
        return Plan.newBuilder()
                .setPlanId(planId)
                .setDedupKey("key-" + planId)
                .setIssuedTick(1L)
                .setKind(PlanKind.PLAN_KIND_DELIVER_GOODS)
                .setDeliverGoods(DeliverGoodsPlan.newBuilder()
                        .setNpcId("7")
                        .setFromStorage("enterprise|ent|raw|minecraft:overworld|1|2|3")
                        .setToStorage("enterprise|ent|raw|minecraft:overworld|4|5|6")
                        .addResources(ResourceAmount.newBuilder()
                                .setResource("minecraft:stone")
                                .setAmount(4)
                                .build())
                        .build())
                .build();
    }

    @Test void theDeliveryIsConfirmedOnlyAfterTheGoodsArrive() {
        FakeTransport transport = new FakeTransport();
        FakeWorld world = new FakeWorld();
        FakeOperations operations = new FakeOperations();
        KingdomEngineDeliveryJournal deliveries = new KingdomEngineDeliveryJournal();
        transport.plans = PlanBatch.newBuilder()
                .setEngineTick(1L)
                .addPlans(deliveryPlan("plan-1"))
                .build();
        KingdomEngineExecutor executor = new KingdomEngineExecutor(world, operations, deliveries);
        KingdomEngineBridge bridge = new KingdomEngineBridge(config(), transport,
                tick -> ObservationBatch.newBuilder().setEngineTick(tick).build(),
                executor, null, deliveries, operations);

        bridge.tick(0L);
        bridge.tick(10L);
        assertEquals(1, world.dispatches, "the carrier is sent for the goods");
        assertEquals(0, transport.acknowledged.size(),
                "the engine is not told about the delivery before the goods arrive");
        assertNotNull(deliveries.byPlan("plan-1"), "the delivery waits for the handover");

        bridge.tick(20L);
        assertEquals(0, transport.acknowledged.size(),
                "the delivery is still on its way");

        operations.arrived = true;
        bridge.tick(30L);
        assertEquals(1, transport.acknowledged.size(), "the delivery is confirmed once");
        PlanAck ack = transport.acknowledged.get(0);
        assertTrue(ack.getApplied(), ack.getReason());
        assertEquals(4L, ack.getActualAmount());
        assertEquals(1L, bridge.status().plansApplied());
        assertTrue(deliveries.byPlan("plan-1") == null, "the delivery is closed");
    }

    @Test void theSameRouteIsNeverDispatchedTwice() {
        FakeTransport transport = new FakeTransport();
        FakeWorld world = new FakeWorld();
        FakeOperations operations = new FakeOperations();
        KingdomEngineDeliveryJournal deliveries = new KingdomEngineDeliveryJournal();
        transport.plans = PlanBatch.newBuilder()
                .setEngineTick(1L)
                .addPlans(deliveryPlan("plan-1"))
                .build();
        KingdomEngineExecutor executor = new KingdomEngineExecutor(world, operations, deliveries);
        KingdomEngineBridge bridge = new KingdomEngineBridge(config(), transport,
                tick -> ObservationBatch.newBuilder().setEngineTick(tick).build(),
                executor, null, deliveries, operations);

        bridge.tick(0L);
        bridge.tick(10L);
        assertEquals(1, world.dispatches);

        // The engine plans the same route again in a later tick.
        transport.plans = PlanBatch.newBuilder()
                .setEngineTick(2L)
                .addPlans(deliveryPlan("plan-2"))
                .build();
        bridge.tick(20L);
        assertEquals(1, world.dispatches, "the route is never dispatched twice");
        // The repeated plan reaches the mod with the next request of the engine.
        bridge.tick(30L);
        assertEquals(1, transport.acknowledged.size(),
                "the repeated plan is refused while the goods are on their way");
        assertFalse(transport.acknowledged.get(0).getApplied());
    }

    @Test void aDeliveryThatIsNeverHandedOverIsGivenUp() {
        FakeTransport transport = new FakeTransport();
        FakeWorld world = new FakeWorld();
        FakeOperations operations = new FakeOperations();
        KingdomEngineDeliveryJournal deliveries = new KingdomEngineDeliveryJournal();
        transport.plans = PlanBatch.newBuilder()
                .setEngineTick(1L)
                .addPlans(deliveryPlan("plan-1"))
                .build();
        KingdomEngineExecutor executor = new KingdomEngineExecutor(world, operations, deliveries);
        KingdomEngineBridge bridge = new KingdomEngineBridge(config(), transport,
                tick -> ObservationBatch.newBuilder().setEngineTick(tick).build(),
                executor, null, deliveries, operations);

        bridge.tick(0L);
        bridge.tick(10L);
        bridge.tick(20_000L);
        assertEquals(1, transport.acknowledged.size(), "the delivery is given up");
        assertFalse(transport.acknowledged.get(0).getApplied());
        assertTrue(deliveries.byPlan("plan-1") == null, "the delivery is closed");
    }
}
