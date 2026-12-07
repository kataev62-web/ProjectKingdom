//! Logistics: warehouses, routes, land and sea transport.
//!
//! The logistics subsystem builds the transport network of the kingdom and
//! moves the goods between the settlements:
//!
//!   * every pair of settlements is connected by a route - a sea route when
//!     both of them own a port, a land route otherwise;
//!   * a settlement that has a surplus in its warehouse and a neighbour that
//!     lacks the goods gets a shipment; the cargo leaves the storage of the
//!     sender when the plan is issued, therefore the goods are never counted
//!     twice;
//!   * a shipment that arrived is unloaded into the warehouse of the receiver,
//!     the capacity of that warehouse is respected.
//!
//! The subsystem never creates goods: a shipment only carries what the source
//! warehouse really holds.

use std::collections::BTreeMap;

use crate::domain::economy::Warehouse;
use crate::domain::npc::ProfessionKind;
use crate::domain::world::{Shipment, ShipmentState, TransportMode};
use crate::ids::{Location, NodeId, RouteId, SettlementId, ShipmentId, WarehouseId};
use crate::plans::{LogisticsPlan, Plan};
use crate::resources::ResourceVec;
use crate::state::EngineState;
use crate::systems::{EngineEvent, StepContext, SubsystemInfo};

/// Static description of the subsystem.
pub const INFO: SubsystemInfo = SubsystemInfo {
    id: "logistics",
    order: 80,
    title: "Logistics: warehouses, routes, land and sea transport",
    depends_on: &["enterprise"],
};

/// Items a settlement keeps before they are offered to the neighbours.
const SURPLUS_THRESHOLD: i64 = 64;

/// Items a settlement needs before a shipment is pointless.
const SHORTAGE_THRESHOLD: i64 = 16;

/// Distance used when the position of a settlement is unknown.
const DEFAULT_DISTANCE: f64 = 512.0;

/// Runs one planning step of the subsystem.
pub fn step(state: &mut EngineState, ctx: &mut StepContext) -> Vec<EngineEvent> {
    let mut events = Vec::new();
    events.extend(unload_arrived(state, ctx));
    events.extend(build_routes(state, ctx));
    events.extend(plan_shipments(state, ctx));
    events
}

/// Storage of the given id, no matter whether it is registered in the world
/// model or only in the logistics network.
fn warehouse_of<'a>(state: &'a EngineState, id: &WarehouseId) -> Option<&'a Warehouse> {
    state.warehouses.get(id).or_else(|| state.logistics.warehouses.get(id))
}

/// Mutable counterpart of [`warehouse_of`].
fn warehouse_mut<'a>(state: &'a mut EngineState, id: &WarehouseId) -> Option<&'a mut Warehouse> {
    if state.warehouses.contains_key(id) {
        state.warehouses.get_mut(id)
    } else {
        state.logistics.warehouses.get_mut(id)
    }
}

/// Limits a resource vector to the given number of items.
fn limited(vector: &ResourceVec, free: i64) -> ResourceVec {
    let mut out = ResourceVec::new();
    let mut left = free.max(0);
    for (resource, amount) in vector.iter() {
        if left <= 0 {
            break;
        }
        let take = (*amount).min(left);
        out.add_amount(resource.clone(), take);
        left -= take;
    }
    out
}

/// The goods that are left when `part` is taken out of `whole`.
fn remainder(whole: &ResourceVec, part: &ResourceVec) -> ResourceVec {
    let mut out = ResourceVec::new();
    for (resource, amount) in whole.iter() {
        let left = amount - part.get(resource);
        if left > 0 {
            out.add_amount(resource.clone(), left);
        }
    }
    out
}

/// Node of the logistics network that belongs to a settlement.
fn node_of(settlement: &SettlementId) -> NodeId {
    NodeId::external(format!("settlement:{}", settlement.as_str()))
}

/// Settlement a node of the network belongs to.
fn settlement_of_node(state: &EngineState, node: &NodeId) -> Option<SettlementId> {
    if let Some(known) = state.logistics.nodes.get(node) {
        if let Some(settlement) = &known.settlement {
            return Some(settlement.clone());
        }
    }
    node.as_str()
        .strip_prefix("settlement:")
        .map(SettlementId::external)
}

/// Identifier of the route between two settlements.
fn route_of(from: &SettlementId, to: &SettlementId) -> RouteId {
    RouteId::external(format!("route:{}:{}", from.as_str(), to.as_str()))
}

/// True when the settlement owns a port.
fn has_port(state: &EngineState, settlement: &SettlementId) -> bool {
    state
        .logistics
        .nodes
        .values()
        .any(|node| node.settlement.as_ref() == Some(settlement) && node.has_port)
        || state
            .buildings
            .values()
            .any(|building| building.kind == "port" && building.settlement.as_ref() == Some(settlement))
}

/// Position of a settlement, taken from its buildings.
fn position_of(state: &EngineState, settlement: &SettlementId) -> Option<Location> {
    state
        .buildings
        .values()
        .find(|building| building.settlement.as_ref() == Some(settlement))
        .and_then(|building| building.location.clone())
}

/// Distance between two settlements in blocks.
fn distance_between(state: &EngineState, from: &SettlementId, to: &SettlementId) -> f64 {
    match (position_of(state, from), position_of(state, to)) {
        (Some(from), Some(to)) => {
            let dx = from.x - to.x;
            let dz = from.z - to.z;
            (dx * dx + dz * dz).sqrt().max(1.0)
        }
        _ => DEFAULT_DISTANCE,
    }
}

/// Warehouse of a settlement.
fn settlement_warehouse(state: &EngineState, settlement: &SettlementId) -> Option<WarehouseId> {
    state
        .warehouses
        .iter()
        .find(|(_, warehouse)| warehouse.owner_kind == "settlement" && warehouse.owner_id == settlement.as_str())
        .map(|(id, _)| id.clone())
        .or_else(|| {
            state
                .logistics
                .warehouses
                .iter()
                .find(|(_, warehouse)| {
                    warehouse.owner_kind == "settlement" && warehouse.owner_id == settlement.as_str()
                })
                .map(|(id, _)| id.clone())
        })
}

/// Hauler or sailor of the settlement that carries the goods.
fn pick_carrier(state: &EngineState, settlement: &SettlementId) -> Option<crate::ids::NpcId> {
    let residents = state.settlements.get(settlement)?;
    for id in &residents.residents {
        let fits = state
            .npcs
            .get(id)
            .map(|npc| {
                npc.is_alive()
                    && matches!(
                        ProfessionKind::from_id(npc.profession.as_deref().unwrap_or("")),
                        ProfessionKind::Hauler | ProfessionKind::Sailor
                    )
            })
            .unwrap_or(false);
        if fits {
            return Some(id.clone());
        }
    }
    None
}

/// Connects every pair of settlements with a route.
fn build_routes(state: &mut EngineState, ctx: &StepContext) -> Vec<EngineEvent> {
    let settlements: Vec<SettlementId> = state.settlements.keys().cloned().collect();
    let mut events = Vec::new();
    for from in &settlements {
        for to in &settlements {
            if from == to {
                continue;
            }
            let route_id = route_of(from, to);
            if state.logistics.routes.contains_key(&route_id) {
                continue;
            }
            let mode = if has_port(state, from) && has_port(state, to) {
                TransportMode::Sea
            } else {
                TransportMode::Land
            };
            let distance = distance_between(state, from, to);
            let created = state.logistics.ensure_route(
                route_id,
                mode,
                node_of(from),
                node_of(to),
                distance,
                ctx.ticks_per_hour,
            );
            events.push(
                EngineEvent::new(
                    ctx.tick,
                    "logistics_route",
                    created.as_str(),
                    format!("{} -> {} ({} blocks)", from.as_str(), to.as_str(), distance),
                )
                .with_amount(distance as i64),
            );
        }
    }
    events
}

/// Unloads the shipments that arrived.
fn unload_arrived(state: &mut EngineState, ctx: &StepContext) -> Vec<EngineEvent> {
    let shipment_ids: Vec<ShipmentId> = state.logistics.shipments.keys().cloned().collect();
    let mut events = Vec::new();
    for shipment_id in shipment_ids {
        let Some(shipment) = state.logistics.shipments.get(&shipment_id) else { continue };
        if shipment.arrival_tick > ctx.tick {
            continue;
        }
        if matches!(shipment.state, ShipmentState::Delivered | ShipmentState::Lost) {
            continue;
        }
        let Some(route) = state.logistics.routes.get(&shipment.route) else { continue };
        let Some(settlement) = settlement_of_node(state, &route.to) else { continue };
        let Some(warehouse_id) = settlement_warehouse(state, &settlement) else { continue };
        let cargo = shipment.cargo.clone();
        let moved = match warehouse_mut(state, &warehouse_id) {
            Some(warehouse) => {
                let part = limited(&cargo, warehouse.free_capacity());
                warehouse.contents.add(&part);
                part
            }
            None => ResourceVec::new(),
        };
        let left = remainder(&cargo, &moved);
        if let Some(shipment) = state.logistics.shipments.get_mut(&shipment_id) {
            shipment.cargo = left.clone();
            shipment.state = if left.is_empty() {
                ShipmentState::Delivered
            } else {
                ShipmentState::Lost
            };
        }
        events.push(
            EngineEvent::new(
                ctx.tick,
                "logistics_arrived",
                shipment_id.as_str(),
                format!("items={} lost={}", moved.total(), left.total()),
            )
            .with_amount(moved.total()),
        );
    }
    events
}

/// Plans the shipments between the settlements.
fn plan_shipments(state: &mut EngineState, ctx: &mut StepContext) -> Vec<EngineEvent> {
    let settlements: Vec<SettlementId> = state.settlements.keys().cloned().collect();
    let mut events = Vec::new();
    for from in &settlements {
        for to in &settlements {
            if from == to {
                continue;
            }
            let Some(source_id) = settlement_warehouse(state, from) else { continue };
            let Some(destination_id) = settlement_warehouse(state, to) else { continue };
            let route_id = route_of(from, to);
            let Some(route) = state.logistics.routes.get(&route_id) else { continue };
            let Some(source) = warehouse_of(state, &source_id) else { continue };
            let Some(destination) = warehouse_of(state, &destination_id) else { continue };
            let free = destination.free_capacity();
            if free <= 0 {
                continue;
            }
            // The surplus of the sender that the receiver lacks.
            let mut cargo = ResourceVec::new();
            for (resource, amount) in source.contents.iter() {
                if *amount < SURPLUS_THRESHOLD {
                    continue;
                }
                if destination.contents.get(resource) >= SHORTAGE_THRESHOLD {
                    continue;
                }
                cargo.add_amount(resource.clone(), amount - SURPLUS_THRESHOLD);
            }
            let cargo = limited(&cargo, free.min(route.capacity));
            if cargo.is_empty() {
                continue;
            }
            let carrier = pick_carrier(state, from);
            let departure_tick = ctx.tick;
            let arrival_tick = departure_tick + route.travel_ticks;
            let shipment_id = ShipmentId::external(format!("ship:{}:{}", route_id.as_str(), departure_tick));
            ctx.push_plan(Plan::Logistics(LogisticsPlan {
                route_id: route_id.as_str().to_string(),
                mode: match route.mode {
                    TransportMode::Sea => "sea".to_string(),
                    TransportMode::Land => "land".to_string(),
                },
                from_node: route.from.as_str().to_string(),
                to_node: route.to.as_str().to_string(),
                cargo: cargo.clone(),
                carrier_id: carrier.as_ref().map(|id| id.as_str().to_string()),
                departure_tick,
                arrival_tick,
            }));
            // The cargo leaves the storage of the sender.
            if let Some(source) = warehouse_mut(state, &source_id) {
                source.contents.remove(&cargo);
            }
            state.logistics.shipments.insert(
                shipment_id.clone(),
                Shipment {
                    id: shipment_id.clone(),
                    route: route_id.clone(),
                    cargo: cargo.clone(),
                    carrier,
                    departure_tick,
                    arrival_tick,
                    state: ShipmentState::Preparing,
                },
            );
            events.push(
                EngineEvent::new(
                    ctx.tick,
                    "logistics_depart",
                    shipment_id.as_str(),
                    format!("{} -> {}", from.as_str(), to.as_str()),
                )
                .with_amount(cargo.total()),
            );
        }
    }
    events
}

/// Number of routes of the network.
pub fn network_size(state: &EngineState) -> usize {
    state.logistics.routes.len()
}

/// Goods that are currently on their way.
pub fn cargo_in_transit(state: &EngineState) -> i64 {
    state
        .logistics
        .shipments
        .values()
        .filter(|shipment| !matches!(shipment.state, ShipmentState::Delivered | ShipmentState::Lost))
        .map(|shipment| shipment.cargo.total())
        .sum()
}

/// Number of routes per settlement, used by the reports of the engine.
pub fn network_by_settlement(state: &EngineState) -> BTreeMap<SettlementId, usize> {
    let mut summary = BTreeMap::new();
    for route in state.logistics.routes.values() {
        if let Some(settlement) = settlement_of_node(state, &route.from) {
            *summary.entry(settlement).or_insert(0) += 1;
        }
    }
    summary
}

#[cfg(test)]
mod tests {
    use std::collections::BTreeSet;

    use super::*;
    use crate::domain::npc::{Npc, NpcStatus};
    use crate::domain::world::{LogisticsNode, Route, Settlement, SettlementKind};
    use crate::ids::NpcId;
    use crate::money::Money;
    use crate::state::TICKS_PER_HOUR;

    fn context(tick: u64) -> StepContext {
        StepContext {
            tick,
            game_time: 0,
            hour: 0,
            ticks_per_hour: TICKS_PER_HOUR,
            focus_chunks: BTreeSet::new(),
            include_background: false,
            observations: Vec::new(),
            plans: Vec::new(),
            events: Vec::new(),
        }
    }

    fn settlement(id: &str, name: &str) -> Settlement {
        let mut settlement = Settlement::new(SettlementId::external(id), name, SettlementKind::Village);
        settlement.residents.push(NpcId::external("npc-1"));
        settlement
    }

    fn warehouse(id: &str, owner: &str, contents: ResourceVec, capacity: i64) -> Warehouse {
        Warehouse {
            id: WarehouseId::external(id),
            owner_kind: "settlement".to_string(),
            owner_id: owner.to_string(),
            contents,
            capacity,
            sealed: false,
        }
    }

    fn hauler() -> Npc {
        let mut npc = Npc::new(NpcId::external("npc-1"), "Hauler");
        npc.profession = Some("hauler".to_string());
        npc.status = NpcStatus::Working;
        npc
    }

    fn logistics_plans(ctx: &StepContext) -> Vec<&LogisticsPlan> {
        ctx.plans
            .iter()
            .filter_map(|envelope| match &envelope.body {
                Plan::Logistics(plan) => Some(plan),
                _ => None,
            })
            .collect()
    }

    #[test]
    fn a_route_is_created_between_two_settlements() {
        let mut state = EngineState::default();
        state
            .settlements
            .insert(SettlementId::external("set-1"), settlement("set-1", "North"));
        state
            .settlements
            .insert(SettlementId::external("set-2"), settlement("set-2", "South"));
        for id in ["set-1", "set-2"] {
            let node_id = NodeId::external(format!("settlement:{}", id));
            state.logistics.nodes.insert(
                node_id.clone(),
                LogisticsNode {
                    id: node_id,
                    kind: "settlement".to_string(),
                    settlement: Some(SettlementId::external(id)),
                    position: None,
                    has_port: true,
                },
            );
        }

        let mut ctx = context(1);
        let events = step(&mut state, &mut ctx);

        assert!(events.iter().any(|event| event.kind == "logistics_route"));
        let route = state
            .logistics
            .routes
            .get(&route_of(&SettlementId::external("set-1"), &SettlementId::external("set-2")))
            .expect("route");
        assert_eq!(route.mode, TransportMode::Sea);
        assert_eq!(route.from, node_of(&SettlementId::external("set-1")));
        assert_eq!(route.to, node_of(&SettlementId::external("set-2")));
    }

    #[test]
    fn a_land_route_is_used_when_a_settlement_has_no_port() {
        let mut state = EngineState::default();
        state
            .settlements
            .insert(SettlementId::external("set-1"), settlement("set-1", "North"));
        state
            .settlements
            .insert(SettlementId::external("set-2"), settlement("set-2", "South"));
        let node_id = NodeId::external("settlement:set-1");
        state.logistics.nodes.insert(
            node_id.clone(),
            LogisticsNode {
                id: node_id,
                kind: "settlement".to_string(),
                settlement: Some(SettlementId::external("set-1")),
                position: None,
                has_port: true,
            },
        );

        let mut ctx = context(1);
        step(&mut state, &mut ctx);
        let route = state
            .logistics
            .routes
            .get(&route_of(&SettlementId::external("set-1"), &SettlementId::external("set-2")))
            .expect("route");
        assert_eq!(route.mode, TransportMode::Land);
    }

    #[test]
    fn a_shipment_carries_only_what_the_source_warehouse_holds() {
        let mut state = EngineState::default();
        state
            .settlements
            .insert(SettlementId::external("set-1"), settlement("set-1", "North"));
        state
            .settlements
            .insert(SettlementId::external("set-2"), settlement("set-2", "South"));
        state.npcs.insert(NpcId::external("npc-1"), hauler());
        state.warehouses.insert(
            WarehouseId::external("wh-1"),
            warehouse("wh-1", "set-1", ResourceVec::single("minecraft:wheat", 100), 500),
        );
        state.warehouses.insert(
            WarehouseId::external("wh-2"),
            warehouse("wh-2", "set-2", ResourceVec::new(), 500),
        );

        let mut ctx = context(1);
        let events = step(&mut state, &mut ctx);

        let plans = logistics_plans(&ctx);
        assert_eq!(plans.len(), 1, "only the surplus is shipped");
        assert_eq!(plans[0].cargo.get("minecraft:wheat"), 100 - SURPLUS_THRESHOLD);
        assert!(plans[0].cargo.total() <= 100, "the cargo never exceeds the stock");
        assert_eq!(plans[0].carrier_id.as_deref(), Some("npc-1"));
        assert!(events.iter().any(|event| event.kind == "logistics_depart"));

        let source = state.warehouses.get(&WarehouseId::external("wh-1")).expect("storage");
        assert_eq!(source.contents.get("minecraft:wheat"), SURPLUS_THRESHOLD);
        let shipments = state.logistics.shipments.values().collect::<Vec<_>>();
        assert_eq!(shipments.len(), 1);
        assert_eq!(shipments[0].state, ShipmentState::Preparing);
    }

    #[test]
    fn an_arrived_shipment_is_unloaded_and_respects_the_capacity() {
        let mut state = EngineState::default();
        state
            .settlements
            .insert(SettlementId::external("set-1"), settlement("set-1", "North"));
        state
            .settlements
            .insert(SettlementId::external("set-2"), settlement("set-2", "South"));
        state.warehouses.insert(
            WarehouseId::external("wh-2"),
            warehouse("wh-2", "set-2", ResourceVec::new(), 10),
        );
        let route_id = route_of(&SettlementId::external("set-1"), &SettlementId::external("set-2"));
        state.logistics.add_route(Route {
            id: route_id.clone(),
            mode: TransportMode::Land,
            from: node_of(&SettlementId::external("set-1")),
            to: node_of(&SettlementId::external("set-2")),
            distance: 100.0,
            travel_ticks: 10,
            cost: Money::ZERO,
            active: true,
            capacity: 512,
        });
        state.logistics.shipments.insert(
            ShipmentId::external("ship-1"),
            Shipment {
                id: ShipmentId::external("ship-1"),
                route: route_id,
                cargo: ResourceVec::single("minecraft:wheat", 40),
                carrier: None,
                departure_tick: 0,
                arrival_tick: 5,
                state: ShipmentState::Preparing,
            },
        );

        let mut ctx = context(10);
        let events = step(&mut state, &mut ctx);

        let destination = state.warehouses.get(&WarehouseId::external("wh-2")).expect("storage");
        assert_eq!(destination.contents.get("minecraft:wheat"), 10);
        assert!(destination.contents.total() <= 10, "the storage does not overflow");
        let shipment = state.logistics.shipments.get(&ShipmentId::external("ship-1")).expect("shipment");
        assert_eq!(shipment.state, ShipmentState::Lost);
        assert_eq!(shipment.cargo.get("minecraft:wheat"), 30);
        assert!(events.iter().any(|event| event.kind == "logistics_arrived"));
    }

    #[test]
    fn the_carrier_has_to_be_a_hauler() {
        let mut state = EngineState::default();
        let mut owner = settlement("set-1", "North");
        owner.residents.clear();
        owner.residents.push(NpcId::external("npc-2"));
        state.settlements.insert(SettlementId::external("set-1"), owner);
        state
            .settlements
            .insert(SettlementId::external("set-2"), settlement("set-2", "South"));
        let mut farmer = Npc::new(NpcId::external("npc-2"), "Farmer");
        farmer.profession = Some("farmer".to_string());
        farmer.status = NpcStatus::Working;
        state.npcs.insert(NpcId::external("npc-2"), farmer);
        state.warehouses.insert(
            WarehouseId::external("wh-1"),
            warehouse("wh-1", "set-1", ResourceVec::single("minecraft:wheat", 200), 500),
        );
        state.warehouses.insert(
            WarehouseId::external("wh-2"),
            warehouse("wh-2", "set-2", ResourceVec::new(), 500),
        );

        let mut ctx = context(1);
        step(&mut state, &mut ctx);
        let plans = logistics_plans(&ctx);
        assert_eq!(plans.len(), 1);
        assert_eq!(plans[0].carrier_id, None, "a farmer does not carry the goods");
    }

    #[test]
    fn the_network_summary_counts_the_routes() {
        let mut state = EngineState::default();
        state
            .settlements
            .insert(SettlementId::external("set-1"), settlement("set-1", "North"));
        state
            .settlements
            .insert(SettlementId::external("set-2"), settlement("set-2", "South"));
        let mut ctx = context(1);
        step(&mut state, &mut ctx);
        assert_eq!(network_size(&state), 2);
        assert_eq!(cargo_in_transit(&state), 0);
        assert!(network_by_settlement(&state).contains_key(&SettlementId::external("set-1")));
    }
}
