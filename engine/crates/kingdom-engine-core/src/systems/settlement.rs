//! Settlements: population, territory, construction, development.
//!
//! The settlement subsystem keeps the town hall of a settlement in sync with
//! the world:
//!
//!   * the territory counters (the number of plots and the plot capacity) are
//!     refreshed and the services of the rank are applied;
//!   * every construction site that is not finished produces a construction
//!     plan and - when the goods really exist - a delivery plan;
//!   * a settlement that has enough residents and enough money grows: its
//!     development level rises and the rank (and with it the plot capacity)
//!     follows.
//!
//! The subsystem never creates goods and never creates money: it reads the
//! storages and the treasury of the world.

use std::collections::BTreeSet;

use crate::domain::economy::Warehouse;
use crate::domain::npc::{NpcStatus, ProfessionKind};
use crate::domain::world::{ConstructionSite, Settlement, SettlementKind, Transit};
use crate::ids::{NpcId, SettlementId, WarehouseId};
use crate::money::Money;
use crate::plans::{ConstructionPlan, DeliverGoodsPlan, DevelopmentPlan, Plan};
use crate::resources::ResourceVec;
use crate::state::EngineState;
use crate::systems::{delivery_route, EngineEvent, StepContext, SubsystemInfo};

/// Static description of the subsystem.
pub const INFO: SubsystemInfo = SubsystemInfo {
    id: "settlement",
    order: 85,
    title: "Settlements: population, territory, construction, development",
    depends_on: &["enterprise", "logistics"],
};

/// Feature of a development plan that grows a settlement.
const EXPANSION_FEATURE: &str = "expansion";

/// Priority of a delivery that carries goods to a construction site.
const DELIVERY_PRIORITY: i32 = 6;

/// Runs one planning step of the subsystem.
pub fn step(state: &mut EngineState, ctx: &mut StepContext) -> Vec<EngineEvent> {
    let mut events = Vec::new();
    events.extend(sync_territory(state, ctx));
    events.extend(plan_construction(state, ctx));
    events.extend(plan_growth(state, ctx));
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

/// Part of `needed` that the available goods can cover.
fn take_available(needed: &ResourceVec, available: &ResourceVec) -> ResourceVec {
    let mut out = ResourceVec::new();
    for (resource, amount) in needed.iter() {
        let take = (*amount).min(available.get(resource));
        if take > 0 {
            out.add_amount(resource.clone(), take);
        }
    }
    out
}

/// Services a settlement of the given rank offers.
fn expected_services(kind: SettlementKind) -> BTreeSet<String> {
    let mut services = BTreeSet::new();
    services.insert("townhall".to_string());
    if kind.rank_index() >= SettlementKind::Village.rank_index() {
        services.insert("storage".to_string());
        services.insert("lease".to_string());
        services.insert("bank".to_string());
    }
    if kind.rank_index() >= SettlementKind::Town.rank_index() {
        services.insert("market".to_string());
    }
    if kind.rank_index() >= SettlementKind::City.rank_index() {
        services.insert("port".to_string());
    }
    services
}

/// Highest development level a settlement of the given rank may reach.
fn max_development_level(kind: SettlementKind) -> u32 {
    kind.rank_index() + 2
}

/// Residents a settlement of the given rank needs before it may grow.
fn required_residents(kind: SettlementKind) -> u32 {
    4 * 2u32.pow(kind.rank_index())
}

/// Cost of the next development step of a settlement.
fn growth_cost(level: u32, kind: SettlementKind) -> Money {
    Money::from_copper(200 * (level as i64 + 1) * (kind.rank_index() as i64 + 1))
}

/// Rank that follows the given one.
fn next_kind(kind: SettlementKind) -> SettlementKind {
    match kind {
        SettlementKind::Hamlet => SettlementKind::Village,
        SettlementKind::Village => SettlementKind::Town,
        SettlementKind::Town => SettlementKind::City,
        SettlementKind::City => SettlementKind::City,
    }
}

/// Refreshes the territory counters and the services of the settlements.
fn sync_territory(state: &mut EngineState, ctx: &StepContext) -> Vec<EngineEvent> {
    let settlement_ids: Vec<SettlementId> = state.settlements.keys().cloned().collect();
    let mut events = Vec::new();
    for settlement_id in settlement_ids {
        let Some(settlement) = state.settlements.get(&settlement_id) else { continue };
        let plots = settlement.plots.len() as u32;
        let free = settlement.available_plots();
        let capacity = settlement.plot_capacity();
        let services = expected_services(settlement.kind);
        if let Some(settlement) = state.settlements.get_mut(&settlement_id) {
            settlement.territory_chunks = plots;
            settlement.services = services;
        }
        events.push(
            EngineEvent::new(
                ctx.tick,
                "settlement_territory",
                settlement_id.as_str(),
                format!("plots={} free={} capacity={}", plots, free, capacity),
            )
            .with_amount(plots as i64),
        );
    }
    events
}

/// Plans the construction of the sites that are not finished.
fn plan_construction(state: &mut EngineState, ctx: &mut StepContext) -> Vec<EngineEvent> {
    let site_ids: Vec<String> = state.constructions.keys().cloned().collect();
    let mut events = Vec::new();
    for site_id in site_ids {
        let Some(site) = state.constructions.get(&site_id) else { continue };
        if site.complete {
            continue;
        }
        let missing = site.missing();
        if missing.is_empty() {
            continue;
        }
        let required = site.required.clone();
        let blueprint = site.blueprint.clone();
        let settlement_id = site.settlement.clone();
        let enterprise_id = site.enterprise.clone();
        let enterprise_name = site.enterprise_name.clone();
        // The goods the town hall of the settlement can hand over.
        if let Some(settlement_id) = &settlement_id {
            if let Some(storage_id) = settlement_storage(state, settlement_id) {
                let available = match warehouse_of(state, &storage_id) {
                    Some(storage) => take_available(&missing, &storage.contents),
                    None => ResourceVec::new(),
                };
                if !available.is_empty() {
                    if let Some(carrier) = pick_carrier(state, settlement_id) {
                        let destination = site_storage(state, site, &storage_id);
                        // The route is never dispatched twice: the goods wait for
                        // the real handover of the carrier.
                        let route = delivery_route(carrier.as_str(), storage_id.as_str(), destination.as_str());
                        if state.logistics.transit.contains_key(&route) {
                            continue;
                        }
                        ctx.push_plan(Plan::DeliverGoods(DeliverGoodsPlan {
                            npc_id: carrier.as_str().to_string(),
                            from_storage: storage_id.as_str().to_string(),
                            to_storage: destination.as_str().to_string(),
                            resources: available.clone(),
                            priority: DELIVERY_PRIORITY,
                        }));
                        // The goods leave the storage only when the carrier really
                        // hands them over.
                        let transit = Transit {
                            plan_id: String::new(),
                            route: route.clone(),
                            carrier: carrier.as_str().to_string(),
                            from: storage_id.as_str().to_string(),
                            to: destination.as_str().to_string(),
                            resources: available.clone(),
                            site_id: Some(site_id.clone()),
                            opened_tick: ctx.tick,
                        };
                        state.logistics.transit.insert(route, transit);
                    }
                }
            }
        }
        ctx.push_plan(Plan::Construction(ConstructionPlan {
            site_id: site_id.clone(),
            settlement_id: settlement_id.map(|value| value.as_str().to_string()),
            blueprint: blueprint.clone(),
            enterprise_id: enterprise_id.map(|value| value.as_str().to_string()),
            enterprise_name: enterprise_name.clone(),
            required: required.clone(),
            deliver: missing.clone(),
        }));
        events.push(
            EngineEvent::new(
                ctx.tick,
                "settlement_construction",
                site_id.clone(),
                format!("blueprint={} missing={}", blueprint, missing.total()),
            )
            .with_amount(missing.total()),
        );
    }
    events
}

/// Plans the growth of the settlements that are able to pay for it.
fn plan_growth(state: &mut EngineState, ctx: &mut StepContext) -> Vec<EngineEvent> {
    let settlement_ids: Vec<SettlementId> = state.settlements.keys().cloned().collect();
    let mut events = Vec::new();
    for settlement_id in settlement_ids {
        let Some(settlement) = state.settlements.get(&settlement_id) else { continue };
        if settlement.development_level >= max_development_level(settlement.kind) {
            continue;
        }
        if (settlement.residents.len() as u32) < required_residents(settlement.kind) {
            continue;
        }
        let cost = growth_cost(settlement.development_level, settlement.kind);
        if settlement.treasury < cost {
            continue;
        }
        let description = format!(
            "Expands {} to the development level {}",
            settlement.name,
            settlement.development_level + 1
        );
        ctx.push_plan(Plan::Development(DevelopmentPlan {
            enterprise_id: settlement_id.as_str().to_string(),
            settlement_id: Some(settlement_id.as_str().to_string()),
            feature: EXPANSION_FEATURE.to_string(),
            cost,
            description: description.clone(),
        }));
        if let Some(settlement) = state.settlements.get_mut(&settlement_id) {
            settlement.development_level += 1;
            if settlement.development_level > settlement.kind.rank_index() {
                settlement.kind = next_kind(settlement.kind);
            }
        }
        events.push(
            EngineEvent::new(ctx.tick, "settlement_development", settlement_id.as_str(), description)
                .with_amount(cost.copper()),
        );
    }
    events
}

/// Storage of the settlement itself.
fn settlement_storage(state: &EngineState, settlement: &SettlementId) -> Option<WarehouseId> {
    state
        .warehouses
        .iter()
        .find(|(_, warehouse)| {
            warehouse.owner_kind == "settlement" && warehouse.owner_id == settlement.as_str()
        })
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

/// Storage the goods of a construction site are delivered to.
fn site_storage(state: &EngineState, site: &ConstructionSite, fallback: &WarehouseId) -> WarehouseId {
    for (id, warehouse) in &state.warehouses {
        if warehouse.owner_id == site.id {
            return id.clone();
        }
    }
    for binding in state.storage_bindings.values() {
        if !binding.active || binding.storage_kind != "raw_storage" {
            continue;
        }
        let storage_id = WarehouseId::external(binding.storage_id.clone());
        let belongs_to_site = state
            .warehouses
            .get(&storage_id)
            .map(|warehouse| warehouse.owner_id == site.id)
            .unwrap_or(false);
        if belongs_to_site {
            return storage_id;
        }
    }
    fallback.clone()
}

/// Resident of the settlement that carries the goods to the site.
fn pick_carrier(state: &EngineState, settlement: &SettlementId) -> Option<NpcId> {
    let residents = state.settlements.get(settlement)?;
    for id in &residents.residents {
        let fits = state
            .npcs
            .get(id)
            .map(|npc| {
                npc.is_alive()
                    && matches!(
                        ProfessionKind::from_id(npc.profession.as_deref().unwrap_or("")),
                        ProfessionKind::Builder | ProfessionKind::Hauler
                    )
            })
            .unwrap_or(false);
        if fits {
            return Some(id.clone());
        }
    }
    for id in &residents.residents {
        if state
            .npcs
            .get(id)
            .map(|npc| npc.is_alive() && matches!(npc.status, NpcStatus::Working))
            .unwrap_or(false)
        {
            return Some(id.clone());
        }
    }
    None
}

/// Number of plots a settlement owns.
pub fn territory_size(settlement: &Settlement) -> u32 {
    settlement.plots.len() as u32
}

#[cfg(test)]
mod tests {
    use std::collections::BTreeSet;

    use super::*;
    use crate::domain::npc::Npc;
    use crate::ids::{EnterpriseId, Location};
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

    fn settlement(kind: SettlementKind, residents: usize) -> Settlement {
        let mut settlement = Settlement::new(SettlementId::external("set-1"), "Mills", kind);
        for index in 0..residents {
            settlement
                .residents
                .push(NpcId::external(format!("npc-{}", index)));
        }
        settlement.treasury = Money::from_copper(100_000);
        settlement
    }

    fn builder() -> Npc {
        let mut npc = Npc::new(NpcId::external("npc-0"), "Builder");
        npc.profession = Some("builder".to_string());
        npc.status = NpcStatus::Working;
        npc.location = Some(Location { dimension: "minecraft:overworld".to_string(), x: 8.0, y: 64.0, z: 8.0 });
        npc
    }

    fn storage(id: &str, owner: &str, contents: ResourceVec, capacity: i64) -> Warehouse {
        Warehouse {
            id: WarehouseId::external(id),
            owner_kind: "settlement".to_string(),
            owner_id: owner.to_string(),
            contents,
            capacity,
            sealed: false,
        }
    }

    fn site(required: ResourceVec) -> ConstructionSite {
        ConstructionSite {
            id: "site-1".to_string(),
            settlement: Some(SettlementId::external("set-1")),
            blueprint: "minecraft:stone_bricks".to_string(),
            enterprise: Some(EnterpriseId::external("ent-1")),
            enterprise_name: Some("Iron mine".to_string()),
            required,
            delivered: ResourceVec::new(),
            complete: false,
        }
    }

    fn deliveries(ctx: &StepContext) -> Vec<&DeliverGoodsPlan> {
        ctx.plans
            .iter()
            .filter_map(|envelope| match &envelope.body {
                Plan::DeliverGoods(plan) => Some(plan),
                _ => None,
            })
            .collect()
    }

    fn constructions(ctx: &StepContext) -> Vec<&ConstructionPlan> {
        ctx.plans
            .iter()
            .filter_map(|envelope| match &envelope.body {
                Plan::Construction(plan) => Some(plan),
                _ => None,
            })
            .collect()
    }

    fn developments(ctx: &StepContext) -> Vec<&DevelopmentPlan> {
        ctx.plans
            .iter()
            .filter_map(|envelope| match &envelope.body {
                Plan::Development(plan) => Some(plan),
                _ => None,
            })
            .collect()
    }

    #[test]
    fn a_construction_site_with_missing_resources_produces_a_delivery_plan() {
        let mut state = EngineState::default();
        state
            .settlements
            .insert(SettlementId::external("set-1"), settlement(SettlementKind::Village, 1));
        state.npcs.insert(NpcId::external("npc-0"), builder());
        state.warehouses.insert(
            WarehouseId::external("wh-1"),
            storage("wh-1", "set-1", ResourceVec::single("minecraft:stone", 30), 100),
        );
        state.constructions.insert(
            "site-1".to_string(),
            site(ResourceVec::single("minecraft:stone", 50)),
        );

        let mut ctx = context(1);
        let events = step(&mut state, &mut ctx);

        let plans = deliveries(&ctx);
        assert_eq!(plans.len(), 1);
        assert_eq!(plans[0].resources.get("minecraft:stone"), 30);
        assert_eq!(plans[0].npc_id, "npc-0");
        let construction = constructions(&ctx);
        assert_eq!(construction.len(), 1);
        assert_eq!(construction[0].site_id, "site-1");
        assert_eq!(construction[0].required.get("minecraft:stone"), 50);
        assert_eq!(construction[0].deliver.get("minecraft:stone"), 50);
        assert_eq!(construction[0].enterprise_id.as_deref(), Some("ent-1"));
        assert!(events.iter().any(|event| event.kind == "settlement_construction"));

        // The goods stay in the storage until the carrier hands them over.
        let storage = state.warehouses.get(&WarehouseId::external("wh-1")).expect("storage");
        assert_eq!(storage.contents.get("minecraft:stone"), 30);
        let site = state.constructions.get("site-1").expect("site");
        assert_eq!(site.delivered.get("minecraft:stone"), 0);
        assert_eq!(state.logistics.transit.len(), 1, "the route waits for the handover");
    }

    #[test]
    fn a_settlement_below_the_rank_limit_does_not_grow() {
        let mut state = EngineState::default();
        let mut hamlet = settlement(SettlementKind::Hamlet, 8);
        hamlet.development_level = max_development_level(SettlementKind::Hamlet);
        state.settlements.insert(SettlementId::external("set-1"), hamlet);

        let mut ctx = context(1);
        let events = step(&mut state, &mut ctx);

        assert!(developments(&ctx).is_empty(), "a hamlet at its rank limit does not grow");
        assert!(!events.iter().any(|event| event.kind == "settlement_development"));
        let settlement = state.settlements.get(&SettlementId::external("set-1")).expect("settlement");
        assert_eq!(settlement.development_level, max_development_level(SettlementKind::Hamlet));
    }

    #[test]
    fn a_settlement_with_residents_and_money_grows() {
        let mut state = EngineState::default();
        state
            .settlements
            .insert(SettlementId::external("set-1"), settlement(SettlementKind::Village, 8));

        let mut ctx = context(1);
        let events = step(&mut state, &mut ctx);

        let plans = developments(&ctx);
        assert_eq!(plans.len(), 1);
        assert_eq!(plans[0].feature, EXPANSION_FEATURE);
        assert_eq!(plans[0].enterprise_id, "set-1");
        assert_eq!(plans[0].settlement_id.as_deref(), Some("set-1"));
        assert!(events.iter().any(|event| event.kind == "settlement_development"));
        let settlement = state.settlements.get(&SettlementId::external("set-1")).expect("settlement");
        assert_eq!(settlement.development_level, 2);
    }

    #[test]
    fn a_hamlet_keeps_its_services() {
        let mut state = EngineState::default();
        state
            .settlements
            .insert(SettlementId::external("set-1"), settlement(SettlementKind::Hamlet, 1));

        let mut ctx = context(1);
        let events = step(&mut state, &mut ctx);

        let settlement = state.settlements.get(&SettlementId::external("set-1")).expect("settlement");
        assert!(settlement.services.contains("townhall"));
        assert_eq!(settlement.services, BTreeSet::from(["townhall".to_string()]));
        assert!(events.iter().any(|event| event.kind == "settlement_territory"));
    }

    #[test]
    fn a_village_offers_the_services_of_its_rank() {
        let mut state = EngineState::default();
        state
            .settlements
            .insert(SettlementId::external("set-1"), settlement(SettlementKind::Village, 1));

        let mut ctx = context(1);
        step(&mut state, &mut ctx);

        let settlement = state.settlements.get(&SettlementId::external("set-1")).expect("settlement");
        assert!(settlement.services.contains("townhall"));
        assert!(settlement.services.contains("bank"));
        assert!(!settlement.services.contains("market"));
    }
}
