package ru.projectkingdom.engine;

import java.util.concurrent.atomic.AtomicLong;

/** Live state of the bridge between the mod and the Kingdom Engine. */
public final class KingdomEngineStatus {

    private final AtomicLong observationsSent = new AtomicLong();
    private final AtomicLong plansReceived = new AtomicLong();
    private final AtomicLong plansApplied = new AtomicLong();
    private final AtomicLong plansRejected = new AtomicLong();
    private final AtomicLong deliveriesPending = new AtomicLong();
    private final AtomicLong failures = new AtomicLong();
    private volatile boolean degraded = true;
    private volatile String lastError = "";
    private volatile long engineTick = 0L;
    private volatile long lastContactTick = 0L;

    public long observationsSent() {
        return observationsSent.get();
    }

    public long plansReceived() {
        return plansReceived.get();
    }

    public long plansApplied() {
        return plansApplied.get();
    }

    public long plansRejected() {
        return plansRejected.get();
    }

    /** The deliveries that wait for the real handover of the goods. */
    public long deliveriesPending() {
        return deliveriesPending.get();
    }

    public long failures() {
        return failures.get();
    }

    /** True when the engine is not reachable and the game runs without it. */
    public boolean degraded() {
        return degraded;
    }

    public String lastError() {
        return lastError;
    }

    public long engineTick() {
        return engineTick;
    }

    public long lastContactTick() {
        return lastContactTick;
    }

    public void recordSuccess(long engineTick, long serverTick) {
        this.degraded = false;
        this.lastError = "";
        this.engineTick = engineTick;
        this.lastContactTick = serverTick;
    }

    public void recordFailure(String error, long serverTick) {
        this.degraded = true;
        this.lastError = error == null ? "" : error;
        this.lastContactTick = serverTick;
        failures.incrementAndGet();
    }

    public void countObservations(long count) {
        observationsSent.addAndGet(count);
    }

    public void countPlansReceived(long count) {
        plansReceived.addAndGet(count);
    }

    public void countApplied() {
        plansApplied.incrementAndGet();
    }

    public void countRejected() {
        plansRejected.incrementAndGet();
    }

    /** Counts a delivery that waits for the carrier. */
    public void countPendingDelivery() {
        deliveriesPending.incrementAndGet();
    }

    @Override
    public String toString() {
        return "observations=" + observationsSent.get()
                + " plans=" + plansReceived.get()
                + " applied=" + plansApplied.get()
                + " rejected=" + plansRejected.get()
                + " failures=" + failures.get()
                + (degraded ? " degraded" : " connected");
    }
}
