package ru.projectkingdom.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import ru.projectkingdom.engine.proto.AssignWorkPlan;
import ru.projectkingdom.engine.proto.HealthRequest;
import ru.projectkingdom.engine.proto.HealthResponse;
import ru.projectkingdom.engine.proto.NpcObservation;
import ru.projectkingdom.engine.proto.Observation;
import ru.projectkingdom.engine.proto.ObservationAck;
import ru.projectkingdom.engine.proto.ObservationBatch;
import ru.projectkingdom.engine.proto.Plan;
import ru.projectkingdom.engine.proto.PlanAck;
import ru.projectkingdom.engine.proto.PlanAckResult;
import ru.projectkingdom.engine.proto.PlanBatch;
import ru.projectkingdom.engine.proto.PlanKind;
import ru.projectkingdom.engine.proto.PlanTickRequest;

final class KingdomEngineBridgeTest {

    /** Transport of the tests: records the calls and answers with prepared values. */
    private static final class FakeTransport implements KingdomEngineTransport {
        final List<ObservationBatch> submitted = new ArrayList<>();
        final List<PlanAck> acknowledged = new ArrayList<>();
        final AtomicInteger planRequests = new AtomicInteger();
        PlanBatch nextPlans = PlanBatch.newBuilder().setEngineTick(1L).build();
        boolean fail = false;

        @Override
        public CompletableFuture<ObservationAck> submitObservations(ObservationBatch batch) {
            if (fail) {
                CompletableFuture<ObservationAck> failed = new CompletableFuture<>();
                failed.completeExceptionally(new IllegalStateException("engine down"));
                return failed;
            }
            submitted.add(batch);
            return CompletableFuture.completedFuture(ObservationAck.newBuilder()
                    .setAccepted(batch.getObservationsCount())
                    .setEngineTick(batch.getEngineTick())
                    .build());
        }

        @Override
        public CompletableFuture<PlanBatch> planTick(PlanTickRequest request) {
            planRequests.incrementAndGet();
            if (fail) {
                CompletableFuture<PlanBatch> failed = new CompletableFuture<>();
                failed.completeExceptionally(new IllegalStateException("engine down"));
                return failed;
            }
            return CompletableFuture.completedFuture(nextPlans);
        }

        @Override
        public CompletableFuture<PlanAckResult> acknowledgePlan(PlanAck ack) {
            acknowledged.add(ack);
            return CompletableFuture.completedFuture(PlanAckResult.newBuilder()
                    .setAccepted(true)
                    .setDuplicate(false)
                    .setEngineTick(ack.getEngineTick())
                    .build());
        }

        @Override
        public CompletableFuture<HealthResponse> health() {
            return CompletableFuture.completedFuture(HealthResponse.newBuilder().setHealthy(true).build());
        }

        @Override
        public boolean connected() {
            return !fail;
        }

        @Override
        public void close() {
        }
    }

    private static final class FakeWorld implements KingdomEngineWorld {
        final Map<String, Boolean> alive = new LinkedHashMap<>();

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
            return true;
        }

        @Override
        public boolean assignWork(String npcId, String enterpriseId, String workplaceId, String kind, String taskId) {
            return true;
        }

        @Override
        public Map<String, Integer> deliverGoods(String carrierId, String fromStorage, String toStorage,
                                                 Map<String, Integer> items) {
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

    private static KingdomEngineConfig config(boolean enabled) {
        java.util.Properties properties = new java.util.Properties();
        properties.setProperty("engine.enabled", Boolean.toString(enabled));
        properties.setProperty("engine.observeIntervalTicks", "20");
        properties.setProperty("engine.planIntervalTicks", "10");
        return KingdomEngineConfig.from(properties);
    }

    private static ObservationBatch batch(long tick) {
        return ObservationBatch.newBuilder()
                .setEngineTick(tick)
                .addObservations(Observation.newBuilder()
                        .setNpc(NpcObservation.newBuilder().setNpcId("7").setName("Шахтёр").build())
                        .build())
                .build();
    }

    @Test void observationsAreSentOnTheConfiguredInterval() {
        FakeTransport transport = new FakeTransport();
        FakeWorld world = new FakeWorld();
        KingdomEngineBridge bridge = new KingdomEngineBridge(config(true), transport,
                tick -> batch(tick), new KingdomEngineExecutor(world));
        bridge.tick(0L);
        assertEquals(1, transport.submitted.size(), "the first tick sends the observations");
        bridge.tick(5L);
        assertEquals(1, transport.submitted.size(), "the observations are not sent on every tick");
        bridge.tick(20L);
        assertEquals(2, transport.submitted.size());
    }

    @Test void plansAreExecutedAndAcknowledged() {
        FakeTransport transport = new FakeTransport();
        FakeWorld world = new FakeWorld();
        world.alive.put("7", Boolean.TRUE);
        transport.nextPlans = PlanBatch.newBuilder()
                .setEngineTick(3L)
                .addPlans(Plan.newBuilder()
                        .setPlanId("plan-1")
                        .setDedupKey("key-1")
                        .setIssuedTick(3L)
                        .setKind(PlanKind.PLAN_KIND_ASSIGN_WORK)
                        .setAssignWork(AssignWorkPlan.newBuilder()
                                .setNpcId("7")
                                .setWorkplaceId("wp-1")
                                .setKind("dig")
                                .build())
                        .build())
                .build();
        KingdomEngineBridge bridge = new KingdomEngineBridge(config(true), transport,
                tick -> batch(tick), new KingdomEngineExecutor(world));
        bridge.tick(0L);
        assertEquals(1, transport.planRequests.get(), "the first tick asks the engine for plans");
        bridge.tick(5L);
        assertEquals(1, transport.planRequests.get(), "the plans are not requested on every tick");
        bridge.tick(10L);
        assertEquals(2, transport.planRequests.get(), "the plans are requested every interval");
        bridge.tick(11L);
        assertEquals(2, transport.acknowledged.size(),
                "the plan is confirmed and the repeated delivery is refused as already executed");
        assertTrue(transport.acknowledged.get(0).getApplied(), transport.acknowledged.get(0).getReason());
        assertFalse(transport.acknowledged.get(1).getApplied(),
                "the repeated delivery must not be executed a second time");
        assertEquals(1L, bridge.status().plansApplied());
    }

    @Test void aBrokenEngineDegradesTheBridge() {
        FakeTransport transport = new FakeTransport();
        transport.fail = true;
        FakeWorld world = new FakeWorld();
        KingdomEngineBridge bridge = new KingdomEngineBridge(config(true), transport,
                tick -> batch(tick), new KingdomEngineExecutor(world));
        bridge.tick(0L);
        bridge.tick(10L);
        assertTrue(bridge.status().degraded(), "the bridge must report that it runs without the engine");
        assertFalse(bridge.status().lastError().isEmpty());
    }

    @Test void aDisabledBridgeDoesNothing() {
        FakeTransport transport = new FakeTransport();
        FakeWorld world = new FakeWorld();
        KingdomEngineBridge bridge = new KingdomEngineBridge(config(false), transport,
                tick -> batch(tick), new KingdomEngineExecutor(world));
        bridge.tick(0L);
        bridge.tick(100L);
        assertEquals(0, transport.submitted.size());
        assertEquals(0, transport.planRequests.get());
    }
}
