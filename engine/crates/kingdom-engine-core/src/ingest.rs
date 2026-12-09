//! Ingestion of the observations reported by the Java mod.
//!
//! This module is the only place where the model of the engine is updated
//! with facts. Everything the subsystems know about the physical world comes
//! from here, which keeps the "Minecraft is the source of truth" rule.

use sha2::{Digest, Sha256};

use crate::domain::economy::Warehouse;
use crate::domain::npc::{Gender, Npc, NpcStatus};
use crate::domain::world::{Building, ConstructionSite, Plot, PlotStatus, Settlement, StorageBinding};
use crate::ids::{EnterpriseId, Location, NationId, NpcId, SettlementId};
use crate::money::Money;
use crate::observations::{
    Observation, ResourceAmount, StockObservation,
};
use crate::state::EngineState;

/// Stable fingerprint of an observation, used for deduplication and as the
/// physical proof of a money movement.
pub fn fingerprint(observation: &Observation) -> String {
    let payload = serde_json::to_string(observation).unwrap_or_default();
    let mut hasher = Sha256::new();
    hasher.update(payload.as_bytes());
    format!("{:x}", hasher.finalize())[..32].to_string()
}

/// Applies a single observation to the state.
pub fn apply_observation(state: &mut EngineState, observation: &Observation) -> Result<String, String> {
    match observation {
        Observation::Npc(observed) => {
            let id = NpcId::external(observed.npc_id.clone());
            // The clock of the world is read before the state is borrowed.
            let clock = state.game_clock();
            let entry = state.npcs.entry(id.clone()).or_insert_with(|| Npc::new(id.clone(), observed.name.clone()));
            entry.name = observed.name.clone();
            entry.gender = match observed.gender.to_ascii_lowercase().as_str() {
                "female" | "ж" | "женщина" => Gender::Female,
                _ => Gender::Male,
            };
            entry.age_years = observed.age_years;
            entry.household = observed.household_id.clone().map(|value| crate::ids::HouseholdId::external(value));
            entry.profession = observed.profession.clone();
            entry.enterprise = observed.enterprise_id.clone().map(EnterpriseId::external);
            entry.workplace = observed.workplace_id.clone().map(crate::ids::WorkplaceId::external);
            entry.settlement = observed.settlement_id.clone().map(SettlementId::external);
            entry.status = parse_status(&observed.state);
            entry.health = observed.health;
            entry.needs.hunger = observed.hunger;
            entry.needs.rest = observed.rest;
            entry.needs.social = observed.social;
            entry.needs.safety = observed.safety;
            entry.location = observed.location.clone();
            entry.carried = observed.carried.clone();
            if observed.wage_per_day > 0 {
                entry.wage_per_day = Money::from_copper(observed.wage_per_day);
            }
            // The observed work ticks are the base of the wage: the engine pays
            // only for the work that really happened.
            entry.worked_ticks = observed.worked_ticks;
            entry.wage_managed_by_mod = observed.wage_managed_by_mod;
            entry.last_seen_tick = state.engine_tick;
            // A resident with a contract belongs to the enterprise of the
            // observation: the enterprise is created on the way, so that the
            // economy subsystem can pay the wage of its workers.
            if let Some(enterprise_id) = &observed.enterprise_id {
                let id = EnterpriseId::external(enterprise_id.clone());
                let enterprise = state.enterprises.entry(id.clone()).or_insert_with(|| {
                    let mut created =
                        crate::domain::economy::Enterprise::new(id.clone(), enterprise_id.clone(), "enterprise");
                    // The enterprise starts to accrue from the current game hour:
                    // no retroactive wage for the hours before the first report.
                    created.last_wage_tick = clock;
                    created
                });
                if !enterprise.workers.contains(&entry.id) {
                    enterprise.workers.push(entry.id.clone());
                }
            }
            if let Some(household_id) = &entry.household {
                let household = state
                    .households
                    .entry(household_id.clone())
                    .or_insert_with(|| crate::domain::npc::Household {
                        id: household_id.clone(),
                        name: format!("Дом {}", household_id),
                        settlement: None,
                        nation: None,
                        members: Vec::new(),
                        food: Default::default(),
                        income: Money::ZERO,
                        wealth: Money::ZERO,
                        birth_cooldown: 0,
                    });
                if !household.members.contains(&entry.id) {
                    household.members.push(entry.id.clone());
                }
            }
            if let Some(settlement_id) = &entry.settlement {
                let settlement = state
                    .settlements
                    .entry(settlement_id.clone())
                    .or_insert_with(|| Settlement::new(settlement_id.clone(), "Поселение", Default::default()));
                if !settlement.residents.contains(&entry.id) {
                    settlement.residents.push(entry.id.clone());
                }
            }
            Ok(id.as_str().to_string())
        }
        Observation::Stock(observed) => {
            apply_stock(state, observed);
            Ok(observed.stock_id.clone())
        }
        Observation::Money(observed) => {
            let account = observed.account_id.clone();
            let proof = fingerprint(observation);
            state.ledger.reconcile(state.engine_tick, &account, observed.amount, &proof);
            state.ledger.set_sealed(&account, observed.sealed);
            if observed.owner_kind == "settlement" {
                if let Some(settlement) = state.settlements.get_mut(&SettlementId::external(observed.owner_id.clone())) {
                    settlement.treasury = observed.amount;
                }
            }
            if observed.owner_kind == "nation" {
                if let Some(nation) = state.nations.get_mut(&NationId::external(observed.owner_id.clone())) {
                    nation.treasury = observed.amount;
                }
            }
            if observed.owner_kind == "enterprise" {
                // The cash desk of the enterprise is the same money as the
                // ledger account: the observation keeps both in sync.
                let id = EnterpriseId::external(observed.owner_id.clone());
                let clock = state.game_clock();
                let enterprise = state.enterprises.entry(id.clone()).or_insert_with(|| {
                    let mut created =
                        crate::domain::economy::Enterprise::new(id.clone(), observed.owner_id.clone(), "enterprise");
                    created.last_wage_tick = clock;
                    created
                });
                enterprise.cash_desk = observed.amount;
            }
            Ok(account)
        }
        Observation::Building(observed) => {
            let id = crate::ids::BuildingId::external(observed.building_id.clone());
            state.buildings.insert(
                id.clone(),
                Building {
                    id: id.clone(),
                    kind: observed.kind.clone(),
                    settlement: observed.settlement_id.clone().map(SettlementId::external),
                    enterprise: observed.enterprise_id.clone().map(EnterpriseId::external),
                    location: observed.location.clone(),
                    level: observed.level,
                    operational: observed.operational,
                    bound_storage: observed.bound_storage.iter().map(crate::ids::WarehouseId::external).collect(),
                    bound_workplaces: observed
                        .bound_workplace
                        .iter()
                        .map(crate::ids::WorkplaceId::external)
                        .collect(),
                },
            );
            Ok(id.as_str().to_string())
        }
        Observation::Plot(observed) => {
            let settlement_id = SettlementId::external(observed.settlement_id.clone());
            let settlement = state
                .settlements
                .entry(settlement_id.clone())
                .or_insert_with(|| Settlement::new(settlement_id.clone(), "Поселение", Default::default()));
            let plot = Plot {
                id: observed.plot_id.clone(),
                settlement: settlement_id,
                chunk_x: observed.chunk_x,
                chunk_z: observed.chunk_z,
                dimension: observed.dimension.clone(),
                area: observed.area,
                price: observed.price,
                owner_id: observed.owner_id.clone(),
                lease_holder_id: observed.lease_holder_id.clone(),
                lease_expires_tick: observed.lease_expires_tick,
                status: PlotStatus::from_id(&observed.status),
                sign_binding_id: observed.sign_binding_id.clone(),
                lease_price: observed.price,
            };
            let id = plot.id.clone();
            settlement.plots.insert(id.clone(), plot);
            Ok(id)
        }
        Observation::WorkProgress(observed) => {
            if let Some(npc) = state.npcs.get_mut(&NpcId::external(observed.npc_id.clone())) {
                npc.status = if observed.blocked {
                    NpcStatus::Idle
                } else {
                    NpcStatus::Working
                };
                npc.current_task = observed.task_id.clone().map(crate::ids::TaskId::external);
            }
            Ok(observed.npc_id.clone())
        }
        Observation::Settlement(observed) => {
            let id = SettlementId::external(observed.settlement_id.clone());
            let settlement = state
                .settlements
                .entry(id.clone())
                .or_insert_with(|| Settlement::new(id.clone(), observed.name.clone(), Default::default()));
            settlement.name = observed.name.clone();
            settlement.kind = crate::domain::world::SettlementKind::from_id(&observed.kind);
            settlement.nation = observed.nation_id.clone().map(NationId::external);
            settlement.founder = observed.founder_id.clone().map(NpcId::external);
            settlement.mayor = observed.mayor_id.clone().map(NpcId::external);
            settlement.territory_chunks = observed.plot_count;
            if let (Some(nation_id), Some(name)) = (&observed.nation_id, &observed.state_name) {
                use crate::domain::world::{NationState, Relation, RelationKind};
                let nid = NationId::external(nation_id.clone());
                let capital_account = format!("settlement:{}:treasury", id.as_str());
                let balance = state.ledger.balance_of(&capital_account);
                let legacy = format!("nation:{}:treasury", nation_id);
                if !state.ledger.balance_of(&legacy).is_zero() {
                    state.ledger.reconcile(state.engine_tick, &legacy, Money::ZERO, &fingerprint(observation));
                }
                state.ledger.set_sealed(&legacy, true);
                let tick = state.engine_tick;
                let nation = state.nations.entry(nid.clone()).or_insert_with(|| NationState::new(nid, name.clone()));
                nation.name = name.clone();
                nation.capital = Some(id.clone());
                nation.world_authority = true;
                nation.treasury = balance;
                nation.tax_rate = observed.state_tax_per_mille.min(1000) as f64 / 1000.0;
                nation.diplomacy = observed.state_relations.iter().filter_map(|(other, value)| {
                    let kind = match value.as_str() {
                        "NEUTRAL" => RelationKind::Neutral, "TRADE" => RelationKind::Trade,
                        "ALLY" => RelationKind::Alliance, "WAR" => RelationKind::War,
                        "ARMISTICE" => RelationKind::Armistice, "VASSAL" => RelationKind::Vassal,
                        _ => return None,
                    };
                    Some((NationId::external(other.clone()), Relation { kind, since_tick: tick, trust: 0.0 }))
                }).collect();
            }
            Ok(id.as_str().to_string())
        }
        Observation::Construction(observed) => {
            let site = state.constructions.entry(observed.site_id.clone()).or_insert(ConstructionSite {
                id: observed.site_id.clone(),
                settlement: observed.settlement_id.clone().map(SettlementId::external),
                blueprint: observed.blueprint.clone(),
                enterprise: None,
                enterprise_name: None,
                required: Default::default(),
                delivered: Default::default(),
                complete: observed.complete,
            });
            site.complete = observed.complete;
            Ok(observed.site_id.clone())
        }
        Observation::StorageBinding(observed) => {
            state.storage_bindings.insert(
                observed.binding_id.clone(),
                StorageBinding {
                    id: observed.binding_id.clone(),
                    enterprise: observed.enterprise_id.clone().map(EnterpriseId::external),
                    storage_kind: observed.storage_kind.clone(),
                    storage_id: observed.storage_id.clone(),
                    npc: observed.npc_id.clone().map(NpcId::external),
                    active: observed.active,
                },
            );
            Ok(observed.binding_id.clone())
        }
        Observation::Trade(observed) => {
            let proof = fingerprint(observation);
            if observed.completed {
                // The physical trade already happened: the engine only books it.
                let buyer = format!("{}:{}", observed.buyer_kind, observed.buyer_id);
                let seller = format!("{}:{}", observed.seller_kind, observed.seller_id);
                if observed.money.copper() > 0 {
                    let _ = state.ledger.transfer(state.engine_tick, &seller, &buyer, observed.money, &proof);
                }
                for (resource, amount) in observed.goods.iter() {
                    *state.market.demand.entry(resource.clone()).or_insert(0) += amount;
                    *state.market.supply.entry(resource.clone()).or_insert(0) += amount;
                }
            }
            Ok(observed.trade_id.clone())
        }
        Observation::Enterprise(observed) => {
            let id = EnterpriseId::external(observed.enterprise_id.clone());
            let clock = state.game_clock();
            let enterprise = state.enterprises.entry(id.clone()).or_insert_with(|| {
                let mut created = crate::domain::economy::Enterprise::new(
                    id.clone(),
                    observed.name.clone(),
                    observed.kind.clone(),
                );
                created.last_wage_tick = clock;
                created
            });
            enterprise.name = observed.name.clone();
            enterprise.kind = observed.kind.clone();
            enterprise.settlement = observed.settlement_id.clone().map(SettlementId::external);
            enterprise.operational = observed.operational;
            if let Some(raw) = observed.workplace_id.as_ref() {
                let workplace_id = crate::ids::WorkplaceId::external(raw.clone());
                let workplace = enterprise.workplaces.entry(workplace_id.clone()).or_insert_with(|| {
                    crate::domain::economy::Workplace {
                        id: workplace_id.clone(),
                        kind: observed.kind.clone(),
                        building: None,
                        assigned: None,
                        slots: 1,
                        location: observed.workplace_location.clone(),
                        unlocked: true,
                    }
                });
                workplace.kind = observed.kind.clone();
                workplace.location = observed.workplace_location.clone();
                workplace.unlocked = true;
            }
            // The residents that work here keep the workplace busy.
            let residents: Vec<(NpcId, Option<crate::ids::WorkplaceId>)> = enterprise
                .workers
                .iter()
                .filter_map(|worker| {
                    state.npcs.get(worker).map(|npc| (worker.clone(), npc.workplace.clone()))
                })
                .collect();
            for (workplace_id, workplace) in enterprise.workplaces.iter_mut() {
                workplace.assigned = residents
                    .iter()
                    .find(|(_, place)| place.as_ref() == Some(workplace_id))
                    .map(|(worker, _)| worker.clone());
            }
            Ok(id.as_str().to_string())
        }
    }
}

fn apply_stock(state: &mut EngineState, observed: &StockObservation) {
    let id = crate::ids::WarehouseId::external(observed.stock_id.clone());
    // The clock of the world is read before the state is borrowed.
    let clock = state.game_clock();
    let warehouse = state.warehouses.entry(id.clone()).or_insert_with(|| Warehouse {
        id: id.clone(),
        owner_kind: observed.owner_kind.clone(),
        owner_id: observed.owner_id.clone(),
        contents: Default::default(),
        capacity: observed.capacity,
        sealed: observed.sealed,
    });
    warehouse.contents = observed.contents.clone();
    warehouse.capacity = observed.capacity;
    warehouse.sealed = observed.sealed;
    state.logistics.warehouses.insert(id, warehouse.clone());
    if observed.owner_kind == "enterprise" {
        // The enterprise of the storage may not be known yet: it is created
        // here, so that the raw storage of a mine is known to the economy.
        let enterprise_id = EnterpriseId::external(observed.owner_id.clone());
        let enterprise = state.enterprises.entry(enterprise_id.clone()).or_insert_with(|| {
            let mut created =
                crate::domain::economy::Enterprise::new(enterprise_id.clone(), observed.owner_id.clone(), "enterprise");
            created.last_wage_tick = clock;
            created
        });
        enterprise.raw_storage = warehouse.id.clone();
    }
}

fn parse_status(value: &str) -> NpcStatus {
    match value.to_ascii_lowercase().as_str() {
        "working" | "work" | "работает" => NpcStatus::Working,
        "sleeping" | "sleep" | "спит" => NpcStatus::Sleeping,
        "travelling" | "travel" | "идёт" => NpcStatus::Travelling,
        "sick" | "болен" => NpcStatus::Sick,
        "dead" | "мёртв" => NpcStatus::Dead,
        _ => NpcStatus::Idle,
    }
}

/// Converts the resource amounts of an observation into a resource vector.
pub fn resource_vector(amounts: &[ResourceAmount]) -> crate::resources::ResourceVec {
    let mut vector = crate::resources::ResourceVec::new();
    for amount in amounts {
        vector.add_amount(amount.resource.clone(), amount.amount);
    }
    vector
}

/// Convenience helper used by the Java bridge tests.
pub fn location_of(chunk_x: i32, chunk_z: i32) -> Location {
    Location {
        dimension: "minecraft:overworld".to_string(),
        x: chunk_x as f64 * 16.0 + 8.0,
        y: 64.0,
        z: chunk_z as f64 * 16.0 + 8.0,
    }
}

#[allow(dead_code)]
fn _unused_location(location: Location) -> Location {
    location
}
