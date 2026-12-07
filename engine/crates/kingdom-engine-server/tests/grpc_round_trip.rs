//! End-to-end test of the gRPC surface of the Kingdom Engine.
//!
//! The test starts the real server on a free loopback port and talks to it with the generated
//! client: health, observations, plans and acknowledgements.

use std::time::Duration;

use kingdom_engine_core::api::{Engine, EngineConfig};
use kingdom_engine_proto::v1 as pb;
use kingdom_engine_proto::v1::kingdom_engine_client::KingdomEngineClient;
use tokio::net::TcpListener;
use tokio_stream::wrappers::TcpListenerStream;
use tonic::transport::Server;

#[tokio::test]
async fn the_client_and_the_server_exchange_observations_and_plans() {
    let engine = std::sync::Arc::new(
        Engine::new(EngineConfig {
            data_dir: std::env::temp_dir().join(format!("kingdom-engine-grpc-{}", std::process::id())),
            workers: 1,
            plan_ttl_ticks: 1000,
            autosave_ticks: 1000,
            seed: 11,
            ephemeral: true,
        })
        .expect("engine starts"),
    );

    let listener = TcpListener::bind("127.0.0.1:0").await.expect("bind");
    let address = listener.local_addr().expect("address");
    let service = pb::kingdom_engine_server::KingdomEngineServer::new(kingdom_engine_server::EngineService::new(
        engine.clone(),
    ));
    let server = Server::builder().add_service(service).serve_with_incoming(TcpListenerStream::new(listener));
    tokio::spawn(async move {
        let _ = server.await;
    });

    let mut client = KingdomEngineClient::connect(format!("http://{}", address))
        .await
        .expect("client connects");

    let health = client
        .health(pb::HealthRequest::default())
        .await
        .expect("health call")
        .into_inner();
    assert_eq!(health.engine_tick, 0);
    assert!(health.version.contains("0.1"), "unexpected version: {}", health.version);

    let mut batch = pb::ObservationBatch {
        engine_tick: 1,
        game_time: 6000,
        ..Default::default()
    };
    batch
        .observations
        .push(kingdom_engine_proto::sample_npc_observation("7", "Шахтёр"));
    let ack = client
        .submit_observations(batch)
        .await
        .expect("observations are accepted")
        .into_inner();
    assert_eq!(ack.accepted, 1);
    assert_eq!(ack.rejected, 0);

    let request = pb::PlanTickRequest {
        engine_tick: 1,
        horizon: 1,
        include_background: true,
        ..Default::default()
    };
    let plans = client.plan_tick(request).await.expect("plan request").into_inner();
    assert_eq!(plans.engine_tick, 1);

    let ack = pb::PlanAck {
        plan_id: "plan-1".to_string(),
        dedup_key: "key-1".to_string(),
        applied: false,
        ..Default::default()
    };
    let result = client.acknowledge_plan(ack).await.expect("acknowledgement").into_inner();
    assert!(result.accepted);

    let request = pb::GetStateRequest {
        include_entities: true,
        ..Default::default()
    };
    let snapshot = client.get_state(request).await.expect("state").into_inner();
    assert_eq!(snapshot.npc_count, 1);
    assert_eq!(snapshot.engine_tick, 1);

    let metrics = client
        .get_metrics(pb::GetMetricsRequest::default())
        .await
        .expect("metrics")
        .into_inner();
    assert_eq!(metrics.observations_total, 1);
    assert_eq!(metrics.ticks_total, 1);

    tokio::time::sleep(Duration::from_millis(50)).await;
}
