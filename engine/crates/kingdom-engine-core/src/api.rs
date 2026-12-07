//! The public facade of the engine.
//!
//! The gRPC layer (and the tests) talk to the engine through this struct. It
//! owns the state, the storage and the worker pool, and it guarantees that
//! the world is only touched through plans.

use std::collections::{BTreeMap, BTreeSet, HashSet};
use std::path::PathBuf;
use std::sync::{Arc, RwLock};
use std::time::Instant;

use serde::{Deserialize, Serialize};

use crate::domain::economy::Warehouse;
use crate::ids::{ChunkKey, EnterpriseId, NpcId, WarehouseId};
use crate::ingest::{apply_observation, fingerprint};
use crate::ledger::LedgerError;
use crate::money::Money;
use crate::observations::{Metrics, Observation, ObservationAck};
use crate::perf::{BackgroundJob, JobPayload, Scheduler};
use crate::plans::{PlanAck, PlanEnvelope};
use crate::state::{EngineState, SCHEMA_VERSION, TICKS_PER_HOUR};
use crate::storage::{migrations, EngineStorage, FileStorage, JournalRecord, MemoryStorage, StorageError};
use crate::systems::{delivery_route, run_pipeline, EngineEvent, StepContext};

/// Configuration of the engine.
#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct EngineConfig {
    pub data_dir: PathBuf,
    pub workers: usize,
    /// Lifetime of a plan in ticks.
    pub plan_ttl_ticks: u64,
    /// Number of ticks between two automatic saves.
    pub autosave_ticks: u64,
    pub seed: u64,
    /// When true the state is kept in memory only.
    pub ephemeral: bool,
}

impl Default for EngineConfig {
    fn default() -> Self {
        Self {
            data_dir: PathBuf::from("kingdom-engine-data"),
            workers: 2,
            plan_ttl_ticks: TICKS_PER_HOUR,
            autosave_ticks: 20_000,
            seed: 0x5EED_1234_ABCD_0001,
            ephemeral: false,
        }
    }
}

/// Plans and events produced by one tick.
#[derive(Clone, Debug, Default, PartialEq)]
pub struct PlanOutcome {
    pub engine_tick: u64,
    pub plans: Vec<PlanEnvelope>,
    pub events: Vec<EngineEvent>,
}

/// Summary of an entity, used by the state API.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct EntitySummary {
    pub kind: String,
    pub id: String,
    pub name: String,
    pub parent: String,
    pub state: String,
    pub balance: Money,
}

/// Snapshot of the engine state for the API.
#[derive(Clone, Debug, Default, PartialEq)]
pub struct StateSnapshot {
    pub engine_tick: u64,
    pub schema_version: u32,
    pub game_time: i64,
    pub game_day: i32,
    pub npc_count: usize,
    pub household_count: usize,
    pub enterprise_count: usize,
    pub settlement_count: usize,
    pub nation_count: usize,
    pub bank_count: usize,
    pub open_plans: usize,
    pub money_supply: Money,
    pub entities: Vec<EntitySummary>,
    pub degraded: bool,
    pub queue_depth: usize,
}

/// Result of a plan acknowledgement.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct PlanAckResult {
    pub accepted: bool,
    pub duplicate: bool,
    pub engine_tick: u64,
}

/// Health of the engine.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct HealthStatus {
    pub healthy: bool,
    pub engine_tick: u64,
    pub storage_state: String,
    pub degraded: bool,
    pub version: String,
}

/// Result of an import.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct ImportOutcome {
    pub applied: bool,
    pub message: String,
    pub entities: u64,
}

/// Result of a migration.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct MigrateOutcome {
    pub applied: bool,
    pub from_version: u32,
    pub to_version: u32,
    pub message: String,
}

/// The engine.
pub struct Engine {
    state: RwLock<EngineState>,
    storage: Arc<dyn EngineStorage>,
    scheduler: Scheduler,
    config: EngineConfig,
    seen_observations: RwLock<HashSet<String>>,
    version: String,
}

impl Engine {
    /// Creates an engine and loads the persisted state.
    pub fn new(config: EngineConfig) -> Result<Self, StorageError> {
        let storage: Arc<dyn EngineStorage> = if config.ephemeral {
            Arc::new(MemoryStorage::new())
        } else {
            Arc::new(FileStorage::new(config.data_dir.clone()))
        };
        let mut state = storage.load()?.unwrap_or_default();
        state.rng_seed = config.seed;
        state.plans.ttl_ticks = config.plan_ttl_ticks;
        state.metrics.worker_threads = config.workers as u32;
        let scheduler = Scheduler::spawn(config.workers);
        Ok(Self {
            state: RwLock::new(state),
            storage,
            scheduler,
            config,
            seen_observations: RwLock::new(HashSet::new()),
            version: env!("CARGO_PKG_VERSION").to_string(),
        })
    }

    pub fn config(&self) -> &EngineConfig {
        &self.config
    }

    pub fn scheduler(&self) -> &Scheduler {
        &self.scheduler
    }

    /// Runs a closure with the state of the engine.
    pub fn with_state<R>(&self, action: impl FnOnce(&mut EngineState) -> R) -> R {
        let mut guard = self.state.write().expect("state lock");
        action(&mut guard)
    }

    /// Ingests the observations reported by the Java mod.
    pub fn submit_observations(
        &self,
        observations: Vec<Observation>,
        game_time: i64,
        loaded_chunks: BTreeSet<ChunkKey>,
    ) -> ObservationAck {
        let mut ack = ObservationAck::default();
        let mut seen = self.seen_observations.write().expect("observation lock");
        let mut state = self.state.write().expect("state lock");
        ack.engine_tick = state.engine_tick;
        state.game_time = game_time;
        state.loaded_chunks = loaded_chunks;
        for observation in observations {
            let key = fingerprint(&observation);
            if seen.contains(&key) {
                ack.duplicates += 1;
                continue;
            }
            if seen.len() > 100_000 {
                seen.clear();
            }
            seen.insert(key);
            match apply_observation(&mut state, &observation) {
                Ok(_) => {
                    ack.accepted += 1;
                    state.metrics.observations_total += 1;
                    state.pending_observations.push(observation);
                }
                Err(error) => {
                    ack.rejected += 1;
                    ack.errors.push(error);
                }
            }
        }
        state.degraded = state.idle_ticks > 20;
        ack
    }

    /// Runs one planning tick and returns the new plans.
    pub fn plan_tick(
        &self,
        _horizon: u32,
        include_background: bool,
        focus_chunks: BTreeSet<ChunkKey>,
    ) -> PlanOutcome {
        let started = Instant::now();
        let mut state = self.state.write().expect("state lock");
        state.engine_tick += 1;
        state.metrics.ticks_total += 1;
        state.metrics.ticks_simulated += 1;

        let mut ctx = StepContext {
            tick: state.engine_tick,
            game_time: state.game_time,
            hour: state.hour(),
            ticks_per_hour: TICKS_PER_HOUR,
            focus_chunks: if focus_chunks.is_empty() {
                state.loaded_chunks.clone()
            } else {
                focus_chunks
            },
            include_background,
            observations: std::mem::take(&mut state.pending_observations),
            plans: Vec::new(),
            events: Vec::new(),
        };

        let events = run_pipeline(&mut state, &mut ctx);
        ctx.events.extend(events);

        // Register the plans; duplicates are dropped.
        let mut accepted = Vec::new();
        for envelope in ctx.plans.drain(..) {
            if state.plans.register(envelope.clone()) {
                // The delivery that is on its way remembers the plan: the
                // handover of the goods is confirmed by this plan.
                if let crate::plans::Plan::DeliverGoods(plan) = &envelope.body {
                    let route = delivery_route(&plan.npc_id, &plan.from_storage, &plan.to_storage);
                    if let Some(transit) = state.logistics.transit.get_mut(&route) {
                        transit.plan_id = envelope.plan_id.as_str().to_string();
                    }
                }
                state.metrics.plans_issued += 1;
                accepted.push(envelope);
            } else {
                state.metrics.plans_duplicate += 1;
            }
        }
        let current_tick = state.engine_tick;
        state.plans.prune(current_tick);

        // Apply the results of the background workers.
        let job_results = self.scheduler.drain_results();
        Self::apply_job_results(job_results, &mut state);

        // Persist a journal entry for the tick.
        let records: Vec<JournalRecord> = accepted
            .iter()
            .map(|plan| {
                let mut record = JournalRecord::new(
                    state.engine_tick,
                    plan.kind.as_str(),
                    plan.plan_id.as_str(),
                    plan.dedup_key.clone(),
                );
                record.amount = 0;
                record
            })
            .collect();
        let _ = self.storage.append_journal(&records);

        let elapsed = started.elapsed().as_micros() as u64;
        state.metrics.total_tick_micros += elapsed;
        state.metrics.max_tick_micros = state.metrics.max_tick_micros.max(elapsed);
        state.metrics.queue_depth = self.scheduler.queue_depth() as u64;
        state.metrics.jobs_queued = self.scheduler.queue_depth() as u64;
        state.metrics.jobs_completed = self.scheduler.completed();
        state.metrics.balance_violations = state.ledger.violations as u64;

        if ctx.observations.is_empty() {
            state.idle_ticks += 1;
        } else {
            state.idle_ticks = 0;
        }

        PlanOutcome { engine_tick: state.engine_tick, plans: accepted, events: ctx.events }
    }

    /// Books the result of an executed plan.
    pub fn acknowledge_plan(&self, ack: PlanAck) -> PlanAckResult {
        let mut state = self.state.write().expect("state lock");
        let duplicate = !state.plans.acknowledge(ack.clone());
        if duplicate {
            state.metrics.plans_duplicate += 1;
            return PlanAckResult { accepted: false, duplicate: true, engine_tick: state.engine_tick };
        }
        if ack.applied {
            state.metrics.plans_acknowledged += 1;
            self.apply_acknowledgement(&mut state, &ack);
        } else {
            state.metrics.plans_rejected += 1;
            self.release_plan(&mut state, &ack);
        }
        PlanAckResult { accepted: true, duplicate: false, engine_tick: state.engine_tick }
    }

    /// Applies the confirmed movement of money to the ledger.
    ///
    /// The planning subsystems reserve the money when they issue a plan. The
    /// acknowledgement only books the *difference* between the planned and the
    /// real amount, so a rejected or partially executed plan cannot move money
    /// twice and the supply of money never changes.
    fn apply_acknowledgement(&self, state: &mut EngineState, ack: &PlanAck) {
        // A delivery is confirmed by the real handover of the goods: the goods
        // leave the source only now.
        if let Some(route) = transit_route(state, &ack.plan_id) {
            apply_delivery(state, &route);
            return;
        }
        let Some(envelope) = state.plans.issued.get(&ack.plan_id).cloned() else { return };
        let proof = if ack.dedup_key.is_empty() { ack.plan_id.clone() } else { ack.dedup_key.clone() };
        let (planned, from_account, to_account) = match &envelope.body {
            crate::plans::Plan::PayWage(plan) => {
                (plan.amount, plan.from_account.clone(), plan.to_account.clone())
            }
            crate::plans::Plan::CollectTax(plan) => {
                (plan.amount, plan.from_account.clone(), plan.to_account.clone())
            }
            crate::plans::Plan::Bank(plan) => {
                if plan.action != crate::plans::BankAction::RepayLoan {
                    return;
                }
                (
                    plan.amount,
                    plan.account_id.clone(),
                    format!("bank:{}:reserve", plan.bank_id),
                )
            }
            // Trades and deliveries are not booked by the engine: the next
            // observation of the physical storages reconciles them.
            _ => return,
        };
        let actual = ack.actual_amount;
        if actual == planned {
            return;
        }
        if actual > planned {
            let extra = actual - planned;
            if state
                .ledger
                .transfer(state.engine_tick, &from_account, &to_account, extra, &proof)
                .is_err()
            {
                state.ledger.note_violation();
            }
        } else {
            let missing = planned - actual;
            if state
                .ledger
                .transfer(state.engine_tick, &to_account, &from_account, missing, &proof)
                .is_err()
            {
                state.ledger.note_violation();
            }
        }
    }

    /// Releases the money and the goods of a plan that the mod refused.
    ///
    /// A refused plan changes nothing in the world: the reserved money returns
    /// to the enterprise and the goods stay in the source storage.
    fn release_plan(&self, state: &mut EngineState, ack: &PlanAck) {
        if let Some(route) = transit_route(state, &ack.plan_id) {
            // The goods never left the source: the route is free again.
            state.logistics.transit.remove(&route);
            return;
        }
        let Some(envelope) = state.plans.issued.get(&ack.plan_id).cloned() else { return };
        let crate::plans::Plan::PayWage(plan) = &envelope.body else { return };
        let proof = if ack.dedup_key.is_empty() { ack.plan_id.clone() } else { ack.dedup_key.clone() };
        // The wage was not paid: the reserved money returns to the enterprise.
        if state
            .ledger
            .transfer(state.engine_tick, &plan.to_account, &plan.from_account, plan.amount, &proof)
            .is_err()
        {
            state.ledger.note_violation();
        }
        if let Some(npc) = state.npcs.get_mut(&NpcId::external(plan.npc_id.clone())) {
            npc.arrears = npc.arrears + plan.amount;
        }
        if let Some(enterprise_id) = &plan.enterprise_id {
            if let Some(enterprise) = state.enterprises.get_mut(&EnterpriseId::external(enterprise_id.clone())) {
                enterprise.cash_desk = enterprise.cash_desk + plan.amount;
            }
        }
    }

    /// Merges the results of the background workers into the state.
    fn apply_job_results(results: Vec<crate::perf::JobResult>, state: &mut EngineState) {
        for result in results {
            match result {
                crate::perf::JobResult::PriceUpdate { resource, price } => {
                    if let Some(entry) = state.market.prices.get_mut(&resource) {
                        entry.current = Money::from_copper(price);
                    }
                    state.metrics.work_items += 1;
                }
                crate::perf::JobResult::Production { enterprise_id, produced } => {
                    if let Some(enterprise) = state.enterprises.get_mut(&crate::ids::EnterpriseId::external(enterprise_id)) {
                        enterprise.production.completed_total += produced.max(0) as u64;
                    }
                    state.metrics.work_items += 1;
                }
                crate::perf::JobResult::ShipmentsArrived { .. } => {
                    state.metrics.work_items += 1;
                }
                crate::perf::JobResult::ChunkWorkload { chunk, pending } => {
                    let activity = state.chunk_activity.entry(chunk.clone()).or_insert_with(|| {
                        crate::observations::ChunkActivity {
                            chunk: chunk.clone(),
                            npcs: Vec::new(),
                            enterprises: Vec::new(),
                            pending_work: 0,
                            last_tick: state.engine_tick,
                        }
                    });
                    activity.pending_work = pending;
                    activity.last_tick = state.engine_tick;
                    state.metrics.work_items += 1;
                }
            }
        }
    }

    /// Enqueues background work for the chunks that are not loaded.
    pub fn enqueue_background_work(&self) -> usize {
        let jobs: Vec<BackgroundJob> = {
            let state = self.state.read().expect("state lock");
            let mut jobs = Vec::new();
            for (resource, price) in &state.market.prices {
                let supply = state.market.supply.get(resource).copied().unwrap_or(0);
                let demand = state.market.demand.get(resource).copied().unwrap_or(0);
                jobs.push(BackgroundJob {
                    id: format!("price-{}", resource),
                    kind: "price_update".to_string(),
                    chunk: None,
                    priority: 3,
                    tick: state.engine_tick,
                    payload: JobPayload::PriceUpdate {
                        resource: resource.clone(),
                        supply,
                        demand,
                        base_price: price.base.copper(),
                        elasticity: price.elasticity,
                    },
                });
            }
            for chunk in state.chunk_activity.values() {
                jobs.push(BackgroundJob {
                    id: format!("chunk-{}", chunk.chunk),
                    kind: "chunk_workload".to_string(),
                    chunk: Some(chunk.chunk.clone()),
                    priority: 5,
                    tick: state.engine_tick,
                    payload: JobPayload::ChunkWorkload {
                        chunk: chunk.chunk.clone(),
                        residents: chunk.npcs.len(),
                        enterprises: chunk.enterprises.len(),
                    },
                });
            }
            jobs
        };
        let count = jobs.len();
        self.scheduler.enqueue_all(jobs);
        count
    }

    /// Snapshot of the state for the API.
    pub fn snapshot(&self, include_entities: bool) -> StateSnapshot {
        let state = self.state.read().expect("state lock");
        let mut snapshot = StateSnapshot {
            engine_tick: state.engine_tick,
            schema_version: state.schema_version,
            game_time: state.game_time,
            game_day: state.game_day,
            npc_count: state.resident_count(),
            household_count: state.household_count(),
            enterprise_count: state.enterprise_count(),
            settlement_count: state.settlement_count(),
            nation_count: state.nation_count(),
            bank_count: state.bank_count(),
            open_plans: state.plans.open_plans(),
            money_supply: state.money_supply(),
            entities: Vec::new(),
            degraded: state.degraded,
            queue_depth: self.scheduler.queue_depth(),
        };
        if include_entities {
            for (id, npc) in &state.npcs {
                snapshot.entities.push(EntitySummary {
                    kind: "npc".to_string(),
                    id: id.as_str().to_string(),
                    name: npc.name.clone(),
                    parent: npc.enterprise.clone().map(|value| value.as_str().to_string()).unwrap_or_default(),
                    state: format!("{:?}", npc.status),
                    balance: npc.balance,
                });
            }
            for (id, enterprise) in &state.enterprises {
                snapshot.entities.push(EntitySummary {
                    kind: "enterprise".to_string(),
                    id: id.as_str().to_string(),
                    name: enterprise.name.clone(),
                    parent: enterprise.settlement.clone().map(|value| value.as_str().to_string()).unwrap_or_default(),
                    state: enterprise.kind.clone(),
                    balance: enterprise.cash_desk,
                });
            }
            for (id, settlement) in &state.settlements {
                snapshot.entities.push(EntitySummary {
                    kind: "settlement".to_string(),
                    id: id.as_str().to_string(),
                    name: settlement.name.clone(),
                    parent: settlement.nation.clone().map(|value| value.as_str().to_string()).unwrap_or_default(),
                    state: format!("{:?}", settlement.kind),
                    balance: settlement.treasury,
                });
            }
        }
        snapshot
    }

    /// Metrics of the engine.
    pub fn metrics(&self, reset: bool) -> Metrics {
        let mut state = self.state.write().expect("state lock");
        state.metrics.balance_violations = state.ledger.violations as u64;
        state.metrics.worker_threads = self.scheduler.worker_count() as u32;
        state.metrics.queue_depth = self.scheduler.queue_depth() as u64;
        let metrics = state.metrics.clone();
        if reset {
            state.metrics.ticks_total = 0;
            state.metrics.ticks_simulated = 0;
            state.metrics.total_tick_micros = 0;
            state.metrics.max_tick_micros = 0;
            state.metrics.plans_issued = 0;
            state.metrics.plans_acknowledged = 0;
            state.metrics.plans_rejected = 0;
            state.metrics.plans_duplicate = 0;
            state.metrics.work_items = 0;
        }
        metrics
    }

    /// Health of the engine.
    pub fn health(&self) -> HealthStatus {
        let state = self.state.read().expect("state lock");
        HealthStatus {
            healthy: !state.degraded,
            engine_tick: state.engine_tick,
            storage_state: self.storage.describe(),
            degraded: state.degraded,
            version: self.version.clone(),
        }
    }

    /// Exports the state as JSON.
    pub fn export_snapshot(&self) -> (String, String) {
        let state = self.state.read().expect("state lock");
        let payload = serde_json::to_string_pretty(&*state).unwrap_or_default();
        let checksum = crate::storage::checksum(payload.as_bytes());
        (payload, checksum)
    }

    /// Imports a state from JSON.
    pub fn import_snapshot(&self, json: &str, dry_run: bool) -> ImportOutcome {
        let mut value: serde_json::Value = match serde_json::from_str(json) {
            Ok(value) => value,
            Err(error) => {
                return ImportOutcome { applied: false, message: format!("invalid json: {}", error), entities: 0 }
            }
        };
        let from = value.get("schema_version").and_then(|value| value.as_u64()).unwrap_or(1) as u32;
        if from < SCHEMA_VERSION {
            if let Err(error) = migrations::migrate_value(&mut value, from, SCHEMA_VERSION) {
                return ImportOutcome { applied: false, message: error, entities: 0 };
            }
        }
        let imported: EngineState = match serde_json::from_value(value) {
            Ok(state) => state,
            Err(error) => {
                return ImportOutcome { applied: false, message: format!("invalid state: {}", error), entities: 0 }
            }
        };
        let entities = (imported.npcs.len()
            + imported.enterprises.len()
            + imported.settlements.len()
            + imported.nations.len()) as u64;
        if dry_run {
            return ImportOutcome { applied: false, message: "dry run".to_string(), entities };
        }
        let mut state = self.state.write().expect("state lock");
        *state = imported;
        ImportOutcome { applied: true, message: "state imported".to_string(), entities }
    }

    /// Migrates the state to another schema version.
    pub fn migrate(&self, target: u32, dry_run: bool) -> MigrateOutcome {
        let mut state = self.state.write().expect("state lock");
        let from = state.schema_version;
        if target > SCHEMA_VERSION {
            return MigrateOutcome {
                applied: false,
                from_version: from,
                to_version: from,
                message: format!("target {} is newer than {}", target, SCHEMA_VERSION),
            };
        }
        if target == from {
            return MigrateOutcome {
                applied: false,
                from_version: from,
                to_version: from,
                message: "already up to date".to_string(),
            };
        }
        let mut value = match serde_json::to_value(&*state) {
            Ok(value) => value,
            Err(error) => {
                return MigrateOutcome {
                    applied: false,
                    from_version: from,
                    to_version: from,
                    message: error.to_string(),
                }
            }
        };
        let applied = match migrations::migrate_value(&mut value, from, target) {
            Ok(applied) => applied,
            Err(error) => {
                return MigrateOutcome {
                    applied: false,
                    from_version: from,
                    to_version: from,
                    message: error,
                }
            }
        };
        if dry_run {
            return MigrateOutcome {
                applied: false,
                from_version: from,
                to_version: target,
                message: format!("dry run: {}", applied.join(", ")),
            };
        }
        match serde_json::from_value::<EngineState>(value) {
            Ok(mut migrated) => {
                migrated.schema_version = target;
                *state = migrated;
                MigrateOutcome { applied: true, from_version: from, to_version: target, message: applied.join(", ") }
            }
            Err(error) => MigrateOutcome {
                applied: false,
                from_version: from,
                to_version: from,
                message: error.to_string(),
            },
        }
    }

    /// Saves the state to the storage.
    pub fn save(&self) -> Result<(), StorageError> {
        let state = self.state.read().expect("state lock");
        self.storage.save(&state)
    }

    /// Ledger helper used by the tests: checks that the money is conserved.
    pub fn ledger_is_balanced(&self) -> bool {
        let state = self.state.read().expect("state lock");
        state.ledger.is_balanced()
    }

    /// Error text of the last ledger problem, used for diagnostics.
    pub fn last_ledger_error(&self) -> Option<String> {
        let state = self.state.read().expect("state lock");
        state.ledger.entries.last().map(|entry| {
            format!("{} {} -> {} ({} copper)", entry.flow, entry.from, entry.to, entry.amount.copper())
        })
    }
}

/// Description of a ledger failure, used by the API layer.
pub fn describe_ledger_error(error: &LedgerError) -> String {
    error.to_string()
}

/// Helper used by the API layer to build the map of the entities.
pub fn entity_map(state: &EngineState) -> BTreeMap<String, EntitySummary> {
    let mut map = BTreeMap::new();
    for (id, npc) in &state.npcs {
        map.insert(
            id.as_str().to_string(),
            EntitySummary {
                kind: "npc".to_string(),
                id: id.as_str().to_string(),
                name: npc.name.clone(),
                parent: String::new(),
                state: format!("{:?}", npc.status),
                balance: npc.balance,
            },
        );
    }
    map
}

/// The route of the delivery that waits for the confirmation of the plan.
fn transit_route(state: &EngineState, plan_id: &str) -> Option<String> {
    state
        .logistics
        .transit
        .iter()
        .find(|(_, transit)| transit.plan_id == plan_id)
        .map(|(route, _)| route.clone())
}

/// Moves the goods of a confirmed delivery: they leave the source and reach
/// the destination of the route.
fn apply_delivery(state: &mut EngineState, route: &str) {
    let Some(transit) = state.logistics.transit.remove(route) else { return };
    let from = WarehouseId::external(transit.from.clone());
    let to = WarehouseId::external(transit.to.clone());
    if let Some(source) = warehouse_mut(state, &from) {
        source.contents.remove(&transit.resources);
    }
    if let Some(destination) = warehouse_mut(state, &to) {
        destination.contents.add(&transit.resources);
    }
    if let Some(site_id) = &transit.site_id {
        if let Some(site) = state.constructions.get_mut(site_id) {
            site.delivered.add(&transit.resources);
        }
    }
}

/// Mutable counterpart of the storage lookup of the model.
fn warehouse_mut<'a>(state: &'a mut EngineState, id: &WarehouseId) -> Option<&'a mut Warehouse> {
    if state.warehouses.contains_key(id) {
        state.warehouses.get_mut(id)
    } else {
        state.logistics.warehouses.get_mut(id)
    }
}