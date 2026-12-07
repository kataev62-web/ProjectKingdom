package ru.projectkingdom.engine;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import io.grpc.Server;
import io.grpc.ServerBuilder;
import io.grpc.stub.StreamObserver;
import ru.projectkingdom.engine.proto.HealthRequest;
import ru.projectkingdom.engine.proto.HealthResponse;
import ru.projectkingdom.engine.proto.KingdomEngineGrpc;

/**
 * The real transport against a real server.
 *
 * <p>The bridge used to be covered only by a fake transport, so a channel that
 * could not resolve the address of the engine stayed unnoticed: the game
 * reported "the engine is not connected" and nothing else.</p>
 */
final class KingdomEngineGrpcTransportTest {

    /** The transport must reach a running server over the loopback interface. */
    @Test void theTransportAnswersTheHealthCallOfARealServer() throws Exception {
        Server server = ServerBuilder.forPort(0)
                .addService(new KingdomEngineGrpc.KingdomEngineImplBase() {
                    @Override
                    public void health(HealthRequest request, StreamObserver<HealthResponse> observer) {
                        observer.onNext(HealthResponse.newBuilder().setHealthy(true).build());
                        observer.onCompleted();
                    }
                })
                .build()
                .start();
        try {
            try (KingdomEngineGrpcTransport transport =
                         new KingdomEngineGrpcTransport("127.0.0.1", server.getPort(), 5000)) {
                HealthResponse response = transport.health().get(10, TimeUnit.SECONDS);
                assertTrue(response.getHealthy(), "движок должен ответить на проверку связи");
                assertTrue(transport.connected(), "транспорт должен считать соединение живым");
            }
        } finally {
            server.shutdownNow();
        }
    }
}
