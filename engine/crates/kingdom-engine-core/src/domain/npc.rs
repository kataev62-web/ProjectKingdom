//! Residents: characters, abilities, needs, schedules, households and trades.

use std::collections::{BTreeMap, BTreeSet};

use serde::{Deserialize, Serialize};

use crate::ids::{EnterpriseId, HouseholdId, Location, NationId, NpcId, SettlementId, TaskId, WorkplaceId};
use crate::money::Money;
use crate::resources::ResourceVec;

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub enum Gender {
    Male,
    Female,
}

/// Character traits. Every trait is a value in `0.0 ..= 1.0` and influences
/// the decisions of the NPC subsystem.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Traits {
    pub diligence: f32,
    pub greed: f32,
    pub loyalty: f32,
    pub bravery: f32,
    pub sociability: f32,
    pub curiosity: f32,
}

impl Default for Traits {
    fn default() -> Self {
        Self { diligence: 0.5, greed: 0.5, loyalty: 0.5, bravery: 0.5, sociability: 0.5, curiosity: 0.5 }
    }
}

impl Traits {
    /// Personality vector used by the decision making of the NPC subsystem.
    pub fn utility_weights(&self) -> [f32; 4] {
        [self.diligence, self.greed, self.loyalty, self.bravery]
    }
}

/// Learned skills, keyed by profession kind.
#[derive(Clone, Debug, Default, PartialEq, Serialize, Deserialize)]
pub struct Abilities {
    pub skills: BTreeMap<String, f32>,
}

impl Abilities {
    pub fn skill(&self, kind: &str) -> f32 {
        self.skills.get(kind).copied().unwrap_or(0.0)
    }

    pub fn gain(&mut self, kind: &str, amount: f32) {
        let entry = self.skills.entry(kind.to_string()).or_insert(0.0);
        *entry = (*entry + amount).min(1.0);
    }
}

/// Needs of a resident. `1.0` means fully satisfied.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Needs {
    pub hunger: f32,
    pub rest: f32,
    pub social: f32,
    pub safety: f32,
}

impl Default for Needs {
    fn default() -> Self {
        Self { hunger: 1.0, rest: 1.0, social: 1.0, safety: 1.0 }
    }
}

impl Needs {
    /// The most urgent need (smallest satisfaction) and its kind.
    pub fn most_urgent(&self) -> (&'static str, f32) {
        let mut worst = ("hunger", self.hunger);
        if self.rest < worst.1 {
            worst = ("rest", self.rest);
        }
        if self.social < worst.1 {
            worst = ("social", self.social);
        }
        if self.safety < worst.1 {
            worst = ("safety", self.safety);
        }
        worst
    }

    /// Decays the needs by one tick of living.
    pub fn decay(&mut self, hours: f32, ticks_per_hour: f32) {
        if ticks_per_hour <= 0.0 {
            return;
        }
        let factor = hours / ticks_per_hour;
        self.hunger = (self.hunger - 0.012 * factor).max(0.0);
        self.rest = (self.rest - 0.008 * factor).max(0.0);
        self.social = (self.social - 0.006 * factor).max(0.0);
        self.safety = (self.safety - 0.002 * factor).max(0.0);
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub enum Activity {
    Sleep,
    Work,
    Socialize,
    Trade,
    Rest,
    Idle,
}

/// Daily schedule, one entry per hour of the Minecraft day.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Schedule {
    pub entries: BTreeMap<u8, Activity>,
}

impl Default for Schedule {
    fn default() -> Self {
        let mut entries = BTreeMap::new();
        for hour in 0..24u8 {
            let activity = match hour {
                0..=5 => Activity::Sleep,
                6..=7 => Activity::Rest,
                8..=17 => Activity::Work,
                18..=20 => Activity::Socialize,
                21..=22 => Activity::Trade,
                _ => Activity::Idle,
            };
            entries.insert(hour, activity);
        }
        Self { entries }
    }
}

impl Schedule {
    pub fn activity_at(&self, hour: u8) -> Activity {
        self.entries.get(&(hour % 24)).copied().unwrap_or(Activity::Idle)
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub enum NpcStatus {
    Idle,
    Working,
    Sleeping,
    Travelling,
    Sick,
    Dead,
}

/// A resident of the kingdom.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Npc {
    pub id: NpcId,
    pub name: String,
    pub gender: Gender,
    /// Age in years; the population subsystem grows and ages residents.
    pub age_years: u32,
    pub household: Option<HouseholdId>,
    pub profession: Option<String>,
    pub enterprise: Option<EnterpriseId>,
    pub workplace: Option<WorkplaceId>,
    pub settlement: Option<SettlementId>,
    pub nation: Option<NationId>,
    pub traits: Traits,
    pub abilities: Abilities,
    pub needs: Needs,
    pub schedule: Schedule,
    pub status: NpcStatus,
    pub health: f32,
    pub location: Option<Location>,
    pub carried: ResourceVec,
    /// Daily wage agreed with the enterprise.
    pub wage_per_day: Money,
    /// Really observed work ticks of the resident (cumulative).
    #[serde(default)]
    pub worked_ticks: u64,
    /// Work ticks that were already paid: the wage follows the real work only.
    #[serde(default)]
    pub paid_worked_ticks: u64,
    /// The ledger of the mod owns the wage of this resident.
    #[serde(default)]
    pub wage_managed_by_mod: bool,
    /// Money the resident owns (bookkeeping over the physical coin pile).
    pub balance: Money,
    /// Unpaid salary carried over from earlier days.
    pub arrears: Money,
    pub current_task: Option<TaskId>,
    pub last_seen_tick: u64,
}

impl Npc {
    pub fn new(id: NpcId, name: impl Into<String>) -> Self {
        Self {
            id,
            name: name.into(),
            gender: Gender::Male,
            age_years: 20,
            household: None,
            profession: None,
            enterprise: None,
            workplace: None,
            settlement: None,
            nation: None,
            traits: Traits::default(),
            abilities: Abilities::default(),
            needs: Needs::default(),
            schedule: Schedule::default(),
            status: NpcStatus::Idle,
            health: 1.0,
            location: None,
            carried: ResourceVec::new(),
            wage_per_day: Money::ZERO,
            worked_ticks: 0,
            paid_worked_ticks: 0,
            wage_managed_by_mod: false,
            balance: Money::ZERO,
            arrears: Money::ZERO,
            current_task: None,
            last_seen_tick: 0,
        }
    }

    pub fn is_alive(&self) -> bool {
        self.status != NpcStatus::Dead
    }

    pub fn is_child(&self) -> bool {
        self.age_years < 16
    }
}

/// A family group. Households own food, share income and raise children.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Household {
    pub id: HouseholdId,
    pub name: String,
    pub settlement: Option<SettlementId>,
    pub nation: Option<NationId>,
    pub members: Vec<NpcId>,
    pub food: ResourceVec,
    pub income: Money,
    pub wealth: Money,
    /// Ticks until the next possible birth is checked.
    pub birth_cooldown: u64,
}

impl Household {
    pub fn adults(&self, npcs: &BTreeMap<NpcId, Npc>) -> usize {
        self.members
            .iter()
            .filter_map(|member| npcs.get(member))
            .filter(|npc| !npc.is_child() && npc.is_alive())
            .count()
    }

    pub fn children(&self, npcs: &BTreeMap<NpcId, Npc>) -> usize {
        self.members
            .iter()
            .filter_map(|member| npcs.get(member))
            .filter(|npc| npc.is_child() && npc.is_alive())
            .count()
    }
}

/// Classification of a profession, used by the planning subsystems.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub enum ProfessionKind {
    Miner,
    Lumberjack,
    Farmer,
    Smith,
    Merchant,
    Builder,
    Hauler,
    Sailor,
    Banker,
    Governor,
    Child,
    Other,
}

impl ProfessionKind {
    pub fn from_id(id: &str) -> ProfessionKind {
        match id.to_ascii_lowercase().as_str() {
            "miner" | "mine" | "шахтёр" | "shafter" => ProfessionKind::Miner,
            "lumberjack" | "woodcutter" | "lumber" | "лесоруб" => ProfessionKind::Lumberjack,
            "farmer" | "farm" | "фермер" => ProfessionKind::Farmer,
            "smith" | "blacksmith" | "smithy" | "кузнец" => ProfessionKind::Smith,
            "merchant" | "trader" | "market" | "торговец" => ProfessionKind::Merchant,
            "builder" | "constructor" | "construction" | "строитель" => ProfessionKind::Builder,
            "hauler" | "carrier" | "courier" | "грузчик" => ProfessionKind::Hauler,
            "sailor" | "моряк" => ProfessionKind::Sailor,
            "banker" | "кассир" | "банкир" => ProfessionKind::Banker,
            "governor" | "mayor" | "майор" | "управляющий" => ProfessionKind::Governor,
            "child" | "ребёнок" => ProfessionKind::Child,
            _ => ProfessionKind::Other,
        }
    }

    /// Resources this profession is expected to produce.
    pub fn produces(&self) -> &'static [&'static str] {
        match self {
            ProfessionKind::Miner => &["tfc:rock/gravel/basalt", "minecraft:iron_ore", "minecraft:copper_ore"],
            ProfessionKind::Lumberjack => &["minecraft:oak_log", "minecraft:spruce_log"],
            ProfessionKind::Farmer => &["minecraft:wheat", "minecraft:carrots"],
            ProfessionKind::Smith => &["minecraft:iron_ingot"],
            ProfessionKind::Builder => &["minecraft:stone", "minecraft:oak_planks"],
            _ => &[],
        }
    }
}

/// A profession definition, registered from the Java mod.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Profession {
    pub id: String,
    pub name: String,
    pub kind: ProfessionKind,
    /// Tool required to work, e.g. `tfc:metal/pickaxe/steel` or `minecraft:iron_pickaxe`.
    pub required_tool: String,
    pub base_wage: Money,
    pub working_hours: u32,
}

impl Profession {
    pub fn new(id: impl Into<String>, name: impl Into<String>, kind: ProfessionKind) -> Self {
        Self {
            id: id.into(),
            name: name.into(),
            kind,
            required_tool: String::new(),
            base_wage: Money::from_copper(20),
            working_hours: 10,
        }
    }
}

/// Set of professions known to the engine.
#[derive(Clone, Debug, Default, PartialEq, Serialize, Deserialize)]
pub struct ProfessionRegistry {
    pub professions: BTreeMap<String, Profession>,
    /// Tools the engine is allowed to use, kept for reporting only.
    pub tools: BTreeSet<String>,
}

impl ProfessionRegistry {
    pub fn get(&self, id: &str) -> Option<&Profession> {
        self.professions.get(id)
    }

    pub fn upsert(&mut self, profession: Profession) {
        self.professions.insert(profession.id.clone(), profession);
    }

    pub fn kind_of(&self, id: &str) -> ProfessionKind {
        self.professions.get(id).map(|p| p.kind).unwrap_or(ProfessionKind::Other)
    }
}
