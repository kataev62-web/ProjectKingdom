package ru.projectkingdom.engine;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;

import ru.projectkingdom.engine.proto.ObservationAck;
import ru.projectkingdom.engine.proto.ObservationBatch;
import ru.projectkingdom.engine.proto.PlanAck;
import ru.projectkingdom.engine.proto.PlanBatch;
import ru.projectkingdom.engine.proto.PlanTickRequest;

/**
 * Bridge between the Minecraft server and the Kingdom Engine.
 *
 * <p>The bridge never blocks the server tick: observations and plan requests are sent
 * asynchronously, and the answers are applied on a later tick on the server thread. When the
 * engine is not reachable the bridge degrades to the classic behaviour of the mod and keeps
 * retrying.</p>
 */
public final class KingdomEngineBridge {

    /** Collects the facts of the world that the engine needs. */
    public interface ObservationCollector {
        ObservationBatch collect(long serverTick);
    }

    private final KingdomEngineConfig config;
    private final KingdomEngineTransport transport;
    private final ObservationCollector collector;
    private final KingdomEngineExecutor executor;
    private final KingdomEngineStatus status = new KingdomEngineStatus();
    private final AtomicReference<PlanBatch> receivedPlans = new AtomicReference<>();
    private final AtomicReference<ObservationAck> lastAck = new AtomicReference<>();
    /** Plans that were already executed: the same plan is never executed twice. */
    private final java.util.Set<String> processedPlans =
            java.util.Collections.synchronizedSet(new java.util.LinkedHashSet<>());
    /** Journal of the executed plans: it survives the restart of the server. */
    private final KingdomEnginePlanJournal journal;
    /** The deliveries that wait for the real handover of the goods. */
    private final KingdomEngineDeliveryJournal deliveries;
    /** The physical operations that confirm the deliveries of the engine. */
    private final KingdomEngineOperations operations;
    private volatile long lastObservationTick = Long.MIN_VALUE / 2;
    private volatile long lastPlanTick = Long.MIN_VALUE / 2;

    /** A delivery that waits longer than this is given up: ten minutes of game time. */
    private static final long DELIVERY_TIMEOUT_TICKS = 12_000L;

    public KingdomEngineBridge(KingdomEngineConfig config, KingdomEngineTransport transport,
                               ObservationCollector collector, KingdomEngineExecutor executor) {
        this(config, transport, collector, executor, null);
    }

    public KingdomEngineBridge(KingdomEngineConfig config, KingdomEngineTransport transport,
                               ObservationCollector collector, KingdomEngineExecutor executor,
                               KingdomEnginePlanJournal journal) {
        this(config, transport, collector, executor, journal, null, null);
    }

    public KingdomEngineBridge(KingdomEngineConfig config, KingdomEngineTransport transport,
                               ObservationCollector collector, KingdomEngineExecutor executor,
                               KingdomEnginePlanJournal journal, KingdomEngineDeliveryJournal deliveries,
                               KingdomEngineOperations operations) {
        this.config = config;
        this.transport = transport;
        this.collector = collector;
        this.executor = executor;
        this.journal = journal;
        this.deliveries = deliveries;
        this.operations = operations;
    }

    public KingdomEngineStatus status() {
        return status;
    }

    /** Called on every server tick. */
    public void tick(long serverTick) {
        if (!config.enabled()) {
            return;
        }
        applyReceivedPlans(serverTick);
        confirmDeliveries(serverTick);
        readObservationResult(serverTick);
        if (serverTick - lastObservationTick >= config.observeIntervalTicks()) {
            lastObservationTick = serverTick;
            submitObservations(serverTick);
        }
        if (serverTick - lastPlanTick >= config.planIntervalTicks()) {
            lastPlanTick = serverTick;
            requestPlans(serverTick);
        }
    }

    private void submitObservations(long serverTick) {
        ObservationBatch batch;
        try {
            batch = collector.collect(serverTick);
        } catch (RuntimeException error) {
            status.recordFailure("observation collection failed: " + error, serverTick);
            return;
        }
        if (batch == null || batch.getObservationsCount() == 0) {
            return;
        }
        transport.submitObservations(batch).whenComplete((ack, error) -> {
            if (error != null) {
                status.recordFailure("submit observations failed: " + error, serverTick);
                return;
            }
            lastAck.set(ack);
            status.recordSuccess(ack.getEngineTick(), serverTick);
            status.countObservations(ack.getAccepted());
        });
    }

    private void requestPlans(long serverTick) {
        PlanTickRequest request = PlanTickRequest.newBuilder()
                .setEngineTick(serverTick)
                .setHorizon(1)
                .setIncludeBackground(true)
                .build();
        transport.planTick(request).whenComplete((batch, error) -> {
            if (error != null) {
                status.recordFailure("plan request failed: " + error, serverTick);
                return;
            }
            receivedPlans.set(batch);
            status.recordSuccess(batch.getEngineTick(), serverTick);
            status.countPlansReceived(batch.getPlansCount());
        });
    }

    private void readObservationResult(long serverTick) {
        ObservationAck ack = lastAck.getAndSet(null);
        if (ack == null) {
            return;
        }
        if (ack.getRejected() > 0 && !ack.getErrorsList().isEmpty()) {
            status.recordFailure("engine rejected " + ack.getRejected() + " observations", serverTick);
        }
    }

    private void applyReceivedPlans(long serverTick) {
        PlanBatch batch = receivedPlans.getAndSet(null);
        if (batch == null) {
            return;
        }
        for (ru.projectkingdom.engine.proto.Plan plan : batch.getPlansList()) {
            if (alreadyExecuted(plan.getPlanId())) {
                // The same plan was already executed: a repeated delivery must not
                // repeat the operation in the world. The engine is told that the
                // plan is known, so it does not plan it again.
                transport.acknowledgePlan(PlanAck.newBuilder()
                        .setPlanId(plan.getPlanId())
                        .setDedupKey(plan.getDedupKey())
                        .setApplied(false)
                        .setEngineTick(plan.getIssuedTick())
                        .setReason("the plan was already executed")
                        .build());
                continue;
            }
            PlanAck ack;
            try {
                ack = executor.execute(plan, serverTick);
            } catch (RuntimeException error) {
                ack = PlanAck.newBuilder()
                        .setPlanId(plan.getPlanId())
                        .setDedupKey(plan.getDedupKey())
                        .setApplied(false)
                        .setReason("execution failed: " + error)
                        .build();
            }
            if (deliveries != null && deliveries.byPlan(plan.getPlanId()) != null) {
                // The goods are on their way: the engine is told about the
                // delivery when the carrier really hands the goods over.
                status.countPendingDelivery();
                continue;
            }
            if (ack.getApplied()) {
                rememberPlan(plan.getPlanId());
                status.countApplied();
            } else {
                status.countRejected();
            }
            transport.acknowledgePlan(ack).whenComplete((result, error) -> {
                if (error != null) {
                    status.recordFailure("acknowledge failed: " + error, serverTick);
                }
            });
        }
    }

    /**
     * Confirms the deliveries whose goods really reached the destination.
     *
     * <p>The engine plans a delivery as one step, but the goods travel with the carrier: the
     * plan is confirmed only when the goods lie in the destination. A delivery that waits too
     * long is given up and reported to the engine as a refusal.</p>
     */
    private void confirmDeliveries(long serverTick) {
        if (deliveries == null || operations == null) {
            return;
        }
        for (KingdomEngineDeliveryJournal.Delivery delivery : deliveries.all()) {
            int expected = delivery.expected();
            int arrived = operations.deliveredAmount(delivery.toStorage(), delivery.resources(),
                    delivery.baseline());
            if (expected > 0 && arrived >= expected) {
                deliveries.close(delivery.planId());
                rememberPlan(delivery.planId());
                status.countApplied();
                acknowledge(delivery.planId(), "", true, arrived, "the goods were handed over", serverTick);
                continue;
            }
            if (serverTick - delivery.openedTick() > DELIVERY_TIMEOUT_TICKS) {
                deliveries.close(delivery.planId());
                status.countRejected();
                acknowledge(delivery.planId(), "", false, arrived,
                        "the carrier did not hand the goods over", serverTick);
            }
        }
    }

    /** Sends the answer of the mod to the engine. */
    private void acknowledge(String planId, String dedupKey, boolean applied, long amount, String reason,
                             long serverTick) {
        transport.acknowledgePlan(PlanAck.newBuilder()
                .setPlanId(planId)
                .setDedupKey(dedupKey)
                .setApplied(applied)
                .setActualAmount(amount)
                .setReason(reason)
                .setEngineTick(serverTick)
                .build()).whenComplete((result, error) -> {
                    if (error != null) {
                        status.recordFailure("acknowledge failed: " + error, serverTick);
                    }
                });
    }

    /** True when the plan was executed before, also before a restart of the server. */
    private boolean alreadyExecuted(String planId) {
        if (planId == null || planId.isEmpty()) {
            return false;
        }
        if (journal != null && journal.contains(planId)) {
            return true;
        }
        synchronized (processedPlans) {
            return processedPlans.contains(planId);
        }
    }

    /** Remembers a plan that was really executed. */
    private void rememberPlan(String planId) {
        if (planId == null || planId.isEmpty()) {
            return;
        }
        synchronized (processedPlans) {
            processedPlans.add(planId);
            while (processedPlans.size() > 4096) {
                java.util.Iterator<String> iterator = processedPlans.iterator();
                iterator.next();
                iterator.remove();
            }
        }
        if (journal != null) {
            journal.remember(planId);
        }
    }

    /** Closes the transport and releases the resources of the engine. */
    public void shutdown() {
        transport.close();
    }
}
