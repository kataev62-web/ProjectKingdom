//! Settlements, nations, land plots, buildings and logistics.

use std::collections::{BTreeMap, BTreeSet};

use serde::{Deserialize, Serialize};

use crate::domain::economy::Warehouse;
use crate::ids::{
    BuildingId, EnterpriseId, NationId, NodeId, NpcId, RouteId, SettlementId, ShipmentId, WarehouseId,
};
use crate::money::Money;
use crate::resources::ResourceVec;

#[derive(Clone, Copy, Debug, PartialEq, Eq, PartialOrd, Ord, Serialize, Deserialize)]
pub enum SettlementKind {
    Hamlet,
    Village,
    Town,
    City,
}

impl Default for SettlementKind {
    fn default() -> Self {
        SettlementKind::Hamlet
    }
}

impl SettlementKind {
    pub fn from_id(id: &str) -> SettlementKind {        match id.to_ascii_lowercase().as_str() {
            "city" | "город" => SettlementKind::City,
            "town" | "городок" => SettlementKind::Town,
            "village" | "деревня" | "село" => SettlementKind::Village,
            _ => SettlementKind::Hamlet,
        }
    }

    /// Maximum number of mine floors unlocked at this rank.
    pub fn max_mine_levels(&self) -> u32 {
        match self {
            SettlementKind::Hamlet => 1,
            SettlementKind::Village => 2,
            SettlementKind::Town => 4,
            SettlementKind::City => 6,
        }
    }

    /// Maximum number of workplaces per enterprise at this rank.
    pub fn max_workplaces(&self) -> u32 {
        match self {
            SettlementKind::Hamlet => 4,
            SettlementKind::Village => 8,
            SettlementKind::Town => 16,
            SettlementKind::City => 32,
        }
    }

    pub fn rank_index(&self) -> u32 {
        match self {
            SettlementKind::Hamlet => 0,
            SettlementKind::Village => 1,
            SettlementKind::Town => 2,
            SettlementKind::City => 3,
        }
    }
}

/// Status of a land plot.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub enum PlotStatus {
    Free,
    Reserved,
    Leased,
    Owned,
}

impl PlotStatus {
    pub fn from_id(id: &str) -> PlotStatus {
        match id.to_ascii_lowercase().as_str() {
            "reserved" | "rezerv" | "бронь" => PlotStatus::Reserved,
            "leased" | "arenda" | "аренда" => PlotStatus::Leased,
            "owned" | "собственность" => PlotStatus::Owned,
            _ => PlotStatus::Free,
        }
    }

    pub fn as_str(&self) -> &'static str {
        match self {
            PlotStatus::Free => "free",
            PlotStatus::Reserved => "reserved",
            PlotStatus::Leased => "leased",
            PlotStatus::Owned => "owned",
        }
    }
}

/// A land plot (one chunk of the territory).
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Plot {
    pub id: String,
    pub settlement: SettlementId,
    pub chunk_x: i32,
    pub chunk_z: i32,
    pub dimension: String,
    /// Area in square meters (one chunk is 256 m²).
    pub area: i64,
    pub price: Money,
    pub owner_id: Option<String>,
    pub lease_holder_id: Option<String>,
    pub lease_expires_tick: u64,
    pub status: PlotStatus,
    /// Identifier of the sign bound to this plot.
    pub sign_binding_id: Option<String>,
    /// Amount paid per lease period.
    pub lease_price: Money,
}

impl Plot {
    pub fn is_free(&self) -> bool {
        matches!(self.status, PlotStatus::Free)
    }

    pub fn lease_expired(&self, tick: u64) -> bool {
        self.lease_expires_tick != 0 && tick > self.lease_expires_tick
    }
}

/// A building placed in the world.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Building {
    pub id: BuildingId,
    /// `townhall`, `bank`, `warehouse`, `mine`, `sawmill`, `farm`, `smithy`, `market`, `port`.
    pub kind: String,
    pub settlement: Option<SettlementId>,
    pub enterprise: Option<EnterpriseId>,
    pub location: Option<crate::ids::Location>,
    pub level: u32,
    pub operational: bool,
    /// Warehouse identifiers bound to this building (raw storage, cash desk).
    pub bound_storage: Vec<WarehouseId>,
    /// Workplace identifiers bound to this building.
    pub bound_workplaces: Vec<crate::ids::WorkplaceId>,
}

/// A settlement: hamlet, village, town or city.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Settlement {
    pub id: SettlementId,
    pub name: String,
    pub kind: SettlementKind,
    pub nation: Option<NationId>,
    pub founder: Option<NpcId>,
    pub mayor: Option<NpcId>,
    pub residents: Vec<NpcId>,
    pub plots: BTreeMap<String, Plot>,
    pub buildings: Vec<BuildingId>,
    pub treasury: Money,
    pub tax_rate: f64,
    pub development_level: u32,
    /// Services available inside the hall (finance, storage, lease).
    pub services: BTreeSet<String>,
    /// Number of chunks acquired with the territory.
    pub territory_chunks: u32,
}

impl Settlement {
    pub fn new(id: SettlementId, name: impl Into<String>, kind: SettlementKind) -> Self {
        Self {
            id,
            name: name.into(),
            kind,
            nation: None,
            founder: None,
            mayor: None,
            residents: Vec::new(),
            plots: BTreeMap::new(),
            buildings: Vec::new(),
            treasury: Money::ZERO,
            tax_rate: 0.05,
            development_level: 1,
            services: BTreeSet::new(),
            territory_chunks: 0,
        }
    }

    pub fn plot_capacity(&self) -> u32 {
        match self.kind {
            SettlementKind::Hamlet => 64,
            SettlementKind::Village => 256,
            SettlementKind::Town => 1024,
            SettlementKind::City => 4096,
        }
    }

    pub fn population(&self) -> usize {
        self.residents.len()
    }

    pub fn available_plots(&self) -> usize {
        self.plots.values().filter(|plot| plot.is_free()).count()
    }
}

/// Diplomatic relation between two nations.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub enum RelationKind {
    Neutral,
    Trade,
    Alliance,
    War,
    Armistice,
    Vassal,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Relation {
    pub kind: RelationKind,
    pub since_tick: u64,
    /// Trust in the range `-1.0 ..= 1.0`.
    pub trust: f64,
}

/// A law of a nation.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Law {
    pub id: String,
    pub name: String,
    pub effect: f64,
    pub enacted_tick: u64,
}

/// A nation (state) with its treasury, laws and diplomacy.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct NationState {
    pub id: NationId,
    pub name: String,
    pub capital: Option<SettlementId>,
    #[serde(default)]
    pub world_authority: bool,
    pub settlements: Vec<SettlementId>,
    pub treasury: Money,
    pub tax_rate: f64,
    pub diplomacy: BTreeMap<NationId, Relation>,
    pub laws: BTreeMap<String, Law>,
    /// Monthly budget of the state.
    pub income: Money,
    pub expenses: Money,
}

impl NationState {
    pub fn new(id: NationId, name: impl Into<String>) -> Self {
        Self {
            id,
            name: name.into(),
            capital: None,
            world_authority: false,
            settlements: Vec::new(),
            treasury: Money::ZERO,
            tax_rate: 0.05,
            diplomacy: BTreeMap::new(),
            laws: BTreeMap::new(),
            income: Money::ZERO,
            expenses: Money::ZERO,
        }
    }

    pub fn relation_with(&self, other: &NationId) -> RelationKind {
        self.diplomacy.get(other).map(|rel| rel.kind).unwrap_or(RelationKind::Neutral)
    }
}

/// Transport mode of a logistics route.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub enum TransportMode {
    Land,
    Sea,
}

impl TransportMode {
    pub fn from_id(id: &str) -> TransportMode {
        match id.to_ascii_lowercase().as_str() {
            "sea" | "морской" | "море" => TransportMode::Sea,
            _ => TransportMode::Land,
        }
    }

    /// Speed in blocks per game hour.
    pub fn blocks_per_hour(&self) -> f64 {
        match self {
            TransportMode::Land => 120.0,
            TransportMode::Sea => 300.0,
        }
    }
}

/// A logistics route between two nodes.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Route {
    pub id: RouteId,
    pub mode: TransportMode,
    pub from: NodeId,
    pub to: NodeId,
    pub distance: f64,
    pub travel_ticks: u64,
    /// Cost per trip in copper.
    pub cost: Money,
    pub active: bool,
    /// Maximum cargo per trip.
    pub capacity: i64,
}

/// State of a shipment.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub enum ShipmentState {
    Preparing,
    InTransit,
    Delivered,
    Lost,
}

/// A shipment in transit.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Shipment {
    pub id: ShipmentId,
    pub route: RouteId,
    pub cargo: ResourceVec,
    pub carrier: Option<NpcId>,
    pub departure_tick: u64,
    pub arrival_tick: u64,
    pub state: ShipmentState,
}

/// A construction site that is being supplied by an enterprise.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct ConstructionSite {
    pub id: String,
    pub settlement: Option<SettlementId>,
    pub blueprint: String,
    pub enterprise: Option<EnterpriseId>,
    pub enterprise_name: Option<String>,
    pub required: ResourceVec,
    pub delivered: ResourceVec,
    pub complete: bool,
}

impl ConstructionSite {
    /// Resources that still have to be delivered to the site.
    pub fn missing(&self) -> ResourceVec {
        let mut missing = self.required.clone();
        missing.remove(&self.delivered);
        missing
    }
}

/// Binding between an enterprise and a physical storage (raw storage, cash desk).
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct StorageBinding {
    pub id: String,
    pub enterprise: Option<EnterpriseId>,
    /// `raw_storage`, `cash_desk`, `house`.
    pub storage_kind: String,
    pub storage_id: String,
    pub npc: Option<NpcId>,
    pub active: bool,
}

/// A node of the logistics network (a settlement or a building).
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct LogisticsNode {
    pub id: NodeId,
    pub kind: String,
    pub settlement: Option<SettlementId>,
    pub position: Option<crate::ids::Location>,
    pub has_port: bool,
}

/// A delivery that is on its way.
///
/// The goods leave the source only when the mod confirms the real handover of
/// the carrier: until then the model keeps the goods in the source and the
/// route is not planned a second time.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Transit {
    /// Identifier of the plan that started the delivery.
    pub plan_id: String,
    /// Stable key of the route: the same route is never dispatched twice.
    pub route: String,
    /// Resident that carries the goods.
    pub carrier: String,
    /// Storage the goods leave.
    pub from: String,
    /// Storage the goods arrive at.
    pub to: String,
    /// The goods of the delivery.
    pub resources: ResourceVec,
    /// Construction site that waits for the goods.
    pub site_id: Option<String>,
    /// Tick of the planning step that started the delivery.
    pub opened_tick: u64,
}

/// The whole logistics network.
#[derive(Clone, Debug, Default, PartialEq, Serialize, Deserialize)]
pub struct LogisticsState {
    pub warehouses: BTreeMap<WarehouseId, Warehouse>,
    pub nodes: BTreeMap<NodeId, LogisticsNode>,
    pub routes: BTreeMap<RouteId, Route>,
    pub shipments: BTreeMap<ShipmentId, Shipment>,
    /// The deliveries that wait for the real handover of the goods.
    #[serde(default)]
    pub transit: BTreeMap<String, Transit>,
}

impl LogisticsState {
    pub fn add_route(&mut self, route: Route) {
        self.routes.insert(route.id.clone(), route);
    }

    /// Creates a route between two nodes if it does not exist yet.
    pub fn ensure_route(
        &mut self,
        id: RouteId,
        mode: TransportMode,
        from: NodeId,
        to: NodeId,
        distance: f64,
        ticks_per_hour: u64,
    ) -> RouteId {
        if let Some(existing) = self.routes.get(&id) {
            return existing.id.clone();
        }
        let hours = (distance / mode.blocks_per_hour()).max(1.0);
        let travel_ticks = (hours * ticks_per_hour as f64) as u64;
        let cost = Money::from_copper((distance * 0.5) as i64);
        self.routes.insert(
            id.clone(),
            Route { id: id.clone(), mode, from, to, distance, travel_ticks, cost, active: true, capacity: 512 },
        );
        id
    }
}
