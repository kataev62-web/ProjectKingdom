package ru.projectkingdom.engine;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.Set;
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
    private final ConcurrentLinkedQueue<PlanBatch> receivedPlans = new ConcurrentLinkedQueue<>();
    private final Set<String> acknowledgementsInFlight = ConcurrentHashMap.newKeySet();
    private final ConcurrentLinkedQueue<PlanAck> confirmed = new ConcurrentLinkedQueue<>();
    private final AtomicReference<ObservationAck> lastAck = new AtomicReference<>();
    /** Plans that were already executed: the same plan is never executed twice. */
    private final java.util.Set<String> processedPlans =
            java.util.Collections.synchronizedSet(new java.util.LinkedHashSet<>());
    /** Journal of the executed plans: it survives the restart of the server. */
    private final KingdomEnginePlanJournal journal;
    private volatile long lastObservationTick = Long.MIN_VALUE / 2;
    private volatile long lastPlanTick = Long.MIN_VALUE / 2;

    public KingdomEngineBridge(KingdomEngineConfig config, KingdomEngineTransport transport,
                               ObservationCollector collector, KingdomEngineExecutor executor) {
        this(config, transport, collector, executor, null);
    }

    public KingdomEngineBridge(KingdomEngineConfig config, KingdomEngineTransport transport,
                               ObservationCollector collector, KingdomEngineExecutor executor,
                               KingdomEnginePlanJournal journal) {
        this.config = config;
        this.transport = transport;
        this.collector = collector;
        this.executor = executor;
        this.journal = journal == null ? new KingdomEnginePlanJournal() : journal;
    }

    public KingdomEngineStatus status() {
        return status;
    }

    /** Called on every server tick. */
    public void tick(long serverTick) {
        if (!config.enabled()) {
            return;
        }
        for (PlanAck ack; (ack = confirmed.poll()) != null;) {
            journal.confirmed(ack);
        }
        if (serverTick % 20 == 0) {
            journal.pending().forEach(ack -> sendReceipt(ack, serverTick));
        }
        for (PlanBatch batch; (batch = receivedPlans.poll()) != null;) {
            applyReceivedPlans(batch, serverTick);
        }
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

    private void applyReceivedPlans(PlanBatch batch, long serverTick) {
        for (ru.projectkingdom.engine.proto.Plan plan : batch.getPlansList()) {
            PlanAck outstanding = journal.pending(plan.getPlanId());
            if (outstanding != null) {
                sendReceipt(outstanding, serverTick);
                continue;
            }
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
                ack = executor.execute(plan);
            } catch (RuntimeException error) {
                ack = PlanAck.newBuilder()
                        .setPlanId(plan.getPlanId())
                        .setDedupKey(plan.getDedupKey())
                        .setApplied(false)
                        .setReason("execution failed: " + error)
                        .build();
            }
            if (ack.getApplied()) {
                rememberPlan(plan.getPlanId());
                status.countApplied();
            } else {
                status.countRejected();
            }
            journal.queue(ack);
            sendReceipt(ack, serverTick);
        }
    }

    private void sendReceipt(PlanAck ack, long serverTick) {
        String id = ack.getPlanId();
        if (!acknowledgementsInFlight.add(id)) {
            return;
        }
        transport.acknowledgePlan(ack).whenComplete((result, error) -> {
            if (error == null && (result.getAccepted() || result.getDuplicate())) {
                confirmed.add(ack);
            } else if (error != null) {
                status.recordFailure("acknowledge failed: " + error, serverTick);
            }
            acknowledgementsInFlight.remove(id);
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
