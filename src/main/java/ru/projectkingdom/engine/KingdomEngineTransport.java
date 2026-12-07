package ru.projectkingdom.engine;

import java.util.concurrent.CompletableFuture;

import ru.projectkingdom.engine.proto.HealthRequest;
import ru.projectkingdom.engine.proto.HealthResponse;
import ru.projectkingdom.engine.proto.ObservationAck;
import ru.projectkingdom.engine.proto.ObservationBatch;
import ru.projectkingdom.engine.proto.PlanAck;
import ru.projectkingdom.engine.proto.PlanAckResult;
import ru.projectkingdom.engine.proto.PlanBatch;
import ru.projectkingdom.engine.proto.PlanTickRequest;

/**
 * Transport between the Java mod and the Kingdom Engine.
 *
 * <p>Every call is asynchronous: the server tick thread must never block on the engine. A
 * transport implementation may fail; the bridge treats a failure as "engine unavailable" and keeps
 * the game working with the classic behaviour.</p>
 */
public interface KingdomEngineTransport extends AutoCloseable {

    /** Sends the observations of the world to the engine. */
    CompletableFuture<ObservationAck> submitObservations(ObservationBatch batch);

    /** Asks the engine for the plans of the next window. */
    CompletableFuture<PlanBatch> planTick(PlanTickRequest request);

    /** Reports the real result of an executed plan. */
    CompletableFuture<PlanAckResult> acknowledgePlan(PlanAck ack);

    /** Checks whether the engine is alive. */
    CompletableFuture<HealthResponse> health();

    /** True when the transport currently has a usable connection. */
    boolean connected();

    @Override
    void close();
}
