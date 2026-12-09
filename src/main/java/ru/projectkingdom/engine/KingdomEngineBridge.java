package ru.projectkingdom.engine;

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
 *
 * <p>Every plan is applied exactly once. The receipt of a plan lives in the durable journal, so
 * a repeated delivery of the same plan after the restart of the server never repeats the
 * operation in the world: the bridge only sends the receipt again.</p>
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
    private final java.util.Queue<PlanBatch> receivedPlans = new java.util.concurrent.ConcurrentLinkedQueue<>();
    private final java.util.Set<String> acknowledgementsInFlight = java.util.concurrent.ConcurrentHashMap.newKeySet();
    /** The receipts that the engine confirmed: they leave the durable journal. */
    private final java.util.Queue<PlanAck> confirmed = new java.util.concurrent.ConcurrentLinkedQueue<>();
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

    /** A delivery that waits longer than this is given up. */
    private static final long DELIVERY_TIMEOUT_TICKS = 12_000L;

    /** The outstanding receipts are sent again every second. */
    private static final long RECEIPT_INTERVAL_TICKS = 20L;

    public KingdomEngineBridge(KingdomEngineConfig config, KingdomEngineTransport transport,
                               ObservationCollector collector, KingdomEngineExecutor executor) {
        this(config, transport, collector, executor, null, null, null);
    }

    public KingdomEngineBridge(KingdomEngineConfig config, KingdomEngineTransport transport,
                               ObservationCollector collector, KingdomEngineExecutor executor,
                               KingdomEnginePlanJournal journal) {
        this(config, transport, collector, executor, journal, null, null);
    }

    public KingdomEngineBridge(KingdomEngineConfig config, KingdomEngineTransport transport,
                               ObservationCollector collector, KingdomEngineExecutor executor,
                               KingdomEnginePlanJournal journal,
                               KingdomEngineDeliveryJournal deliveries,
                               KingdomEngineOperations operations) {
        this.config = config;
        this.transport = transport;
        this.collector = collector;
        this.executor = executor;
        this.journal = journal == null ? new KingdomEnginePlanJournal() : journal;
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
        // The receipts that the engine confirmed leave the durable journal.
        for (PlanAck ack; (ack = confirmed.poll()) != null;) {
            journal.confirmed(ack);
        }
        // Every second the outstanding receipts are sent again: a lost receipt
        // does not stop the engine and does not repeat the operation.
        if (serverTick % RECEIPT_INTERVAL_TICKS == 0) {
            for (PlanAck ack : journal.pending()) {
                sendReceipt(ack, serverTick);
            }
        }
        for (PlanBatch batch; (batch = receivedPlans.poll()) != null;) {
            applyReceivedPlans(batch, serverTick);
        }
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
            receivedPlans.add(batch);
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

    /**
     * Applies the plans of one batch of the engine.
     *
     * <p>A plan that already has a receipt in the journal is not executed again: the bridge only
     * sends the receipt again, so the world never sees the same operation twice.</p>
     */
    private void applyReceivedPlans(PlanBatch batch, long serverTick) {
        for (ru.projectkingdom.engine.proto.Plan plan : batch.getPlansList()) {
            String planId = plan.getPlanId();
            PlanAck outstanding = journal.pending(planId);
            if (outstanding != null) {
                // The receipt of this plan is still on its way.
                sendReceipt(outstanding, serverTick);
                continue;
            }
            if (alreadyExecuted(planId)) {
                // The same plan was already executed: a repeated delivery must not
                // repeat the operation in the world. The engine is told that the
                // plan is known, so it does not plan it again.
                PlanAck known = PlanAck.newBuilder()
                        .setPlanId(planId)
                        .setDedupKey(plan.getDedupKey())
                        .setApplied(false)
                        .setEngineTick(plan.getIssuedTick())
                        .setReason("the plan was already executed")
                        .build();
                journal.queue(known);
                sendReceipt(known, serverTick);
                continue;
            }
            PlanAck ack;
            try {
                ack = executor.execute(plan, serverTick);
            } catch (RuntimeException error) {
                ack = PlanAck.newBuilder()
                        .setPlanId(planId)
                        .setDedupKey(plan.getDedupKey())
                        .setApplied(false)
                        .setReason("execution failed: " + error)
                        .build();
            }
            if (deliveries != null && deliveries.byPlan(planId) != null) {
                // The goods are on their way: the engine is told about the
                // delivery when the carrier really hands the goods over.
                status.countPendingDelivery();
                continue;
            }
            if (ack.getApplied()) {
                rememberPlan(planId);
                status.countApplied();
            } else {
                status.countRejected();
            }
            journal.queue(ack);
            sendReceipt(ack, serverTick);
        }
    }

    /**
     * Confirms the deliveries whose goods really reached the destination.
     *
     * <p>The engine plans a delivery as one step, but the goods travel with the carrier: the
     * plan is confirmed only when the goods lie in the destination. A delivery that waits too
     * long is given up and reported as a refusal.</p>
     */
    private void confirmDeliveries(long serverTick) {
        if (deliveries == null || operations == null) {
            return;
        }
        for (KingdomEngineDeliveryJournal.Delivery delivery : deliveries.all()) {
            int expected = delivery.expected();
            int arrived = operations.deliveredAmount(delivery.toStorage(), delivery.resources(), delivery.baseline());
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
                acknowledge(delivery.planId(), "", false, arrived, "the carrier did not hand the goods over", serverTick);
            }
        }
    }

    /**
     * Sends the answers of the world to the engine.
     *
     * @param planId the plan the answer belongs to
     * @param dedupKey the key that keeps the plan unique
     * @param applied true when the world really did the work
     * @param amount the goods that really moved
     * @param reason the reason of the answer
     * @param serverTick the tick of the server
     */
    private void acknowledge(String planId, String dedupKey, boolean applied, long amount, String reason,
                             long serverTick) {
        PlanAck ack = PlanAck.newBuilder()
                .setPlanId(planId)
                .setDedupKey(dedupKey)
                .setApplied(applied)
                .setActualAmount(amount)
                .setReason(reason)
                .setEngineTick(serverTick)
                .build();
        journal.queue(ack);
        sendReceipt(ack, serverTick);
    }

    /**
     * Sends one receipt to the engine.
     *
     * <p>Only one receipt of a plan is on its way at a time. The receipt leaves the durable
     * journal when the engine confirms it, so a lost receipt is sent again on the next tick
     * without a new plan.</p>
     */
    private void sendReceipt(PlanAck ack, long serverTick) {
        String id = ack.getPlanId();
        if (id == null || id.isEmpty() || !acknowledgementsInFlight.add(id)) {
            return;
        }
        transport.acknowledgePlan(ack).whenComplete((result, error) -> {
            if (error != null) {
                status.recordFailure("acknowledge failed: " + error, serverTick);
            } else if (result.getAccepted() || result.getDuplicate()) {
                confirmed.add(ack);
            }
            acknowledgementsInFlight.remove(id);
        });
    }

    /** True when the plan was executed before, also before a restart of the server. */
    private boolean alreadyExecuted(String planId) {
        if (planId == null || planId.isEmpty()) {
            return false;
        }
        if (journal.contains(planId)) {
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
        journal.remember(planId);
    }

    /** Closes the transport and releases the resources of the engine. */
    public void shutdown() {
        transport.close();
    }
}
