//! gRPC protocol of the Kingdom Engine.
//!
//! The crate generates the protobuf code and converts it to and from the
//! domain model of `kingdom-engine-core`.

pub mod v1 {
    #![allow(clippy::all)]
    tonic::include_proto!("kingdom.v1");
}

use std::collections::BTreeSet;

use kingdom_engine_core::domain::economy::Warehouse;
use kingdom_engine_core::domain::npc::{Gender, Npc, NpcStatus};
use kingdom_engine_core::domain::world::{Building, Plot, PlotStatus, Settlement};
use kingdom_engine_core::ids::{ChunkKey, EnterpriseId, Location, NationId, NpcId, SettlementId};
use kingdom_engine_core::money::Money;
use kingdom_engine_core::observations::{
    BuildingObservation, ConstructionObservation, EnterpriseObservation, MoneyObservation, NpcObservation,
    Observation, PlotObservation, ResourceAmount, SettlementObservation, StockObservation,
    StorageBindingObservation, TradeObservation, WorkProgressObservation,
};
use kingdom_engine_core::plans::{
    AssignWorkPlan, BankAction, BankPlan, CollectTaxPlan, ConstructionPlan, DeliverGoodsPlan, DevelopmentPlan,
    LogisticsPlan, PayWagePlan, Plan, PlanEnvelope, PlanKind, TradePlan,
};
use kingdom_engine_core::resources::ResourceVec;
use kingdom_engine_core::state::EngineState;

use crate::v1 as pb;

// ---------------------------------------------------------------------------
// Helpers
// ---------------------------------------------------------------------------

fn resource_vector(amounts: &[pb::ResourceAmount]) -> ResourceVec {
    let mut vector = ResourceVec::new();
    for amount in amounts {
        vector.add_amount(amount.resource.clone(), amount.amount);
    }
    vector
}

fn resource_amounts(vector: &ResourceVec) -> Vec<pb::ResourceAmount> {
    vector
        .iter()
        .map(|(resource, amount)| pb::ResourceAmount { resource: resource.clone(), amount: *amount })
        .collect()
}

fn location_to_proto(location: &Option<Location>) -> Option<pb::Location> {
    location.as_ref().map(|value| pb::Location {
        dimension: value.dimension.clone(),
        x: value.x,
        y: value.y,
        z: value.z,
        chunk_key: value.chunk().to_string(),
    })
}

fn location_from_proto(location: &Option<pb::Location>) -> Option<Location> {
    location.as_ref().map(|value| Location {
        dimension: value.dimension.clone(),
        x: value.x,
        y: value.y,
        z: value.z,
    })
}

// ---------------------------------------------------------------------------
// Observations
// ---------------------------------------------------------------------------

/// Converts an observation of the protocol into the domain model.
pub fn observation_from_proto(observation: &pb::Observation) -> Option<Observation> {
    let body = observation.body.as_ref()?;
    Some(match body {
        pb::observation::Body::Npc(npc) => Observation::Npc(NpcObservation {
            npc_id: npc.npc_id.clone(),
            name: npc.name.clone(),
            gender: npc.gender.clone(),
            age_years: npc.age_years.max(0) as u32,
            household_id: non_empty(npc.household_id.clone()),
            profession: non_empty(npc.profession.clone()),
            enterprise_id: non_empty(npc.enterprise_id.clone()),
            workplace_id: non_empty(npc.workplace_id.clone()),
            settlement_id: non_empty(npc.settlement_id.clone()),
            state: npc.state.clone(),
            health: npc.health as f32,
            hunger: npc.hunger as f32,
            rest: npc.rest as f32,
            social: npc.social as f32,
            safety: npc.safety as f32,
            location: location_from_proto(&npc.location),
            carried: resource_vector(&npc.carried),
            wage_per_day: npc.wage_per_day,
            worked_ticks: npc.worked_ticks.max(0) as u64,
            wage_managed_by_mod: npc.wage_managed_by_mod,
        }),
        pb::observation::Body::Stock(stock) => Observation::Stock(StockObservation {
            stock_id: stock.stock_id.clone(),
            owner_kind: stock.owner_kind.clone(),
            owner_id: stock.owner_id.clone(),
            contents: resource_vector(&stock.contents),
            capacity: stock.capacity,
            sealed: stock.sealed,
        }),
        pb::observation::Body::Money(money) => Observation::Money(MoneyObservation {
            account_id: money.account_id.clone(),
            owner_kind: money.owner_kind.clone(),
            owner_id: money.owner_id.clone(),
            amount: Money::from_copper(money.amount),
            sealed: money.sealed,
        }),
        pb::observation::Body::Building(building) => Observation::Building(BuildingObservation {
            building_id: building.building_id.clone(),
            kind: building.kind.clone(),
            settlement_id: non_empty(building.settlement_id.clone()),
            enterprise_id: non_empty(building.enterprise_id.clone()),
            location: location_from_proto(&building.location),
            level: building.level.max(0) as u32,
            operational: building.operational,
            bound_storage: building.bound_storage.clone(),
            bound_workplace: building.bound_workplace.clone(),
        }),
        pb::observation::Body::Plot(plot) => Observation::Plot(PlotObservation {
            plot_id: plot.plot_id.clone(),
            settlement_id: plot.settlement_id.clone(),
            chunk_x: plot.chunk_x,
            chunk_z: plot.chunk_z,
            dimension: plot.dimension.clone(),
            area: plot.area,
            price: Money::from_copper(plot.price),
            owner_id: non_empty(plot.owner_id.clone()),
            lease_holder_id: non_empty(plot.lease_holder_id.clone()),
            lease_expires_tick: plot.lease_expires_tick as u64,
            status: plot.status.clone(),
            sign_binding_id: non_empty(plot.sign_binding_id.clone()),
        }),
        pb::observation::Body::WorkProgress(work) => Observation::WorkProgress(WorkProgressObservation {
            npc_id: work.npc_id.clone(),
            task_id: non_empty(work.task_id.clone()),
            kind: work.kind.clone(),
            progress: work.progress,
            required: work.required,
            target_resource: non_empty(work.target_resource.clone()),
            target_amount: work.target_amount,
            enterprise_id: non_empty(work.enterprise_id.clone()),
            blocked: work.blocked,
            block_reason: non_empty(work.block_reason.clone()),
        }),
        pb::observation::Body::Settlement(settlement) => {
            Observation::Settlement(SettlementObservation {
                settlement_id: settlement.settlement_id.clone(),
                name: settlement.name.clone(),
                kind: settlement.kind.clone(),
                nation_id: non_empty(settlement.nation_id.clone()),
                population: settlement.population.max(0) as u32,
                rank_index: settlement.rank_index.max(0) as u32,
                plot_count: settlement.plot_count.max(0) as u32,
                plot_capacity: settlement.plot_capacity.max(0) as u32,
                founder_id: non_empty(settlement.founder_id.clone()),
                mayor_id: non_empty(settlement.mayor_id.clone()),
                state_name: non_empty(settlement.state_name.clone()),
                state_tax_per_mille: settlement.state_tax_per_mille.clamp(0, 1000) as u32,
                state_relations: settlement.state_relations.clone().into_iter().collect(),
            })
        }
        pb::observation::Body::Construction(construction) => {
            Observation::Construction(ConstructionObservation {
                site_id: construction.site_id.clone(),
                settlement_id: non_empty(construction.settlement_id.clone()),
                blueprint: construction.blueprint.clone(),
                delivered: construction.delivered,
                required: construction.required,
                complete: construction.complete,
            })
        }
        pb::observation::Body::StorageBinding(binding) => {
            Observation::StorageBinding(StorageBindingObservation {
                binding_id: binding.binding_id.clone(),
                enterprise_id: non_empty(binding.enterprise_id.clone()),
                storage_kind: binding.storage_kind.clone(),
                storage_id: binding.storage_id.clone(),
                npc_id: non_empty(binding.npc_id.clone()),
                active: binding.active,
            })
        }
        pb::observation::Body::Trade(trade) => Observation::Trade(TradeObservation {
            trade_id: trade.trade_id.clone(),
            settlement_id: non_empty(trade.settlement_id.clone()),
            enterprise_id: non_empty(trade.enterprise_id.clone()),
            buyer_kind: trade.buyer_kind.clone(),
            buyer_id: trade.buyer_id.clone(),
            seller_kind: trade.seller_kind.clone(),
            seller_id: trade.seller_id.clone(),
            goods: resource_vector(&trade.goods),
            money: Money::from_copper(trade.money),
            completed: trade.completed,
        }),
        pb::observation::Body::Enterprise(enterprise) => Observation::Enterprise(EnterpriseObservation {
            enterprise_id: enterprise.enterprise_id.clone(),
            name: enterprise.name.clone(),
            kind: enterprise.kind.clone(),
            settlement_id: non_empty(enterprise.settlement_id.clone()),
            location: location_from_proto(&enterprise.location),
            workplace_id: non_empty(enterprise.workplace_id.clone()),
            workplace_location: location_from_proto(&enterprise.workplace_location),
            operational: enterprise.operational,
        }),
    })
}

/// Converts a domain observation into the protocol.
pub fn observation_to_proto(observation: &Observation) -> pb::Observation {
    let body = match observation {
        Observation::Npc(npc) => pb::observation::Body::Npc(pb::NpcObservation {
            npc_id: npc.npc_id.clone(),
            name: npc.name.clone(),
            gender: npc.gender.clone(),
            age_years: npc.age_years as i32,
            household_id: npc.household_id.clone().unwrap_or_default(),
            profession: npc.profession.clone().unwrap_or_default(),
            enterprise_id: npc.enterprise_id.clone().unwrap_or_default(),
            workplace_id: npc.workplace_id.clone().unwrap_or_default(),
            settlement_id: npc.settlement_id.clone().unwrap_or_default(),
            state: npc.state.clone(),
            health: npc.health as f64,
            hunger: npc.hunger as f64,
            rest: npc.rest as f64,
            social: npc.social as f64,
            safety: npc.safety as f64,
            location: location_to_proto(&npc.location),
            carried: resource_amounts(&npc.carried),
            wage_per_day: npc.wage_per_day,
            worked_ticks: npc.worked_ticks as i64,
            wage_managed_by_mod: npc.wage_managed_by_mod,
        }),
        Observation::Stock(stock) => pb::observation::Body::Stock(pb::StockObservation {
            stock_id: stock.stock_id.clone(),
            owner_kind: stock.owner_kind.clone(),
            owner_id: stock.owner_id.clone(),
            contents: resource_amounts(&stock.contents),
            capacity: stock.capacity,
            sealed: stock.sealed,
        }),
        Observation::Money(money) => pb::observation::Body::Money(pb::MoneyObservation {
            account_id: money.account_id.clone(),
            owner_kind: money.owner_kind.clone(),
            owner_id: money.owner_id.clone(),
            amount: money.amount.copper(),
            sealed: money.sealed,
            currency: "copper".to_string(),
        }),
        Observation::Building(building) => pb::observation::Body::Building(pb::BuildingObservation {
            building_id: building.building_id.clone(),
            kind: building.kind.clone(),
            settlement_id: building.settlement_id.clone().unwrap_or_default(),
            enterprise_id: building.enterprise_id.clone().unwrap_or_default(),
            location: location_to_proto(&building.location),
            level: building.level as i32,
            operational: building.operational,
            bound_storage: building.bound_storage.clone(),
            bound_workplace: building.bound_workplace.clone(),
        }),
        Observation::Plot(plot) => pb::observation::Body::Plot(pb::PlotObservation {
            plot_id: plot.plot_id.clone(),
            settlement_id: plot.settlement_id.clone(),
            chunk_x: plot.chunk_x,
            chunk_z: plot.chunk_z,
            dimension: plot.dimension.clone(),
            area: plot.area,
            price: plot.price.copper(),
            owner_id: plot.owner_id.clone().unwrap_or_default(),
            lease_holder_id: plot.lease_holder_id.clone().unwrap_or_default(),
            lease_expires_tick: plot.lease_expires_tick as i64,
            status: plot.status.clone(),
            sign_binding_id: plot.sign_binding_id.clone().unwrap_or_default(),
        }),
        Observation::WorkProgress(work) => {
            pb::observation::Body::WorkProgress(pb::WorkProgressObservation {
                npc_id: work.npc_id.clone(),
                task_id: work.task_id.clone().unwrap_or_default(),
                kind: work.kind.clone(),
                progress: work.progress,
                required: work.required,
                target_resource: work.target_resource.clone().unwrap_or_default(),
                target_amount: work.target_amount,
                enterprise_id: work.enterprise_id.clone().unwrap_or_default(),
                blocked: work.blocked,
                block_reason: work.block_reason.clone().unwrap_or_default(),
            })
        }
        Observation::Settlement(settlement) => {
            pb::observation::Body::Settlement(pb::SettlementObservation {
                settlement_id: settlement.settlement_id.clone(),
                name: settlement.name.clone(),
                kind: settlement.kind.clone(),
                nation_id: settlement.nation_id.clone().unwrap_or_default(),
                population: settlement.population as i32,
                rank_index: settlement.rank_index as i32,
                plot_count: settlement.plot_count as i32,
                plot_capacity: settlement.plot_capacity as i32,
                founder_id: settlement.founder_id.clone().unwrap_or_default(),
                mayor_id: settlement.mayor_id.clone().unwrap_or_default(),
                state_name: settlement.state_name.clone().unwrap_or_default(),
                state_tax_per_mille: settlement.state_tax_per_mille as i32,
                state_relations: settlement.state_relations.clone().into_iter().collect(),
            })
        }
        Observation::Construction(construction) => {
            pb::observation::Body::Construction(pb::ConstructionObservation {
                site_id: construction.site_id.clone(),
                settlement_id: construction.settlement_id.clone().unwrap_or_default(),
                blueprint: construction.blueprint.clone(),
                delivered: construction.delivered,
                required: construction.required,
                complete: construction.complete,
            })
        }
        Observation::StorageBinding(binding) => {
            pb::observation::Body::StorageBinding(pb::StorageBindingObservation {
                binding_id: binding.binding_id.clone(),
                enterprise_id: binding.enterprise_id.clone().unwrap_or_default(),
                storage_kind: binding.storage_kind.clone(),
                storage_id: binding.storage_id.clone(),
                npc_id: binding.npc_id.clone().unwrap_or_default(),
                active: binding.active,
            })
        }
        Observation::Trade(trade) => pb::observation::Body::Trade(pb::TradeObservation {
            trade_id: trade.trade_id.clone(),
            settlement_id: trade.settlement_id.clone().unwrap_or_default(),
            enterprise_id: trade.enterprise_id.clone().unwrap_or_default(),
            buyer_kind: trade.buyer_kind.clone(),
            buyer_id: trade.buyer_id.clone(),
            seller_kind: trade.seller_kind.clone(),
            seller_id: trade.seller_id.clone(),
            goods: resource_amounts(&trade.goods),
            money: trade.money.copper(),
            completed: trade.completed,
        }),
        Observation::Enterprise(enterprise) => pb::observation::Body::Enterprise(pb::EnterpriseObservation {
            enterprise_id: enterprise.enterprise_id.clone(),
            name: enterprise.name.clone(),
            kind: enterprise.kind.clone(),
            settlement_id: enterprise.settlement_id.clone().unwrap_or_default(),
            location: location_to_proto(&enterprise.location),
            workplace_id: enterprise.workplace_id.clone().unwrap_or_default(),
            workplace_location: location_to_proto(&enterprise.workplace_location),
            operational: enterprise.operational,
        }),
    };
    pb::Observation { sequence: 0, body: Some(body) }
}

fn non_empty(value: String) -> Option<String> {
    if value.is_empty() {
        None
    } else {
        Some(value)
    }
}

/// Converts a batch of observations.
pub fn observation_batch_from_proto(batch: &pb::ObservationBatch) -> (Vec<Observation>, i64, BTreeSet<ChunkKey>) {
    let observations = batch
        .observations
        .iter()
        .filter_map(observation_from_proto)
        .collect();
    let chunks = batch
        .loaded_chunks
        .iter()
        .map(|chunk| ChunkKey::new(chunk.dimension.clone(), chunk.chunk_x, chunk.chunk_z))
        .collect();
    (observations, batch.game_time, chunks)
}

// ---------------------------------------------------------------------------
// Plans
// ---------------------------------------------------------------------------

/// Converts a plan envelope into the protocol.
pub fn plan_to_proto(envelope: &PlanEnvelope) -> pb::Plan {
    let body = match &envelope.body {
        Plan::AssignWork(plan) => pb::plan::Body::AssignWork(pb::AssignWorkPlan {
            npc_id: plan.npc_id.clone(),
            task_id: plan.task_id.clone(),
            kind: plan.kind.clone(),
            enterprise_id: plan.enterprise_id.clone().unwrap_or_default(),
            workplace_id: plan.workplace_id.clone().unwrap_or_default(),
            target_resource: plan.target_resource.clone().unwrap_or_default(),
            target_amount: plan.target_amount,
            location: location_to_proto(&plan.location),
            required_tool: plan.required_tool.clone(),
            priority: plan.priority,
        }),
        Plan::DeliverGoods(plan) => pb::plan::Body::DeliverGoods(pb::DeliverGoodsPlan {
            npc_id: plan.npc_id.clone(),
            from_storage: plan.from_storage.clone(),
            to_storage: plan.to_storage.clone(),
            resources: resource_amounts(&plan.resources),
            priority: plan.priority,
        }),
        Plan::PayWage(plan) => pb::plan::Body::PayWage(pb::PayWagePlan {
            npc_id: plan.npc_id.clone(),
            enterprise_id: plan.enterprise_id.clone().unwrap_or_default(),
            from_account: plan.from_account.clone(),
            to_account: plan.to_account.clone(),
            amount: plan.amount.copper(),
            arrears: plan.arrears.copper(),
            is_hourly: plan.is_hourly,
        }),
        Plan::CollectTax(plan) => pb::plan::Body::CollectTax(pb::CollectTaxPlan {
            settlement_id: plan.settlement_id.clone(),
            nation_id: plan.nation_id.clone().unwrap_or_default(),
            from_account: plan.from_account.clone(),
            to_account: plan.to_account.clone(),
            amount: plan.amount.copper(),
            rate: plan.rate,
        }),
        Plan::Trade(plan) => pb::plan::Body::Trade(pb::TradePlan {
            settlement_id: plan.settlement_id.clone().unwrap_or_default(),
            enterprise_id: plan.enterprise_id.clone().unwrap_or_default(),
            resource: plan.resource.clone(),
            quantity: plan.quantity,
            unit_price: plan.unit_price.copper(),
            max_total_price: plan.max_total_price.copper(),
            market: plan.market.clone(),
            is_buy: plan.is_buy,
        }),
        Plan::Construction(plan) => pb::plan::Body::Construction(pb::ConstructionPlan {
            site_id: plan.site_id.clone(),
            settlement_id: plan.settlement_id.clone().unwrap_or_default(),
            blueprint: plan.blueprint.clone(),
            enterprise_id: plan.enterprise_id.clone().unwrap_or_default(),
            required: resource_amounts(&plan.required),
            deliver: resource_amounts(&plan.deliver),
            enterprise_name: plan.enterprise_name.clone().unwrap_or_default(),
        }),
        Plan::Logistics(plan) => pb::plan::Body::Logistics(pb::LogisticsPlan {
            route_id: plan.route_id.clone(),
            mode: plan.mode.clone(),
            from_node: plan.from_node.clone(),
            to_node: plan.to_node.clone(),
            cargo: resource_amounts(&plan.cargo),
            carrier_id: plan.carrier_id.clone().unwrap_or_default(),
            departure_tick: plan.departure_tick as i64,
            arrival_tick: plan.arrival_tick as i64,
        }),
        Plan::Development(plan) => pb::plan::Body::Development(pb::DevelopmentPlan {
            enterprise_id: plan.enterprise_id.clone(),
            settlement_id: plan.settlement_id.clone().unwrap_or_default(),
            feature: plan.feature.clone(),
            cost: plan.cost.copper(),
            description: plan.description.clone(),
        }),
        Plan::Bank(plan) => pb::plan::Body::Bank(pb::BankPlan {
            bank_id: plan.bank_id.clone(),
            action: match plan.action {
                BankAction::GrantLoan => pb::BankAction::GrantLoan as i32,
                BankAction::RepayLoan => pb::BankAction::RepayLoan as i32,
                BankAction::DepositReserve => pb::BankAction::DepositReserve as i32,
                BankAction::WithdrawReserve => pb::BankAction::WithdrawReserve as i32,
            },
            account_id: plan.account_id.clone(),
            amount: plan.amount.copper(),
            interest_rate: plan.interest_rate,
            term_ticks: plan.term_ticks as i64,
        }),
    };
    pb::Plan {
        plan_id: envelope.plan_id.as_str().to_string(),
        dedup_key: envelope.dedup_key.clone(),
        issued_tick: envelope.issued_tick,
        expires_tick: envelope.expires_tick,
        kind: plan_kind_to_proto(envelope.kind),
        body: Some(body),
    }
}

fn plan_kind_to_proto(kind: PlanKind) -> i32 {
    match kind {
        PlanKind::AssignWork => pb::PlanKind::AssignWork as i32,
        PlanKind::DeliverGoods => pb::PlanKind::DeliverGoods as i32,
        PlanKind::PayWage => pb::PlanKind::PayWage as i32,
        PlanKind::CollectTax => pb::PlanKind::CollectTax as i32,
        PlanKind::Trade => pb::PlanKind::Trade as i32,
        PlanKind::Construction => pb::PlanKind::Construction as i32,
        PlanKind::Logistics => pb::PlanKind::Logistics as i32,
        PlanKind::Development => pb::PlanKind::Development as i32,
        PlanKind::Bank => pb::PlanKind::Bank as i32,
    }
}

/// Converts a plan of the protocol into the domain model.
pub fn plan_from_proto(plan: &pb::Plan) -> Option<PlanEnvelope> {
    let body = match plan.body.as_ref()? {
        pb::plan::Body::AssignWork(value) => Plan::AssignWork(AssignWorkPlan {
            npc_id: value.npc_id.clone(),
            task_id: value.task_id.clone(),
            kind: value.kind.clone(),
            enterprise_id: non_empty(value.enterprise_id.clone()),
            workplace_id: non_empty(value.workplace_id.clone()),
            target_resource: non_empty(value.target_resource.clone()),
            target_amount: value.target_amount,
            location: location_from_proto(&value.location),
            required_tool: value.required_tool.clone(),
            priority: value.priority,
        }),
        pb::plan::Body::DeliverGoods(value) => Plan::DeliverGoods(DeliverGoodsPlan {
            npc_id: value.npc_id.clone(),
            from_storage: value.from_storage.clone(),
            to_storage: value.to_storage.clone(),
            resources: resource_vector(&value.resources),
            priority: value.priority,
        }),
        pb::plan::Body::PayWage(value) => Plan::PayWage(PayWagePlan {
            npc_id: value.npc_id.clone(),
            enterprise_id: non_empty(value.enterprise_id.clone()),
            from_account: value.from_account.clone(),
            to_account: value.to_account.clone(),
            amount: Money::from_copper(value.amount),
            arrears: Money::from_copper(value.arrears),
            is_hourly: value.is_hourly,
        }),
        pb::plan::Body::CollectTax(value) => Plan::CollectTax(CollectTaxPlan {
            settlement_id: value.settlement_id.clone(),
            nation_id: non_empty(value.nation_id.clone()),
            from_account: value.from_account.clone(),
            to_account: value.to_account.clone(),
            amount: Money::from_copper(value.amount),
            rate: value.rate,
        }),
        pb::plan::Body::Trade(value) => Plan::Trade(TradePlan {
            settlement_id: non_empty(value.settlement_id.clone()),
            enterprise_id: non_empty(value.enterprise_id.clone()),
            resource: value.resource.clone(),
            quantity: value.quantity,
            unit_price: Money::from_copper(value.unit_price),
            max_total_price: Money::from_copper(value.max_total_price),
            market: value.market.clone(),
            is_buy: value.is_buy,
        }),
        pb::plan::Body::Construction(value) => Plan::Construction(ConstructionPlan {
            site_id: value.site_id.clone(),
            settlement_id: non_empty(value.settlement_id.clone()),
            blueprint: value.blueprint.clone(),
            enterprise_id: non_empty(value.enterprise_id.clone()),
            enterprise_name: non_empty(value.enterprise_name.clone()),
            required: resource_vector(&value.required),
            deliver: resource_vector(&value.deliver),
        }),
        pb::plan::Body::Logistics(value) => Plan::Logistics(LogisticsPlan {
            route_id: value.route_id.clone(),
            mode: value.mode.clone(),
            from_node: value.from_node.clone(),
            to_node: value.to_node.clone(),
            cargo: resource_vector(&value.cargo),
            carrier_id: non_empty(value.carrier_id.clone()),
            departure_tick: value.departure_tick as u64,
            arrival_tick: value.arrival_tick as u64,
        }),
        pb::plan::Body::Development(value) => Plan::Development(DevelopmentPlan {
            enterprise_id: value.enterprise_id.clone(),
            settlement_id: non_empty(value.settlement_id.clone()),
            feature: value.feature.clone(),
            cost: Money::from_copper(value.cost),
            description: value.description.clone(),
        }),
        pb::plan::Body::Bank(value) => Plan::Bank(BankPlan {
            bank_id: value.bank_id.clone(),
            action: match pb::BankAction::try_from(value.action).unwrap_or(pb::BankAction::Unspecified) {
                pb::BankAction::GrantLoan => BankAction::GrantLoan,
                pb::BankAction::RepayLoan => BankAction::RepayLoan,
                pb::BankAction::DepositReserve => BankAction::DepositReserve,
                pb::BankAction::WithdrawReserve => BankAction::WithdrawReserve,
                pb::BankAction::Unspecified => BankAction::DepositReserve,
            },
            account_id: value.account_id.clone(),
            amount: Money::from_copper(value.amount),
            interest_rate: value.interest_rate,
            term_ticks: value.term_ticks as u64,
        }),
    };
    Some(PlanEnvelope {
        plan_id: kingdom_engine_core::ids::PlanId::external(plan.plan_id.clone()),
        dedup_key: plan.dedup_key.clone(),
        issued_tick: plan.issued_tick,
        expires_tick: plan.expires_tick,
        kind: body.kind(),
        body,
    })
}

/// Converts an acknowledgement.
pub fn ack_from_proto(ack: &pb::PlanAck) -> kingdom_engine_core::plans::PlanAck {
    kingdom_engine_core::plans::PlanAck {
        plan_id: ack.plan_id.clone(),
        dedup_key: ack.dedup_key.clone(),
        applied: ack.applied,
        reason: ack.reason.clone(),
        actual_amount: Money::from_copper(ack.actual_amount),
        resources: ack
            .resources
            .iter()
            .map(|value| ResourceAmount::new(value.resource.clone(), value.amount))
            .collect(),
        engine_tick: ack.engine_tick,
    }
}

/// Converts an acknowledgement into the protocol.
pub fn ack_to_proto(ack: &kingdom_engine_core::plans::PlanAck) -> pb::PlanAck {
    pb::PlanAck {
        plan_id: ack.plan_id.clone(),
        dedup_key: ack.dedup_key.clone(),
        applied: ack.applied,
        reason: ack.reason.clone(),
        actual_amount: ack.actual_amount.copper(),
        resources: ack
            .resources
            .iter()
            .map(|value| pb::ResourceAmount { resource: value.resource.clone(), amount: value.amount })
            .collect(),
        engine_tick: ack.engine_tick,
    }
}

/// Converts an event.
pub fn event_to_proto(event: &kingdom_engine_core::systems::EngineEvent) -> pb::EngineEvent {
    pb::EngineEvent {
        tick: event.tick,
        kind: event.kind.clone(),
        subject: event.subject.clone(),
        detail: event.detail.clone(),
        amount: event.amount,
    }
}

/// Converts the metrics of the engine.
pub fn metrics_to_proto(metrics: &kingdom_engine_core::observations::Metrics) -> pb::Metrics {
    pb::Metrics {
        ticks_total: metrics.ticks_total,
        ticks_simulated: metrics.ticks_simulated,
        observations_total: metrics.observations_total,
        plans_issued: metrics.plans_issued,
        plans_acknowledged: metrics.plans_acknowledged,
        plans_rejected: metrics.plans_rejected,
        plans_duplicate: metrics.plans_duplicate,
        jobs_queued: metrics.jobs_queued,
        jobs_completed: metrics.jobs_completed,
        work_items: metrics.work_items,
        average_tick_micros: metrics.average_tick_micros(),
        max_tick_micros: metrics.max_tick_micros as f64,
        worker_threads: metrics.worker_threads,
        balance_violations: metrics.balance_violations,
    }
}

/// Converts the state of the engine into the protocol.
pub fn state_to_proto(state: &EngineState, include_entities: bool) -> pb::EngineState {
    let mut entities = Vec::new();
    if include_entities {
        for (id, npc) in &state.npcs {
            entities.push(pb::EntitySummary {
                kind: "npc".to_string(),
                id: id.as_str().to_string(),
                name: npc.name.clone(),
                parent: npc.enterprise.clone().map(|value| value.as_str().to_string()).unwrap_or_default(),
                state: format!("{:?}", npc.status),
                balance: npc.balance.copper(),
            });
        }
        for (id, enterprise) in &state.enterprises {
            entities.push(pb::EntitySummary {
                kind: "enterprise".to_string(),
                id: id.as_str().to_string(),
                name: enterprise.name.clone(),
                parent: enterprise.settlement.clone().map(|value| value.as_str().to_string()).unwrap_or_default(),
                state: enterprise.kind.clone(),
                balance: enterprise.cash_desk.copper(),
            });
        }
        for (id, settlement) in &state.settlements {
            entities.push(pb::EntitySummary {
                kind: "settlement".to_string(),
                id: id.as_str().to_string(),
                name: settlement.name.clone(),
                parent: settlement.nation.clone().map(|value| value.as_str().to_string()).unwrap_or_default(),
                state: format!("{:?}", settlement.kind),
                balance: settlement.treasury.copper(),
            });
        }
    }
    let ledger = state
        .ledger
        .entries
        .iter()
        .rev()
        .take(512)
        .map(|entry| pb::LedgerEntry {
            tick: entry.tick,
            kind: entry.flow.clone(),
            from: entry.from.clone(),
            to: entry.to.clone(),
            amount: entry.amount.copper(),
            proof: entry.proof.clone(),
            balanced: entry.balanced,
        })
        .collect();
    pb::EngineState {
        engine_tick: state.engine_tick,
        schema_version: state.schema_version,
        game_time: state.game_time,
        game_day: state.game_day,
        npc_count: state.resident_count() as i32,
        household_count: state.household_count() as i32,
        enterprise_count: state.enterprise_count() as i32,
        settlement_count: state.settlement_count() as i32,
        nation_count: state.nation_count() as i32,
        bank_count: state.bank_count() as i32,
        open_plans: state.plans.open_plans() as i32,
        money_supply: state.money_supply().copper(),
        money_outstanding: state.ledger.tracked_total().copper(),
        entities,
        ledger,
        workers_busy: state.working_residents() as i32,
        workers_idle: (state.resident_count() - state.working_residents()) as i32,
        queue_depth: 0,
        degraded: state.degraded,
    }
}

/// Helper used by the tests: builds a resident observation.
pub fn sample_npc_observation(id: &str, name: &str) -> pb::Observation {
    observation_to_proto(&Observation::Npc(NpcObservation {
        npc_id: id.to_string(),
        name: name.to_string(),
        gender: "male".to_string(),
        age_years: 30,
        household_id: None,
        profession: Some("miner".to_string()),
        enterprise_id: None,
        workplace_id: None,
        settlement_id: None,
        state: "idle".to_string(),
        health: 1.0,
        hunger: 1.0,
        rest: 1.0,
        social: 1.0,
        safety: 1.0,
        location: None,
        carried: ResourceVec::new(),
        wage_per_day: 0,
        worked_ticks: 0,
        wage_managed_by_mod: false,
    }))
}

/// Helper used by the tests: builds a money observation.
pub fn sample_money_observation(account: &str, amount: i64) -> pb::Observation {
    observation_to_proto(&Observation::Money(MoneyObservation {
        account_id: account.to_string(),
        owner_kind: "settlement".to_string(),
        owner_id: account.to_string(),
        amount: Money::from_copper(amount),
        sealed: false,
    }))
}

/// Helper used by the tests: builds a stock observation.
pub fn sample_stock_observation(stock: &str, resource: &str, amount: i64) -> pb::Observation {
    observation_to_proto(&Observation::Stock(StockObservation {
        stock_id: stock.to_string(),
        owner_kind: "enterprise".to_string(),
        owner_id: stock.to_string(),
        contents: ResourceVec::single(resource, amount),
        capacity: 1024,
        sealed: false,
    }))
}

/// Helper used by the tests: builds a settlement observation.
pub fn sample_settlement_observation(id: &str, name: &str, kind: &str) -> pb::Observation {
    observation_to_proto(&Observation::Settlement(SettlementObservation {
        settlement_id: id.to_string(),
        name: name.to_string(),
        kind: kind.to_string(),
        nation_id: None,
        population: 0,
        rank_index: 0,
        plot_count: 64,
        plot_capacity: 64,
        founder_id: None,
        mayor_id: None,
        state_name: None,
        state_tax_per_mille: 0,
        state_relations: Default::default(),
    }))
}

/// Helper used by the tests: builds a plot observation.
pub fn sample_plot_observation(plot: &str, settlement: &str, x: i32, z: i32) -> pb::Observation {
    observation_to_proto(&Observation::Plot(PlotObservation {
        plot_id: plot.to_string(),
        settlement_id: settlement.to_string(),
        chunk_x: x,
        chunk_z: z,
        dimension: "minecraft:overworld".to_string(),
        area: 256,
        price: Money::from_copper(100),
        owner_id: None,
        lease_holder_id: None,
        lease_expires_tick: 0,
        status: "free".to_string(),
        sign_binding_id: None,
    }))
}

/// Helper used by the tests: builds a building observation.
pub fn sample_building_observation(id: &str, kind: &str) -> pb::Observation {
    observation_to_proto(&Observation::Building(BuildingObservation {
        building_id: id.to_string(),
        kind: kind.to_string(),
        settlement_id: None,
        enterprise_id: None,
        location: None,
        level: 1,
        operational: true,
        bound_storage: Vec::new(),
        bound_workplace: Vec::new(),
    }))
}

/// Helper used by the tests: builds an enterprise storage observation.
pub fn sample_storage_binding_observation(binding: &str, enterprise: &str, storage: &str) -> pb::Observation {
    observation_to_proto(&Observation::StorageBinding(StorageBindingObservation {
        binding_id: binding.to_string(),
        enterprise_id: Some(enterprise.to_string()),
        storage_kind: "raw_storage".to_string(),
        storage_id: storage.to_string(),
        npc_id: None,
        active: true,
    }))
}

/// Re-export of the identifiers used by the conversions.
pub type Ids = (NpcId, EnterpriseId, SettlementId, NationId);

/// Converts a domain NPC into a compact summary (used by the debug API).
pub fn npc_summary(npc: &Npc) -> (String, Gender, NpcStatus) {
    (npc.name.clone(), npc.gender, npc.status)
}

/// Converts a domain settlement into a compact summary.
pub fn settlement_summary(settlement: &Settlement) -> (String, u32) {
    (settlement.name.clone(), settlement.population() as u32)
}

/// Converts a domain plot into a compact summary.
pub fn plot_summary(plot: &Plot) -> (String, PlotStatus) {
    (plot.id.clone(), plot.status)
}

/// Converts a domain building into a compact summary.
pub fn building_summary(building: &Building) -> (String, bool) {
    (building.kind.clone(), building.operational)
}

/// Converts a domain warehouse into a compact summary.
pub fn warehouse_summary(warehouse: &Warehouse) -> (String, i64) {
    (warehouse.id.as_str().to_string(), warehouse.contents.total())
}
