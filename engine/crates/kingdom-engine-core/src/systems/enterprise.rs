//! Enterprises: production, employees, development and management.
//!
//! The enterprise subsystem plans the work of the mines, the sawmills, the
//! farms and the workshops of the kingdom:
//!
//!   * it computes how much the workers of an enterprise are able to deliver
//!     during the elapsed game hours; the result never exceeds the free
//!     capacity of the raw storage of the enterprise;
//!   * it plans the delivery of the goods a construction site is waiting for -
//!     only goods that really exist in a storage are carried;
//!   * it plans the development of an enterprise - one more mine floor or one
//!     more workplace - but only when the cash desk of the enterprise is able
//!     to pay for it.
//!
//! The subsystem never creates money: it only reads the balances, the economy
//! and bank subsystems own the money. The Java mod executes the plans and
//! reports the real result back.
//!
//! Timing: the engine is driven once per game hour, therefore one planning
//! step represents one hour of society time.

use crate::domain::economy::{Enterprise, Warehouse, Workplace};
use crate::domain::npc::{NpcStatus, ProfessionKind};
use crate::domain::world::{ConstructionSite, Transit};
use crate::ids::{EnterpriseId, NpcId, SettlementId, WarehouseId, WorkplaceId};
use crate::plans::{DeliverGoodsPlan, DevelopmentPlan, Plan};
use crate::resources::ResourceVec;
use crate::state::EngineState;
use crate::systems::{delivery_route, EngineEvent, StepContext, SubsystemInfo};

/// Static description of the subsystem.
pub const INFO: SubsystemInfo = SubsystemInfo {
    id: "enterprise",
    order: 40,
    title: "Enterprises: production, employees, development, management",
    depends_on: &[],
};

/// Items one employee produces per game hour.
fn output_per_worker(kind: &str) -> i64 {
    match kind {
        "mine" => 8,
        "sawmill" => 6,
        "farm" => 10,
        "smithy" => 4,
        "market" | "trading_post" | "port" | "bank" => 1,
        _ => 4,
    }
}

/// Items one employee is able to hand over to the storage per game hour.
const DELIVERY_PER_WORKER: i64 = 8;

/// Multiplier granted by the development level of an enterprise.
fn development_multiplier(level: u32) -> f64 {
    1.0 + 0.25 * level.saturating_sub(1) as f64
}

/// Game hours one planning step represents.
const HOURS_PER_STEP: f64 = 1.0;

/// Priority of a delivery that carries goods to a construction site.
const DELIVERY_PRIORITY: i32 = 5;

/// Runs one planning step of the subsystem.
pub fn step(state: &mut EngineState, ctx: &mut StepContext) -> Vec<EngineEvent> {
    let mut events = Vec::new();
    let enterprise_ids: Vec<EnterpriseId> = state.enterprises.keys().cloned().collect();
    for enterprise_id in enterprise_ids {
        events.extend(plan_production(state, ctx, &enterprise_id));
        events.extend(plan_deliveries(state, ctx, &enterprise_id));
        events.extend(plan_development(state, ctx, &enterprise_id));
    }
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

/// Employees of the enterprise that are present and working.
fn working_workers(state: &EngineState, enterprise: &Enterprise) -> usize {
    enterprise
        .workers
        .iter()
        .filter(|id| {
            state
                .npcs
                .get(*id)
                .map(|npc| npc.is_alive() && matches!(npc.status, NpcStatus::Working))
                .unwrap_or(false)
        })
        .count()
}

/// Computes the production of the enterprise for the elapsed game hours.
fn plan_production(state: &mut EngineState, ctx: &StepContext, enterprise_id: &EnterpriseId) -> Vec<EngineEvent> {
    let Some(enterprise) = state.enterprises.get(enterprise_id) else { return Vec::new() };
    if !enterprise.operational {
        return Vec::new();
    }
    let workers = working_workers(state, enterprise);
    if workers == 0 {
        return Vec::new();
    }
    let storage_id = enterprise.raw_storage.clone();
    let Some(storage) = warehouse_of(state, &storage_id) else { return Vec::new() };
    let mut capacity = storage.free_capacity();
    if capacity <= 0 {
        return Vec::new();
    }
    let per_hour = (output_per_worker(&enterprise.kind) as f64
        * workers as f64
        * development_multiplier(enterprise.development.level)
        * HOURS_PER_STEP) as i64;
    let deliverable = per_hour.min(workers as i64 * DELIVERY_PER_WORKER);
    let mut produced: Vec<(usize, String, i64)> = Vec::new();
    let mut total = 0i64;
    for (index, order) in enterprise.production.orders.iter().enumerate() {
        if !order.active {
            continue;
        }
        let remaining = order.quantity - order.produced;
        if remaining <= 0 {
            continue;
        }
        let amount = deliverable.min(remaining).min(capacity);
        if amount <= 0 {
            continue;
        }
        capacity -= amount;
        total += amount;
        produced.push((index, order.resource.clone(), amount));
    }
    if total <= 0 {
        return Vec::new();
    }
    // The goods land in the raw storage of the enterprise.
    if let Some(storage) = warehouse_mut(state, &storage_id) {
        for (_, resource, amount) in &produced {
            storage.contents.add_amount(resource.clone(), *amount);
        }
    }
    if let Some(enterprise) = state.enterprises.get_mut(enterprise_id) {
        for (index, _, amount) in &produced {
            if let Some(order) = enterprise.production.orders.get_mut(*index) {
                order.produced += amount;
            }
        }
        enterprise.production.completed_total += total as u64;
        enterprise.production.last_output =
            ResourceVec::from_pairs(produced.iter().map(|(_, resource, amount)| (resource.clone(), *amount)));
    }
    let detail = produced
        .iter()
        .map(|(_, resource, amount)| format!("{}={}", resource, amount))
        .collect::<Vec<_>>()
        .join(", ");
    vec![EngineEvent::new(ctx.tick, "enterprise_production", enterprise_id.as_str(), detail)
        .with_amount(total)]
}

/// Plans the delivery of the goods a construction site of the enterprise waits for.
fn plan_deliveries(state: &mut EngineState, ctx: &mut StepContext, enterprise_id: &EnterpriseId) -> Vec<EngineEvent> {
    let site_ids: Vec<String> = state
        .constructions
        .iter()
        .filter(|(_, site)| !site.complete && site.enterprise.as_ref() == Some(enterprise_id))
        .map(|(id, _)| id.clone())
        .collect();
    let mut events = Vec::new();
    for site_id in site_ids {
        let Some(site) = state.constructions.get(&site_id) else { continue };
        let missing = site.missing();
        if missing.is_empty() {
            continue;
        }
        let Some(enterprise) = state.enterprises.get(enterprise_id) else { break };
        let source_id = enterprise.raw_storage.clone();
        let settlement_id = enterprise.settlement.clone();
        let Some(source) = warehouse_of(state, &source_id) else { continue };
        let available = take_available(&missing, &source.contents);
        if available.is_empty() {
            continue;
        }
        let destination_id = site_storage(state, site, &source_id);
        let movable = if destination_id == source_id {
            available
        } else {
            match warehouse_of(state, &destination_id) {
                Some(destination) => limited(&available, destination.free_capacity()),
                None => available,
            }
        };
        if movable.is_empty() {
            continue;
        }
        let Some(carrier) = pick_carrier(state, enterprise, settlement_id.as_ref()) else { continue };
        // The route is never dispatched twice: the goods of a delivery that is
        // still on its way stay in the source storage.
        let route = delivery_route(carrier.as_str(), source_id.as_str(), destination_id.as_str());
        if state.logistics.transit.contains_key(&route) {
            continue;
        }
        ctx.push_plan(Plan::DeliverGoods(DeliverGoodsPlan {
            npc_id: carrier.as_str().to_string(),
            from_storage: source_id.as_str().to_string(),
            to_storage: destination_id.as_str().to_string(),
            resources: movable.clone(),
            priority: DELIVERY_PRIORITY,
        }));
        // The goods leave the storage only when the carrier really hands them
        // over: until then the model keeps them in the source.
        let transit = Transit {
            plan_id: String::new(),
            route: route.clone(),
            carrier: carrier.as_str().to_string(),
            from: source_id.as_str().to_string(),
            to: destination_id.as_str().to_string(),
            resources: movable.clone(),
            site_id: Some(site_id.clone()),
            opened_tick: ctx.tick,
        };
        state.logistics.transit.insert(route, transit);
        events.push(
            EngineEvent::new(
                ctx.tick,
                "enterprise_delivery",
                enterprise_id.as_str(),
                format!("site={} items={}", site_id, movable.total()),
            )
            .with_amount(movable.total()),
        );
    }
    events
}

/// Plans one development step of the enterprise.
fn plan_development(state: &mut EngineState, ctx: &mut StepContext, enterprise_id: &EnterpriseId) -> Vec<EngineEvent> {
    let Some(enterprise) = state.enterprises.get(enterprise_id) else { return Vec::new() };
    let Some(settlement_id) = enterprise.settlement.clone() else { return Vec::new() };
    let Some(settlement) = state.settlements.get(&settlement_id) else { return Vec::new() };
    let cost = enterprise.development.next_level_cost();
    let feature = if enterprise.kind == "mine" && enterprise.development.can_level_up(settlement.kind.max_mine_levels()) {
        "additional_levels"
    } else if enterprise.development.workplaces_unlocked < settlement.kind.max_workplaces() {
        "new_workplace"
    } else {
        return Vec::new();
    };
    // The cash desk has to cover the cost of the development.
    if enterprise.cash_desk < cost {
        return Vec::new();
    }
    let description = if feature == "additional_levels" {
        format!("Unlocks one more floor of {}", enterprise.name)
    } else {
        format!("Unlocks one more workplace of {}", enterprise.name)
    };
    ctx.push_plan(Plan::Development(DevelopmentPlan {
        enterprise_id: enterprise_id.as_str().to_string(),
        settlement_id: Some(settlement_id.as_str().to_string()),
        feature: feature.to_string(),
        cost,
        description: description.clone(),
    }));
    // The development is applied to the model so that the counters stay consistent.
    let workplace_id = if feature == "new_workplace" {
        Some(WorkplaceId::external(state.next_id("wp")))
    } else {
        None
    };
    if let Some(enterprise) = state.enterprises.get_mut(enterprise_id) {
        enterprise.development.features.insert(feature.to_string());
        if feature == "additional_levels" {
            enterprise.development.level += 1;
            enterprise.development.levels_unlocked += 1;
        } else {
            enterprise.development.workplaces_unlocked += 1;
            if let Some(id) = workplace_id {
                let kind = enterprise.kind.clone();
                enterprise.workplaces.insert(
                    id.clone(),
                    Workplace {
                        id,
                        kind,
                        building: None,
                        assigned: None,
                        slots: 1,
                        location: None,
                        unlocked: true,
                    },
                );
            }
        }
        // The workplaces observed in the world are adopted by the model.
        let observed = enterprise.workplaces.values().filter(|workplace| workplace.unlocked).count() as u32;
        if observed > enterprise.development.workplaces_unlocked {
            enterprise.development.workplaces_unlocked = observed;
        }
    }
    vec![EngineEvent::new(ctx.tick, "enterprise_development", enterprise_id.as_str(), description)
        .with_amount(cost.copper())]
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

/// Resident that carries the goods: a worker of the enterprise or a hauler of
/// the settlement.
fn pick_carrier(
    state: &EngineState,
    enterprise: &Enterprise,
    settlement: Option<&SettlementId>,
) -> Option<NpcId> {
    for id in &enterprise.workers {
        let working = state
            .npcs
            .get(id)
            .map(|npc| npc.is_alive() && matches!(npc.status, NpcStatus::Working))
            .unwrap_or(false);
        if working {
            return Some(id.clone());
        }
    }
    for id in &enterprise.workers {
        if state.npcs.get(id).map(|npc| npc.is_alive()).unwrap_or(false) {
            return Some(id.clone());
        }
    }
    if let Some(settlement_id) = settlement {
        if let Some(settlement) = state.settlements.get(settlement_id) {
            for id in &settlement.residents {
                let hauler = state
                    .npcs
                    .get(id)
                    .map(|npc| {
                        npc.is_alive()
                            && ProfessionKind::from_id(npc.profession.as_deref().unwrap_or("")) == ProfessionKind::Hauler
                    })
                    .unwrap_or(false);
                if hauler {
                    return Some(id.clone());
                }
            }
            for id in &settlement.residents {
                if state.npcs.get(id).map(|npc| npc.is_alive()).unwrap_or(false) {
                    return Some(id.clone());
                }
            }
        }
    }
    None
}

#[cfg(test)]
mod tests {
    use std::collections::BTreeSet;

    use super::*;
    use crate::domain::economy::ProductionOrder;
    use crate::domain::npc::Npc;
    use crate::domain::world::{Settlement, SettlementKind};
    use crate::ids::Location;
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

    fn storage(id: &str, contents: ResourceVec, capacity: i64) -> Warehouse {
        Warehouse {
            id: WarehouseId::external(id),
            owner_kind: "enterprise".to_string(),
            owner_id: "ent-1".to_string(),
            contents,
            capacity,
            sealed: false,
        }
    }

    fn worker(id: &str, enterprise: &str, settlement: &str) -> Npc {
        let mut npc = Npc::new(NpcId::external(id), id);
        npc.enterprise = Some(EnterpriseId::external(enterprise));
        npc.settlement = Some(SettlementId::external(settlement));
        npc.profession = Some("miner".to_string());
        npc.status = NpcStatus::Working;
        npc.location = Some(Location { dimension: "minecraft:overworld".to_string(), x: 8.0, y: 64.0, z: 8.0 });
        npc
    }

    fn mine(storage_id: &str, cash: Money) -> Enterprise {
        let mut enterprise = Enterprise::new(EnterpriseId::external("ent-1"), "Iron mine", "mine");
        enterprise.settlement = Some(SettlementId::external("set-1"));
        enterprise.raw_storage = WarehouseId::external(storage_id);
        enterprise.cash_desk = cash;
        enterprise.workers.push(NpcId::external("npc-1"));
        enterprise.production.orders.push(ProductionOrder {
            id: "order-1".to_string(),
            resource: "minecraft:iron_ore".to_string(),
            quantity: 1_000,
            produced: 0,
            assigned: None,
            required_tool: "minecraft:iron_pickaxe".to_string(),
            active: true,
        });
        enterprise
    }

    fn settlement(kind: SettlementKind) -> Settlement {
        let mut settlement = Settlement::new(SettlementId::external("set-1"), "Mills", kind);
        settlement.residents.push(NpcId::external("npc-1"));
        settlement
    }

    fn construction_site(enterprise: &str, required: ResourceVec) -> ConstructionSite {
        ConstructionSite {
            id: "site-1".to_string(),
            settlement: Some(SettlementId::external("set-1")),
            blueprint: "minecraft:stone_bricks".to_string(),
            enterprise: Some(EnterpriseId::external(enterprise)),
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
    fn production_never_exceeds_the_storage_capacity() {
        let mut state = EngineState::default();
        state.settlements.insert(SettlementId::external("set-1"), settlement(SettlementKind::Village));
        state.npcs.insert(NpcId::external("npc-1"), worker("npc-1", "ent-1", "set-1"));
        state.enterprises.insert(EnterpriseId::external("ent-1"), mine("wh-raw", Money::ZERO));
        state.warehouses.insert(
            WarehouseId::external("wh-raw"),
            storage("wh-raw", ResourceVec::new(), 10),
        );

        let mut ctx = context(1);
        let events = step(&mut state, &mut ctx);

        let warehouse = state.warehouses.get(&WarehouseId::external("wh-raw")).expect("storage");
        assert!(warehouse.contents.total() <= 10, "the storage must not overflow");
        assert_eq!(warehouse.contents.total(), 8);
        let enterprise = state.enterprises.get(&EnterpriseId::external("ent-1")).expect("enterprise");
        assert_eq!(enterprise.production.orders[0].produced, 8);
        assert!(events.iter().any(|event| event.kind == "enterprise_production"));
    }

    #[test]
    fn a_delivery_plan_is_created_only_when_the_goods_exist() {
        let mut state = EngineState::default();
        state.settlements.insert(SettlementId::external("set-1"), settlement(SettlementKind::Village));
        state.npcs.insert(NpcId::external("npc-1"), worker("npc-1", "ent-1", "set-1"));
        state.enterprises.insert(EnterpriseId::external("ent-1"), mine("wh-raw", Money::ZERO));
        state.warehouses.insert(
            WarehouseId::external("wh-raw"),
            storage("wh-raw", ResourceVec::single("minecraft:stone", 10), 100),
        );
        state.constructions.insert(
            "site-1".to_string(),
            construction_site("ent-1", ResourceVec::single("minecraft:stone", 20)),
        );

        let mut ctx = context(1);
        step(&mut state, &mut ctx);

        let plans = deliveries(&ctx);
        assert_eq!(plans.len(), 1);
        assert_eq!(plans[0].resources.get("minecraft:stone"), 10);
        assert_eq!(plans[0].from_storage, "wh-raw");
        assert_eq!(plans[0].npc_id, "npc-1");
        // The goods stay in the storage until the carrier hands them over.
        let warehouse = state.warehouses.get(&WarehouseId::external("wh-raw")).expect("storage");
        assert_eq!(warehouse.contents.get("minecraft:stone"), 10);
        assert_eq!(state.logistics.transit.len(), 1, "the route waits for the handover");
        let site = state.constructions.get("site-1").expect("site");
        assert_eq!(site.delivered.get("minecraft:stone"), 0);

        // The same route is never planned a second time.
        let mut again = context(2);
        step(&mut state, &mut again);
        assert!(deliveries(&again).is_empty(), "the route is not dispatched twice");

        // Without the goods no delivery is planned.
        let mut empty = EngineState::default();
        empty.settlements.insert(SettlementId::external("set-1"), settlement(SettlementKind::Village));
        empty.npcs.insert(NpcId::external("npc-1"), worker("npc-1", "ent-1", "set-1"));
        empty.enterprises.insert(EnterpriseId::external("ent-1"), mine("wh-raw", Money::ZERO));
        empty.warehouses.insert(
            WarehouseId::external("wh-raw"),
            storage("wh-raw", ResourceVec::new(), 100),
        );
        empty.constructions.insert(
            "site-1".to_string(),
            construction_site("ent-1", ResourceVec::single("minecraft:stone", 20)),
        );
        let mut ctx = context(1);
        step(&mut empty, &mut ctx);
        assert!(deliveries(&ctx).is_empty(), "goods that do not exist are never carried");
    }

    #[test]
    fn a_development_plan_is_only_created_when_the_enterprise_can_pay() {
        let mut poor = EngineState::default();
        poor.settlements.insert(SettlementId::external("set-1"), settlement(SettlementKind::Village));
        poor.npcs.insert(NpcId::external("npc-1"), worker("npc-1", "ent-1", "set-1"));
        poor.enterprises.insert(EnterpriseId::external("ent-1"), mine("wh-raw", Money::ZERO));
        let mut ctx = context(1);
        step(&mut poor, &mut ctx);
        assert!(developments(&ctx).is_empty(), "an enterprise that cannot pay develops nothing");
        let enterprise = poor.enterprises.get(&EnterpriseId::external("ent-1")).expect("enterprise");
        assert_eq!(enterprise.development.level, 1);

        let mut rich = EngineState::default();
        rich.settlements.insert(SettlementId::external("set-1"), settlement(SettlementKind::Village));
        rich.npcs.insert(NpcId::external("npc-1"), worker("npc-1", "ent-1", "set-1"));
        rich.enterprises.insert(EnterpriseId::external("ent-1"), mine("wh-raw", Money::from_copper(10_000)));
        let mut ctx = context(1);
        let events = step(&mut rich, &mut ctx);
        let plans = developments(&ctx);
        assert_eq!(plans.len(), 1);
        assert_eq!(plans[0].feature, "additional_levels");
        assert_eq!(plans[0].settlement_id.as_deref(), Some("set-1"));
        assert!(events.iter().any(|event| event.kind == "enterprise_development"));
        let enterprise = rich.enterprises.get(&EnterpriseId::external("ent-1")).expect("enterprise");
        assert_eq!(enterprise.development.level, 2);
        assert!(enterprise.development.features.contains("additional_levels"));
    }
}
