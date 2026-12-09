//! The state of the simulated society.

use std::collections::{BTreeMap, BTreeSet};

use rand::{Rng, SeedableRng};
use rand_chacha::ChaCha8Rng;
use serde::{Deserialize, Serialize};

use crate::domain::economy::{Bank, Enterprise, Market, Warehouse};
use crate::domain::npc::{Household, Npc, ProfessionRegistry};
use crate::domain::world::{Building, LogisticsState, NationState, Settlement};
use crate::ids::{ChunkKey, IdSequence, NpcId};
use crate::ledger::Ledger;
use crate::money::Money;
use crate::observations::{ChunkActivity, Metrics, Observation};
use crate::plans::PlanRegistry;

/// Current schema version of the persisted state.
pub const SCHEMA_VERSION: u32 = 3;

/// Ticks per Minecraft hour.
pub const TICKS_PER_HOUR: u64 = 1000;
/// Hours per Minecraft day.
pub const HOURS_PER_DAY: u64 = 24;
/// Ticks per Minecraft day.
pub const TICKS_PER_DAY: u64 = TICKS_PER_HOUR * HOURS_PER_DAY;
/// The day of Minecraft starts at six in the morning.
pub const DAWN_OFFSET: i64 = 6 * TICKS_PER_HOUR as i64;

/// The whole state of the engine.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct EngineState {
    pub schema_version: u32,
    pub engine_tick: u64,
    pub game_time: i64,
    pub game_day: i32,
    /// Seed of the deterministic generator.
    pub rng_seed: u64,
    pub ids: IdSequence,
    pub npcs: BTreeMap<NpcId, Npc>,
    pub households: BTreeMap<crate::ids::HouseholdId, Household>,
    pub professions: ProfessionRegistry,
    pub enterprises: BTreeMap<crate::ids::EnterpriseId, Enterprise>,
    pub settlements: BTreeMap<crate::ids::SettlementId, Settlement>,
    pub nations: BTreeMap<crate::ids::NationId, NationState>,
    pub banks: BTreeMap<crate::ids::BankId, Bank>,
    pub warehouses: BTreeMap<crate::ids::WarehouseId, Warehouse>,
    pub buildings: BTreeMap<crate::ids::BuildingId, Building>,
    pub market: Market,
    pub logistics: LogisticsState,
    /// Construction sites that enterprises deliver to.
    pub constructions: BTreeMap<String, crate::domain::world::ConstructionSite>,
    /// Bindings between enterprises and physical storages.
    pub storage_bindings: BTreeMap<String, crate::domain::world::StorageBinding>,
    pub ledger: Ledger,
    pub plans: PlanRegistry,
    pub metrics: Metrics,
    /// Workload per chunk, used by the background simulation.
    pub chunk_activity: BTreeMap<ChunkKey, ChunkActivity>,
    pub loaded_chunks: BTreeSet<ChunkKey>,
    /// Observations of the current tick that were not consumed yet.
    pub pending_observations: Vec<Observation>,
    /// True when the engine works without a live Java connection.
    pub degraded: bool,
    /// Number of consecutive ticks without new observations.
    pub idle_ticks: u64,
}

impl Default for EngineState {
    fn default() -> Self {
        let mut market = Market::with_history_limit(512);
        market.ensure_price("minecraft:iron_ore", Money::from_copper(12));
        market.ensure_price("minecraft:copper_ore", Money::from_copper(8));
        market.ensure_price("minecraft:wheat", Money::from_copper(4));
        market.ensure_price("minecraft:oak_log", Money::from_copper(6));
        Self {
            schema_version: SCHEMA_VERSION,
            engine_tick: 0,
            game_time: 0,
            game_day: 0,
            rng_seed: 0x5EED_1234_ABCD_0001,
            ids: IdSequence::default(),
            npcs: BTreeMap::new(),
            households: BTreeMap::new(),
            professions: ProfessionRegistry::default(),
            enterprises: BTreeMap::new(),
            settlements: BTreeMap::new(),
            nations: BTreeMap::new(),
            banks: BTreeMap::new(),
            warehouses: BTreeMap::new(),
            buildings: BTreeMap::new(),
            market,
            logistics: LogisticsState::default(),
            constructions: BTreeMap::new(),
            storage_bindings: BTreeMap::new(),
            ledger: Ledger::new(),
            plans: PlanRegistry::new(TICKS_PER_HOUR),
            metrics: Metrics::default(),
            chunk_activity: BTreeMap::new(),
            loaded_chunks: BTreeSet::new(),
            pending_observations: Vec::new(),
            degraded: true,
            idle_ticks: 0,
        }
    }
}

impl EngineState {
    /// Deterministic generator for the given tick.
    pub fn rng_for(&self, salt: u64) -> ChaCha8Rng {
        ChaCha8Rng::seed_from_u64(self.rng_seed ^ self.engine_tick.wrapping_mul(0x9E37_79B9_7F4A_7C15) ^ salt)
    }

    /// Random value in `0.0..1.0` derived from the state seed.
    pub fn random(&self, salt: u64) -> f64 {
        let mut rng = self.rng_for(salt);
        rng.gen::<f64>()
    }

    /// Game hour (0..23) of the current Minecraft time.
    ///
    /// The day of Minecraft starts at six in the morning: the clock of the
    /// engine counts the hours of the real day, so the residents sleep at night
    /// and work during the day.
    pub fn hour(&self) -> u8 {
        let ticks = (self.game_time + DAWN_OFFSET).rem_euclid(TICKS_PER_DAY as i64);
        (ticks / TICKS_PER_HOUR as i64).clamp(0, 23) as u8
    }

    /// The game clock of the world in ticks, never negative.
    ///
    /// The wages and the taxes of the society follow this clock, not the number
    /// of the requests that reached the engine.
    pub fn game_clock(&self) -> u64 {
        self.game_time.max(0) as u64
    }

    pub fn next_id(&mut self, prefix: &str) -> String {
        let seq = self.ids.next();
        format!("{}-{:08}", prefix, seq)
    }

    /// Registers an observation, merging it into the model.
    pub fn ingest(&mut self, observation: Observation) {
        self.pending_observations.push(observation);
    }

    pub fn resident_count(&self) -> usize {
        self.npcs.values().filter(|npc| npc.is_alive()).count()
    }

    pub fn household_count(&self) -> usize {
        self.households.len()
    }

    pub fn enterprise_count(&self) -> usize {
        self.enterprises.len()
    }

    pub fn settlement_count(&self) -> usize {
        self.settlements.len()
    }

    pub fn nation_count(&self) -> usize {
        self.nations.len()
    }

    pub fn bank_count(&self) -> usize {
        self.banks.len()
    }

    /// Working residents (as reported by the last observation round).
    pub fn working_residents(&self) -> usize {
        self.npcs
            .values()
            .filter(|npc| matches!(npc.status, crate::domain::npc::NpcStatus::Working))
            .count()
    }

    /// Total money that the engine tracks.
    pub fn money_supply(&self) -> Money {
        self.ledger.supply
    }
}
