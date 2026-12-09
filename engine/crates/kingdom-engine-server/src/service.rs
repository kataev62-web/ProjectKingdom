//! The gRPC service of the Kingdom Engine.

use std::collections::BTreeSet;
use std::pin::Pin;
use std::sync::Arc;

use kingdom_engine_core::api::Engine;
use kingdom_engine_proto::v1 as pb;
use kingdom_engine_proto::v1::kingdom_engine_server::KingdomEngine;
use tokio::sync::mpsc;
use tokio_stream::wrappers::ReceiverStream;
use tokio_stream::Stream;
use tonic::{Request, Response, Status};

/// Service implementation.
#[derive(Clone)]
pub struct EngineService {
    engine: Arc<Engine>,
}

impl EngineService {
    pub fn new(engine: Arc<Engine>) -> Self {
        Self { engine }
    }
}

type SessionStream = Pin<Box<dyn Stream<Item = Result<pb::ServerMessage, Status>> + Send + 'static>>;

#[tonic::async_trait]
impl KingdomEngine for EngineService {
    async fn submit_observations(
        &self,
        request: Request<pb::ObservationBatch>,
    ) -> Result<Response<pb::ObservationAck>, Status> {
        let batch = request.into_inner();
        let (observations, game_time, chunks) = kingdom_engine_proto::observation_batch_from_proto(&batch);
        let ack = self.engine.submit_observations(observations, game_time, chunks);
        self.engine.save().map_err(|e| Status::unavailable(e.to_string()))?;
        Ok(Response::new(pb::ObservationAck {
            accepted: ack.accepted,
            duplicates: ack.duplicates,
            rejected: ack.rejected,
            engine_tick: ack.engine_tick,
            errors: ack.errors,
        }))
    }

    async fn plan_tick(
        &self,
        request: Request<pb::PlanTickRequest>,
    ) -> Result<Response<pb::PlanBatch>, Status> {
        let request = request.into_inner();
        let focus: BTreeSet<kingdom_engine_core::ids::ChunkKey> = request
            .focus_chunks
            .iter()
            .map(|chunk| {
                kingdom_engine_core::ids::ChunkKey::new(chunk.dimension.clone(), chunk.chunk_x, chunk.chunk_z)
            })
            .collect();
        self.engine.enqueue_background_work();
        let outcome = self.engine.plan_tick(request.horizon.max(1) as u32, request.include_background, focus);
        self.engine.save().map_err(|e| Status::unavailable(e.to_string()))?;
        Ok(Response::new(pb::PlanBatch {
            engine_tick: outcome.engine_tick,
            plans: outcome
                .plans
                .iter()
                .map(kingdom_engine_proto::plan_to_proto)
                .collect(),
            events: outcome
                .events
                .iter()
                .map(kingdom_engine_proto::event_to_proto)
                .collect(),
        }))
    }

    async fn get_plans(&self, request: Request<pb::GetPlansRequest>) -> Result<Response<pb::PlanBatch>, Status> {
        let request = request.into_inner();
        let (plans, tick) = self.engine.with_state(|state| {
            let plans: Vec<kingdom_engine_core::plans::PlanEnvelope> = if request.plan_id.is_empty() {
                state.plans.plans_of_tick(request.engine_tick).into_iter().cloned().collect()
            } else {
                state
                    .plans
                    .issued
                    .get(&request.plan_id)
                    .cloned()
                    .into_iter()
                    .collect()
            };
            (plans, state.engine_tick)
        });
        Ok(Response::new(pb::PlanBatch {
            engine_tick: tick,
            plans: plans.iter().map(kingdom_engine_proto::plan_to_proto).collect(),
            events: Vec::new(),
        }))
    }

    async fn acknowledge_plan(
        &self,
        request: Request<pb::PlanAck>,
    ) -> Result<Response<pb::PlanAckResult>, Status> {
        let ack = kingdom_engine_proto::ack_from_proto(&request.into_inner());
        let result = self.engine.acknowledge_plan(ack);
        self.engine.save().map_err(|e| Status::unavailable(e.to_string()))?;
        Ok(Response::new(pb::PlanAckResult {
            accepted: result.accepted,
            dedup_key: String::new(),
            duplicate: result.duplicate,
            engine_tick: result.engine_tick,
        }))
    }

    type SessionStream = SessionStream;

    async fn session(
        &self,
        request: Request<tonic::Streaming<pb::ClientMessage>>,
    ) -> Result<Response<Self::SessionStream>, Status> {
        let mut inbound = request.into_inner();
        let (tx, rx) = mpsc::channel(256);
        let engine = Arc::clone(&self.engine);
        tokio::spawn(async move {
            loop {
                let message = match inbound.message().await {
                    Ok(Some(message)) => message,
                    Ok(None) => break,
                    Err(status) => {
                        let _ = tx.send(Err(status)).await;
                        break;
                    }
                };
                let outbound = match message.body {
                    Some(pb::client_message::Body::Observations(batch)) => {
                        let (observations, game_time, chunks) =
                            kingdom_engine_proto::observation_batch_from_proto(&batch);
                        let ack = engine.submit_observations(observations, game_time, chunks);
                        Some(pb::ServerMessage {
                            body: Some(pb::server_message::Body::Event(pb::EngineEvent {
                                tick: ack.engine_tick,
                                kind: "observations".to_string(),
                                subject: format!("accepted={}", ack.accepted),
                                detail: format!("duplicates={}, rejected={}", ack.duplicates, ack.rejected),
                                amount: ack.accepted as i64,
                            })),
                        })
                    }
                    Some(pb::client_message::Body::Ack(ack)) => {
                        let ack = kingdom_engine_proto::ack_from_proto(&ack);
                        let result = engine.acknowledge_plan(ack);
                        Some(pb::ServerMessage {
                            body: Some(pb::server_message::Body::Event(pb::EngineEvent {
                                tick: result.engine_tick,
                                kind: "plan_ack".to_string(),
                                subject: String::new(),
                                detail: format!("accepted={}, duplicate={}", result.accepted, result.duplicate),
                                amount: 0,
                            })),
                        })
                    }
                    None => None,
                };
                if let Some(outbound) = outbound {
                    if let Err(error) = engine.save() {
                        let _ = tx.send(Err(Status::unavailable(error.to_string()))).await;
                        break;
                    }
                    if tx.send(Ok(outbound)).await.is_err() {
                        break;
                    }
                }
            }
        });
        Ok(Response::new(Box::pin(ReceiverStream::new(rx))))
    }

    async fn get_state(&self, request: Request<pb::GetStateRequest>) -> Result<Response<pb::EngineState>, Status> {
        let request = request.into_inner();
        let state = self.engine.with_state(|state| {
            kingdom_engine_proto::state_to_proto(state, request.include_entities)
        });
        Ok(Response::new(state))
    }

    async fn get_metrics(&self, request: Request<pb::GetMetricsRequest>) -> Result<Response<pb::Metrics>, Status> {
        let reset = request.into_inner().reset;
        let metrics = self.engine.metrics(reset);
        Ok(Response::new(kingdom_engine_proto::metrics_to_proto(&metrics)))
    }

    async fn health(&self, _request: Request<pb::HealthRequest>) -> Result<Response<pb::HealthResponse>, Status> {
        let health = self.engine.health();
        Ok(Response::new(pb::HealthResponse {
            healthy: health.healthy,
            engine_tick: health.engine_tick,
            version: health.version,
            storage_state: health.storage_state,
            degraded: health.degraded,
        }))
    }

    async fn export_snapshot(
        &self,
        _request: Request<pb::ExportRequest>,
    ) -> Result<Response<pb::Snapshot>, Status> {
        let (json, checksum) = self.engine.export_snapshot();
        Ok(Response::new(pb::Snapshot { json, schema_version: kingdom_engine_core::SCHEMA_VERSION, checksum }))
    }

    async fn import_snapshot(
        &self,
        request: Request<pb::ImportRequest>,
    ) -> Result<Response<pb::ImportResult>, Status> {
        let request = request.into_inner();
        let outcome = self.engine.import_snapshot(&request.json, request.dry_run);
        Ok(Response::new(pb::ImportResult {
            applied: outcome.applied,
            message: outcome.message,
            entities: outcome.entities,
        }))
    }

    async fn migrate(&self, request: Request<pb::MigrateRequest>) -> Result<Response<pb::MigrateResult>, Status> {
        let request = request.into_inner();
        let outcome = self.engine.migrate(request.target_version, request.dry_run);
        Ok(Response::new(pb::MigrateResult {
            applied: outcome.applied,
            from_version: outcome.from_version,
            to_version: outcome.to_version,
            message: outcome.message,
        }))
    }
}
