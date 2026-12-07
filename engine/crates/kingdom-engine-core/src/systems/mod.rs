//! The planning subsystems of the Kingdom Engine.
//!
//! Every subsystem is a pure function of the engine state: it reads the state
//! and the observations of the current tick and produces events and plans.
//! The engine never mutates the world itself - the Java mod executes the
//! plans and reports the result back.

use std::collections::BTreeSet;

use serde::{Deserialize, Serialize};

use crate::ids::ChunkKey;
use crate::observations::Observation;
use crate::plans::{Plan, PlanEnvelope};
use crate::state::EngineState;

pub mod background;
pub mod bank;
pub mod economy;
pub mod enterprise;
pub mod logistics;
pub mod nation;
pub mod npc;
pub mod population;
pub mod professions;
pub mod settlement;
pub mod trade;

/// A notable event produced by a subsystem.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct EngineEvent {
    pub tick: u64,
    pub kind: String,
    pub subject: String,
    pub detail: String,
    pub amount: i64,
}

impl EngineEvent {
    pub fn new(tick: u64, kind: &str, subject: impl Into<String>, detail: impl Into<String>) -> Self {
        Self { tick, kind: kind.to_string(), subject: subject.into(), detail: detail.into(), amount: 0 }
    }

    pub fn with_amount(mut self, amount: i64) -> Self {
        self.amount = amount;
        self
    }
}

/// Context handed to every subsystem during a tick.
pub struct StepContext {
    pub tick: u64,
    pub game_time: i64,
    /// Game hour of the current tick (0..23).
    pub hour: u8,
    pub ticks_per_hour: u64,
    /// Chunks the caller is interested in (usually the loaded ones).
    pub focus_chunks: BTreeSet<ChunkKey>,
    /// Whether the background simulation may plan unloaded chunks.
    pub include_background: bool,
    /// Observations reported for this tick.
    pub observations: Vec<Observation>,
    /// Plans produced by the subsystems.
    pub plans: Vec<PlanEnvelope>,
    pub events: Vec<EngineEvent>,
}

impl StepContext {
    pub fn take_observations(&mut self) -> Vec<Observation> {
        std::mem::take(&mut self.observations)
    }

    /// Adds a plan with the default lifetime of one game hour.
    pub fn push_plan(&mut self, plan: Plan) {
        self.push_plan_with_ttl(plan, self.ticks_per_hour);
    }

    /// Adds a plan with an explicit lifetime.
    pub fn push_plan_with_ttl(&mut self, plan: Plan, ttl_ticks: u64) {
        self.plans.push(PlanEnvelope::new(self.tick, ttl_ticks, plan));
    }

    pub fn push_event(&mut self, event: EngineEvent) {
        self.events.push(event);
    }
}

/// Static description of a subsystem, used by the API and by the tests.
#[derive(Clone, Debug, PartialEq, Eq, Serialize)]
pub struct SubsystemInfo {
    pub id: &'static str,
    /// Position in the tick pipeline (lower runs earlier).
    pub order: u32,
    pub title: &'static str,
    /// Ids of the subsystems that must run before this one.
    pub depends_on: &'static [&'static str],
}

/// Catalog of every subsystem of the engine.
pub fn subsystem_catalog() -> Vec<SubsystemInfo> {
    let mut catalog = vec![
        background::INFO,
        population::INFO,
        npc::INFO,
        professions::INFO,
        enterprise::INFO,
        economy::INFO,
        bank::INFO,
        trade::INFO,
        logistics::INFO,
        settlement::INFO,
        nation::INFO,
    ];
    catalog.sort_by_key(|info| info.order);
    catalog
}

/// Type of a subsystem step function.
pub type StepFn = fn(&mut EngineState, &mut StepContext) -> Vec<EngineEvent>;

/// Resolves the step function of a subsystem by its id.
pub fn step_by_id(id: &str) -> Option<StepFn> {
    Some(match id {
        "background" => background::step,
        "population" => population::step,
        "npc" => npc::step,
        "professions" => professions::step,
        "enterprise" => enterprise::step,
        "economy" => economy::step,
        "bank" => bank::step,
        "trade" => trade::step,
        "logistics" => logistics::step,
        "settlement" => settlement::step,
        "nation" => nation::step,
        _ => return None,
    })
}

/// Stable key of a delivery route.
///
/// The same route is never dispatched twice: while the goods are on their way
/// the model keeps them in the source storage and waits for the real handover.
pub fn delivery_route(carrier: &str, from: &str, to: &str) -> String {
    format!("{}|{}|{}", carrier, from, to)
}

/// Runs the whole pipeline of one tick.
pub fn run_pipeline(state: &mut EngineState, ctx: &mut StepContext) -> Vec<EngineEvent> {
    let mut produced = Vec::new();
    for info in subsystem_catalog() {
        if let Some(step) = step_by_id(info.id) {
            produced.extend(step(state, ctx));
        }
    }
    produced
}

