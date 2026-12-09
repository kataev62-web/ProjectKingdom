package ru.projectkingdom.engine;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.StreamObserver;
import ru.projectkingdom.engine.proto.HealthRequest;
import ru.projectkingdom.engine.proto.HealthResponse;
import ru.projectkingdom.engine.proto.KingdomEngineGrpc;
import ru.projectkingdom.engine.proto.ObservationAck;
import ru.projectkingdom.engine.proto.ObservationBatch;
import ru.projectkingdom.engine.proto.PlanAck;
import ru.projectkingdom.engine.proto.PlanAckResult;
import ru.projectkingdom.engine.proto.PlanBatch;
import ru.projectkingdom.engine.proto.PlanTickRequest;

/**
 * gRPC transport of the Kingdom Engine.
 *
 * <p>The channel talks to the engine process over plain HTTP/2 on the loopback interface. Every
 * call has a deadline so that a stuck engine cannot block the server for long.</p>
 */
public final class KingdomEngineGrpcTransport implements KingdomEngineTransport {

    private final ManagedChannel channel;
    private final KingdomEngineGrpc.KingdomEngineStub stub;
    private final int timeoutMillis;
    private final AtomicBoolean connected = new AtomicBoolean(false);

    public KingdomEngineGrpcTransport(String host, int port, int timeoutMillis) {
        this.timeoutMillis = timeoutMillis;
        // The channel names its own resolver: the default resolver of the
        // bundled gRPC runtime is not the one of the host names.
        KingdomEngineAddressProvider.register();
        this.channel = ManagedChannelBuilder.forTarget(KingdomEngineAddressProvider.target(host, port))
                .usePlaintext()
                .maxInboundMessageSize(16 * 1024 * 1024)
                .build();
        this.stub = KingdomEngineGrpc.newStub(channel);
    }

    @Override
    public CompletableFuture<ObservationAck> submitObservations(ObservationBatch batch) {
        return call(observer -> stub.submitObservations(batch, observer));
    }

    @Override
    public CompletableFuture<PlanBatch> planTick(PlanTickRequest request) {
        return call(observer -> stub.planTick(request, observer));
    }

    @Override
    public CompletableFuture<PlanAckResult> acknowledgePlan(PlanAck ack) {
        return call(observer -> stub.acknowledgePlan(ack, observer));
    }

    @Override
    public CompletableFuture<HealthResponse> health() {
        return call(observer -> stub.health(HealthRequest.newBuilder().build(), observer));
    }

    @Override
    public boolean connected() {
        return connected.get();
    }

    @Override
    public void close() {
        connected.set(false);
        channel.shutdown();
        try {
            channel.awaitTermination(2, TimeUnit.SECONDS);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
        }
    }

    private <T> CompletableFuture<T> call(java.util.function.Consumer<StreamObserver<T>> request) {
        CompletableFuture<T> future = new CompletableFuture<>();
        try {
            request.accept(new StreamObserver<T>() {
                @Override
                public void onNext(T value) {
                    connected.set(true);
                    future.complete(value);
                }

                @Override
                public void onError(Throwable error) {
                    connected.set(false);
                    future.completeExceptionally(error instanceof StatusRuntimeException
                            ? error
                            : new StatusRuntimeException(io.grpc.Status.UNKNOWN.withCause(error)));
                }

                @Override
                public void onCompleted() {
                    connected.set(true);
                }
            });
        } catch (RuntimeException error) {
            connected.set(false);
            future.completeExceptionally(error);
        }
        return future.orTimeout(timeoutMillis, TimeUnit.MILLISECONDS);
    }
}
