//! Observations: facts reported by the Java mod about the physical world.
//!
//! The engine never assumes anything that was not observed. Every subsystem
//! works on top of the values collected here.

use std::collections::BTreeMap;

use serde::{Deserialize, Serialize};

use crate::ids::{ChunkKey, Location};
use crate::money::Money;
use crate::resources::ResourceVec;

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct ResourceAmount {
    pub resource: String,
    pub amount: i64,
}

impl ResourceAmount {
    pub fn new(resource: impl Into<String>, amount: i64) -> Self {
        Self { resource: resource.into(), amount }
    }
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct NpcObservation {
    pub npc_id: String,
    pub name: String,
    pub gender: String,
    pub age_years: u32,
    pub household_id: Option<String>,
    pub profession: Option<String>,
    pub enterprise_id: Option<String>,
    pub workplace_id: Option<String>,
    pub settlement_id: Option<String>,
    pub state: String,
    pub health: f32,
    pub hunger: f32,
    pub rest: f32,
    pub social: f32,
    pub safety: f32,
    pub location: Option<Location>,
    pub carried: ResourceVec,
    /// Agreed daily rate of the contract of the resident, in copper.
    pub wage_per_day: i64,
    /// Really observed work ticks of the resident: the wage follows the work.
    #[serde(default)]
    pub worked_ticks: u64,
    /// The ledger of the mod owns the wage of this resident.
    #[serde(default)]
    pub wage_managed_by_mod: bool,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct StockObservation {
    pub stock_id: String,
    pub owner_kind: String,
    pub owner_id: String,
    pub contents: ResourceVec,
    pub capacity: i64,
    pub sealed: bool,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct MoneyObservation {
    pub account_id: String,
    pub owner_kind: String,
    pub owner_id: String,
    pub amount: Money,
    pub sealed: bool,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct BuildingObservation {
    pub building_id: String,
    pub kind: String,
    pub settlement_id: Option<String>,
    pub enterprise_id: Option<String>,
    pub location: Option<Location>,
    pub level: u32,
    pub operational: bool,
    pub bound_storage: Vec<String>,
    pub bound_workplace: Vec<String>,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct PlotObservation {
    pub plot_id: String,
    pub settlement_id: String,
    pub chunk_x: i32,
    pub chunk_z: i32,
    pub dimension: String,
    pub area: i64,
    pub price: Money,
    pub owner_id: Option<String>,
    pub lease_holder_id: Option<String>,
    pub lease_expires_tick: u64,
    pub status: String,
    pub sign_binding_id: Option<String>,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct WorkProgressObservation {
    pub npc_id: String,
    pub task_id: Option<String>,
    pub kind: String,
    pub progress: i32,
    pub required: i32,
    pub target_resource: Option<String>,
    pub target_amount: i64,
    pub enterprise_id: Option<String>,
    pub blocked: bool,
    pub block_reason: Option<String>,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct SettlementObservation {
    pub settlement_id: String,
    pub name: String,
    pub kind: String,
    pub nation_id: Option<String>,
    pub population: u32,
    pub rank_index: u32,
    pub plot_count: u32,
    pub plot_capacity: u32,
    pub founder_id: Option<String>,
    pub mayor_id: Option<String>,
    #[serde(default)]
    pub state_name: Option<String>,
    #[serde(default)]
    pub state_tax_per_mille: u32,
    #[serde(default)]
    pub state_relations: std::collections::BTreeMap<String, String>,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct ConstructionObservation {
    pub site_id: String,
    pub settlement_id: Option<String>,
    pub blueprint: String,
    pub delivered: i32,
    pub required: i32,
    pub complete: bool,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct StorageBindingObservation {
    pub binding_id: String,
    pub enterprise_id: Option<String>,
    pub storage_kind: String,
    pub storage_id: String,
    pub npc_id: Option<String>,
    pub active: bool,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct EnterpriseObservation {
    pub enterprise_id: String,
    pub name: String,
    /// Trade of the enterprise: mine, lumber, farm, smithy, courier.
    pub kind: String,
    pub settlement_id: Option<String>,
    pub location: Option<Location>,
    /// The workplace of the enterprise: the place where the residents work.
    pub workplace_id: Option<String>,
    pub workplace_location: Option<Location>,
    pub operational: bool,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct TradeObservation {
    pub trade_id: String,
    pub settlement_id: Option<String>,
    pub enterprise_id: Option<String>,
    pub buyer_kind: String,
    pub buyer_id: String,
    pub seller_kind: String,
    pub seller_id: String,
    pub goods: ResourceVec,
    pub money: Money,
    pub completed: bool,
}

/// A single fact reported by the Java mod.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub enum Observation {
    Npc(NpcObservation),
    Stock(StockObservation),
    Money(MoneyObservation),
    Building(BuildingObservation),
    Plot(PlotObservation),
    WorkProgress(WorkProgressObservation),
    Settlement(SettlementObservation),
    Construction(ConstructionObservation),
    StorageBinding(StorageBindingObservation),
    Trade(TradeObservation),
    Enterprise(EnterpriseObservation),
}

impl Observation {
    /// Short kind name used in logs and events.
    pub fn kind(&self) -> &'static str {
        match self {
            Observation::Npc(_) => "npc",
            Observation::Stock(_) => "stock",
            Observation::Money(_) => "money",
            Observation::Building(_) => "building",
            Observation::Plot(_) => "plot",
            Observation::WorkProgress(_) => "work_progress",
            Observation::Settlement(_) => "settlement",
            Observation::Construction(_) => "construction",
            Observation::StorageBinding(_) => "storage_binding",
            Observation::Trade(_) => "trade",
            Observation::Enterprise(_) => "enterprise",
        }
    }
}

/// Result of ingesting a batch of observations.
#[derive(Clone, Debug, Default, PartialEq, Serialize, Deserialize)]
pub struct ObservationAck {
    pub accepted: u64,
    pub duplicates: u64,
    pub rejected: u64,
    pub engine_tick: u64,
    pub errors: Vec<String>,
}

/// Observations grouped by the chunk they belong to, used by the background
/// simulation to plan work outside of the loaded area.
#[derive(Clone, Debug, Default, PartialEq, Serialize, Deserialize)]
pub struct ChunkActivity {
    pub chunk: ChunkKey,
    pub npcs: Vec<String>,
    pub enterprises: Vec<String>,
    pub pending_work: u32,
    pub last_tick: u64,
}

/// Aggregated statistics of the running engine.
#[derive(Clone, Debug, Default, PartialEq, Serialize, Deserialize)]
pub struct Metrics {
    pub ticks_total: u64,
    pub ticks_simulated: u64,
    pub observations_total: u64,
    pub observations_duplicate: u64,
    pub plans_issued: u64,
    pub plans_acknowledged: u64,
    pub plans_rejected: u64,
    pub plans_duplicate: u64,
    pub jobs_queued: u64,
    pub jobs_completed: u64,
    pub work_items: u64,
    pub total_tick_micros: u64,
    pub max_tick_micros: u64,
    pub worker_threads: u32,
    pub queue_depth: u64,
    pub balance_violations: u64,
}

impl Metrics {
    pub fn average_tick_micros(&self) -> f64 {
        if self.ticks_total == 0 {
            0.0
        } else {
            self.total_tick_micros as f64 / self.ticks_total as f64
        }
    }
}

/// Bookkeeping of the ingested observations, used for deduplication.
#[derive(Clone, Debug, Default, PartialEq, Serialize, Deserialize)]
pub struct ObservationIndex {
    pub seen: BTreeMap<String, u64>,
}
