package ru.projectkingdom.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;

import org.junit.jupiter.api.Test;

import net.minecraft.nbt.CompoundTag;

import ru.projectkingdom.engine.proto.AssignWorkPlan;
import ru.projectkingdom.engine.proto.HealthResponse;
import ru.projectkingdom.engine.proto.ObservationAck;
import ru.projectkingdom.engine.proto.ObservationBatch;
import ru.projectkingdom.engine.proto.Plan;
import ru.projectkingdom.engine.proto.PlanAck;
import ru.projectkingdom.engine.proto.PlanAckResult;
import ru.projectkingdom.engine.proto.PlanBatch;
import ru.projectkingdom.engine.proto.PlanKind;
import ru.projectkingdom.engine.proto.PlanTickRequest;

/**
 * The journal of the executed plans: a plan that was really executed in the
 * world is never executed a second time, not even after a restart of the
 * server.
 */
final class KingdomEnginePlanJournalTest {

    @Test void unconfirmedReceiptIsRetriedAfterRestartWithoutReapplyingThePlan() {
        PlanAck ack = PlanAck.newBuilder().setPlanId("payment-42").setDedupKey("payroll-42")
                .setApplied(true).setReason("physical transfer complete").setEngineTick(83).build();
        KingdomEnginePlanJournal journal = new KingdomEnginePlanJournal();
        journal.remember(ack.getPlanId());
        journal.queue(ack);
        KingdomEnginePlanJournal restored = KingdomEnginePlanJournal.load(journal.save(new CompoundTag()));
        assertEquals(ack, restored.pending(ack.getPlanId()));
        FakeTransport transport = new FakeTransport();
        KingdomEngineBridge bridge = new KingdomEngineBridge(config(), transport,
                tick -> ObservationBatch.newBuilder().setEngineTick(tick).build(),
                new KingdomEngineExecutor(new CountingWorld()), restored);
        bridge.tick(0L);
        bridge.tick(1L);
        assertTrue(restored.pending().isEmpty());
        assertTrue(restored.contains(ack.getPlanId()));
    }

    /** Transport of the test: answers with one prepared plan. */
    private static final class FakeTransport implements KingdomEngineTransport {
        PlanBatch nextPlans = PlanBatch.newBuilder().setEngineTick(1L).build();

        @Override
        public CompletableFuture<ObservationAck> submitObservations(ObservationBatch batch) {
            return CompletableFuture.completedFuture(ObservationAck.newBuilder()
                    .setAccepted(batch.getObservationsCount())
                    .setEngineTick(batch.getEngineTick())
                    .build());
        }

        @Override
        public CompletableFuture<PlanBatch> planTick(PlanTickRequest request) {
            return CompletableFuture.completedFuture(nextPlans);
        }

        @Override
        public CompletableFuture<PlanAckResult> acknowledgePlan(PlanAck ack) {
            return CompletableFuture.completedFuture(PlanAckResult.newBuilder()
                    .setAccepted(true)
                    .setEngineTick(ack.getEngineTick())
                    .build());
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
    }

    /** World of the test: counts the assignments. */
    private static final class CountingWorld implements KingdomEngineWorld {
        int assignments = 0;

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
            assignments++;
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

    private static KingdomEngineConfig config() {
        Properties properties = new Properties();
        properties.setProperty("engine.enabled", "true");
        properties.setProperty("engine.observeIntervalTicks", "1000");
        properties.setProperty("engine.planIntervalTicks", "10");
        return KingdomEngineConfig.from(properties);
    }

    private static PlanBatch plan() {
        return PlanBatch.newBuilder()
                .setEngineTick(3L)
                .addPlans(Plan.newBuilder()
                        .setPlanId("plan-00000003-1234")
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
    }

    @Test void theJournalRemembersTheExecutedPlansAndSurvivesTheSave() {
        KingdomEnginePlanJournal journal = new KingdomEnginePlanJournal();
        assertFalse(journal.contains("plan-1"));
        assertTrue(journal.remember("plan-1"), "the first plan is new");
        assertFalse(journal.remember("plan-1"), "the same plan is not new any more");
        assertTrue(journal.contains("plan-1"));

        CompoundTag root = journal.save(new CompoundTag());
        KingdomEnginePlanJournal restored = KingdomEnginePlanJournal.load(root);
        assertTrue(restored.contains("plan-1"), "the journal survives the restart of the server");
    }

    @Test void aDeliveredPlanIsExecutedOnlyOnce() {
        FakeTransport transport = new FakeTransport();
        transport.nextPlans = plan();
        CountingWorld world = new CountingWorld();
        KingdomEngineBridge bridge = new KingdomEngineBridge(config(), transport,
                tick -> ObservationBatch.newBuilder().setEngineTick(tick).build(),
                new KingdomEngineExecutor(world));
        bridge.tick(0L);
        bridge.tick(11L);
        assertEquals(1, world.assignments, "the plan is executed");
        bridge.tick(21L);
        assertEquals(1, world.assignments, "the same plan is never executed twice");
    }

    @Test void anExecutedPlanIsNotExecutedAgainAfterARestart() {
        KingdomEnginePlanJournal journal = new KingdomEnginePlanJournal();
        FakeTransport transport = new FakeTransport();
        transport.nextPlans = plan();
        CountingWorld world = new CountingWorld();
        KingdomEngineBridge bridge = new KingdomEngineBridge(config(), transport,
                tick -> ObservationBatch.newBuilder().setEngineTick(tick).build(),
                new KingdomEngineExecutor(world), journal);
        bridge.tick(0L);
        bridge.tick(11L);
        assertEquals(1, world.assignments);

        // The server restarts: the journal of the world stays, the bridge is new.
        FakeTransport secondTransport = new FakeTransport();
        secondTransport.nextPlans = plan();
        CountingWorld secondWorld = new CountingWorld();
        KingdomEngineBridge restarted = new KingdomEngineBridge(config(), secondTransport,
                tick -> ObservationBatch.newBuilder().setEngineTick(tick).build(),
                new KingdomEngineExecutor(secondWorld), journal);
        restarted.tick(0L);
        restarted.tick(11L);
        assertEquals(0, secondWorld.assignments, "the plan of the journal is not executed again");
    }

    @Test void theJournalKeepsOnlyTheLastPlans() {
        KingdomEnginePlanJournal journal = new KingdomEnginePlanJournal();
        List<String> ids = new ArrayList<>();
        for (int index = 0; index < 5000; index++) {
            String id = "plan-" + index;
            ids.add(id);
            journal.remember(id);
        }
        assertTrue(journal.contains("plan-4999"), "the last plan is kept");
        assertFalse(journal.contains("plan-0"), "the oldest plan leaves the journal");
    }
}
