//! Kingdom Engine core.
//!
//! The core implements the society simulation of Project Kingdom: residents,
//! professions, households, enterprises, the economy, banks, trade, logistics,
//! settlements and nations. It plans the actions, the Java mod executes them.
//!
//! Invariants enforced by the core:
//!   * money and resources are never created, only moved - every external
//!     movement needs a physical proof (an observation of the Java mod);
//!   * a plan is never issued twice - the plan registry deduplicates by a
//!     stable key;
//!   * the engine keeps working when the Java mod disappears - it degrades to
//!     a read only mode and restores the full state afterwards.

pub mod api;
pub mod domain;
pub mod ids;
pub mod ingest;
pub mod ledger;
pub mod money;
pub mod observations;
pub mod perf;
pub mod plans;
pub mod resources;
pub mod state;
pub mod storage;
pub mod systems;

pub use api::{Engine, EngineConfig, PlanOutcome};
pub use state::{EngineState, SCHEMA_VERSION};

/// Version of the engine, used by the gRPC health call.
pub const VERSION: &str = env!("CARGO_PKG_VERSION");
