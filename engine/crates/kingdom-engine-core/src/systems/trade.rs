//! Trade: demand, supply, buying and selling.
//!
//! The subsystem reads the physical stocks of the world
//! (`state.warehouses`) and the prices of the market
//! (`state.market.prices`) and plans the trades that the Java mod has to
//! execute:
//!
//!   * a purchase is planned for every resource that an enterprise of the
//!     settlement produces but that is missing in the local warehouse. The
//!     quantity is limited by the money of the buyer, the price is the price
//!     of the market and never below one copper;
//!   * a sale is planned for every resource that is produced locally and that
//!     lies above the demand of the settlement. The quantity never exceeds
//!     the stock of the warehouse.
//!
//! The open plans of the subsystem are booked in the market maps under the
//! keys `buy|<settlement>|<trader>|<resource>` and
//! `sell|<settlement>|<trader>|<resource>`. The plain resource keys of the
//! maps hold the market wide aggregates, the open plans are the bookkeeping
//! that keeps the subsystem from planning the same trade twice.

use std::collections::BTreeMap;

use crate::ids::{EnterpriseId, SettlementId};
use crate::money::Money;
use crate::plans::{Plan, TradePlan};
use crate::state::EngineState;
use crate::systems::economy::{enterprise_cash_account, DEFAULT_BASE_PRICE, MIN_PRICE};
use crate::systems::{EngineEvent, StepContext, SubsystemInfo};

pub const INFO: SubsystemInfo = SubsystemInfo {
    id: "trade",
    order: 70,
    title: "Trade: demand, supply, buying and selling",
    depends_on: &[],
};

/// Name of the market the plans belong to.
const MARKET_NAME: &str = "world";

/// Prefix of the key of an open purchase inside the market maps.
const BUY_PREFIX: &str = "buy|";

/// Prefix of the key of an open sale inside the market maps.
const SELL_PREFIX: &str = "sell|";

/// Runs one planning step of the subsystem.
pub fn step(state: &mut EngineState, ctx: &mut StepContext) -> Vec<EngineEvent> {
    let mut events = Vec::new();
    let settlement_ids: Vec<SettlementId> = state.settlements.keys().cloned().collect();
    for settlement_id in settlement_ids {
        plan_purchases(state, ctx, settlement_id.as_str(), &mut events);
        plan_sales(state, ctx, settlement_id.as_str(), &mut events);
    }
    events
}

/// Plans the purchases of the enterprises that miss a resource they produce.
fn plan_purchases(state: &mut EngineState, ctx: &mut StepContext, settlement_id: &str, events: &mut Vec<EngineEvent>) {
    let tick = state.engine_tick;
    let enterprise_ids: Vec<String> = state
        .enterprises
        .iter()
        .filter(|(_, enterprise)| {
            enterprise.settlement.as_ref().map(|id| id.as_str()) == Some(settlement_id)
        })
        .map(|(id, _)| id.as_str().to_string())
        .collect();
    // The money that is already promised to the other buyers of this tick.
    let mut promised: BTreeMap<String, Money> = BTreeMap::new();
    for enterprise_id in enterprise_ids {
        let Some(enterprise) = state.enterprises.get(&EnterpriseId::external(enterprise_id.clone())) else { continue };
        let mut wanted: BTreeMap<String, i64> = BTreeMap::new();
        for order in enterprise.production.orders.iter() {
            if !order.active {
                continue;
            }
            let remaining = (order.quantity - order.produced).max(0);
            if remaining > 0 {
                *wanted.entry(order.resource.clone()).or_insert(0) += remaining;
            }
        }
        if wanted.is_empty() {
            continue;
        }
        let stock = local_stock(state, settlement_id, Some(&enterprise_id));
        let account = enterprise_cash_account(enterprise_id.as_str());
        for (resource, needed) in wanted {
            if stock.get(&resource).copied().unwrap_or(0) > 0 {
                // The resource is there, no purchase is needed.
                continue;
            }
            let unit_price = market_price(state, &resource);
            if unit_price.copper() <= 0 {
                continue;
            }
            let reserved = promised.get(&enterprise_id).copied().unwrap_or(Money::ZERO);
            let balance = state.ledger.balance_of(&account).saturating_sub(reserved);
            let affordable = balance.copper() / unit_price.copper();
            let quantity = needed.min(affordable);
            if quantity <= 0 {
                events.push(
                    EngineEvent::new(
                        tick,
                        "trade_insufficient_funds",
                        enterprise_id.clone(),
                        format!(
                            "{} cannot afford {} x {}",
                            enterprise_id.as_str(),
                            needed,
                            resource
                        ),
                    )
                    .with_amount(0),
                );
                continue;
            }
            let key = plan_key(BUY_PREFIX, settlement_id, &enterprise_id, &resource);
            if state.market.demand.get(&key).copied().unwrap_or(0) == quantity {
                // The purchase is already planned.
                continue;
            }
            let total = Money::from_copper(quantity * unit_price.copper());
            if total > balance {
                continue;
            }
            ctx.push_plan(Plan::Trade(TradePlan {
                settlement_id: Some(settlement_id.to_string()),
                enterprise_id: Some(enterprise_id.as_str().to_string()),
                resource: resource.clone(),
                quantity,
                unit_price,
                max_total_price: total,
                market: MARKET_NAME.to_string(),
                is_buy: true,
            }));
            state.market.demand.insert(key, quantity);
            *promised.entry(enterprise_id.clone()).or_insert(Money::ZERO) = reserved + total;
            events.push(
                EngineEvent::new(
                    tick,
                    "trade_buy",
                    resource.clone(),
                    format!(
                        "{} buys {} x {} for {} copper",
                        enterprise_id.as_str(),
                        quantity,
                        resource,
                        total.copper()
                    ),
                )
                .with_amount(total.copper()),
            );
        }
    }
}

/// Plans the sales of the resources the settlement holds above its demand.
fn plan_sales(state: &mut EngineState, ctx: &mut StepContext, settlement_id: &str, events: &mut Vec<EngineEvent>) {
    let tick = state.engine_tick;
    let mut production: BTreeMap<String, i64> = BTreeMap::new();
    for enterprise in state.enterprises.values() {
        if enterprise.settlement.as_ref().map(|id| id.as_str()) != Some(settlement_id) {
            continue;
        }
        for order in enterprise.production.orders.iter() {
            if !order.active {
                continue;
            }
            let remaining = (order.quantity - order.produced).max(0);
            if remaining > 0 {
                *production.entry(order.resource.clone()).or_insert(0) += remaining;
            }
        }
    }
    if production.is_empty() {
        return;
    }
    let stock = local_stock(state, settlement_id, None);
    let planned = planned_sales(state, settlement_id);
    for (resource, produced) in production {
        let available = stock.get(&resource).copied().unwrap_or(0);
        if available <= 0 {
            continue;
        }
        // The settlement keeps what it consumes and what its enterprises
        // produce, the rest may be sold.
        let demand = state.market.demand.get(&resource).copied().unwrap_or(0);
        let open = planned.get(&resource).copied().unwrap_or(0);
        let surplus = available - demand - produced - open;
        if surplus <= 0 {
            continue;
        }
        let (seller, seller_id) = seller_of(state, settlement_id, &resource);
        let unit_price = market_price(state, &resource);
        let total = Money::from_copper(surplus * unit_price.copper());
        let key = plan_key(SELL_PREFIX, settlement_id, &seller_id, &resource);
        ctx.push_plan(Plan::Trade(TradePlan {
            settlement_id: Some(settlement_id.to_string()),
            enterprise_id: seller,
            resource: resource.clone(),
            quantity: surplus,
            unit_price,
            max_total_price: total,
            market: MARKET_NAME.to_string(),
            is_buy: false,
        }));
        state.market.supply.insert(key, surplus);
        events.push(
            EngineEvent::new(
                tick,
                "trade_sell",
                resource.clone(),
                format!(
                    "{} sells {} x {} for {} copper",
                    settlement_id,
                    surplus,
                    resource,
                    total.copper()
                ),
            )
            .with_amount(total.copper()),
        );
    }
}

/// The price of a resource, never below one copper.
fn market_price(state: &mut EngineState, resource: &str) -> Money {
    let price = state.market.price_of(resource);
    if price.copper() > 0 {
        return price.max(MIN_PRICE);
    }
    state.market.ensure_price(resource, DEFAULT_BASE_PRICE);
    state.market.price_of(resource).max(MIN_PRICE)
}

/// The stock the settlement can use: its own warehouses and the storages of
/// its enterprises.
fn local_stock(state: &EngineState, settlement_id: &str, enterprise_id: Option<&str>) -> BTreeMap<String, i64> {
    let mut stock: BTreeMap<String, i64> = BTreeMap::new();
    for warehouse in state.warehouses.values() {
        if warehouse.owner_kind == "settlement" && warehouse.owner_id == settlement_id {
            add_stock(&mut stock, &warehouse.contents);
        }
    }
    for (id, enterprise) in state.enterprises.iter() {
        if enterprise.settlement.as_ref().map(|value| value.as_str()) != Some(settlement_id) {
            continue;
        }
        if let Some(buyer) = enterprise_id {
            if buyer != id.as_str() {
                continue;
            }
        }
        for warehouse in state.warehouses.values() {
            if warehouse.owner_kind == "enterprise" && warehouse.owner_id == id.as_str() {
                add_stock(&mut stock, &warehouse.contents);
            }
        }
    }
    stock
}

/// Adds the contents of a warehouse to a stock vector.
fn add_stock(stock: &mut BTreeMap<String, i64>, contents: &crate::resources::ResourceVec) {
    for (resource, amount) in contents.iter() {
        *stock.entry(resource.clone()).or_insert(0) += *amount;
    }
}

/// The trader that holds the resource: the enterprise with the stock, else
/// the settlement itself.
fn seller_of(state: &EngineState, settlement_id: &str, resource: &str) -> (Option<String>, String) {
    for (enterprise_id, enterprise) in state.enterprises.iter() {
        if enterprise.settlement.as_ref().map(|value| value.as_str()) != Some(settlement_id) {
            continue;
        }
        let Some(warehouse) = state.warehouses.get(&enterprise.raw_storage) else {
            continue;
        };
        if warehouse.contents.get(resource) > 0 {
            return (Some(enterprise_id.as_str().to_string()), enterprise_id.as_str().to_string());
        }
    }
    (None, settlement_id.to_string())
}

/// The sales that are already planned for the settlement.
fn planned_sales(state: &EngineState, settlement_id: &str) -> BTreeMap<String, i64> {
    let prefix = format!("{}|{}|", SELL_PREFIX, settlement_id);
    let mut planned: BTreeMap<String, i64> = BTreeMap::new();
    for (key, amount) in state.market.supply.iter() {
        let Some(rest) = key.strip_prefix(prefix.as_str()) else { continue };
        let Some((_, resource)) = rest.rsplit_once('|') else { continue };
        *planned.entry(resource.to_string()).or_insert(0) += *amount;
    }
    planned
}

/// The key under which an open plan of a trader is booked.
fn plan_key(prefix: &str, settlement_id: &str, trader_id: &str, resource: &str) -> String {
    format!("{}{}|{}|{}", prefix, settlement_id, trader_id, resource)
}

#[cfg(test)]
mod tests {
    use std::collections::{BTreeMap, BTreeSet};

    use crate::domain::economy::{Enterprise, ProductionOrder, ProductionState, Warehouse};
    use crate::domain::world::{Settlement, SettlementKind};
    use crate::ids::{EnterpriseId, SettlementId, WarehouseId};
    use crate::money::{Money, MoneyFlow};
    use crate::plans::Plan;
    use crate::resources::ResourceVec;
    use crate::state::{EngineState, TICKS_PER_HOUR};
    use crate::systems::{EngineEvent, StepContext};

    use super::*;

    fn context(tick: u64) -> StepContext {
        StepContext {
            tick,
            game_time: 0,
            hour: ((tick / TICKS_PER_HOUR) % 24) as u8,
            ticks_per_hour: TICKS_PER_HOUR,
            focus_chunks: BTreeSet::new(),
            include_background: false,
            observations: Vec::new(),
            plans: Vec::new(),
            events: Vec::new(),
        }
    }

    fn settlement() -> Settlement {
        Settlement::new(
            SettlementId::external("set-1".to_string()),
            "set-1",
            SettlementKind::Village,
        )
    }

    fn enterprise(resource: &str, quantity: i64) -> Enterprise {
        let mut enterprise = Enterprise::new(
            EnterpriseId::external("ent-1".to_string()),
            "ent-1",
            "mine",
        );
        enterprise.settlement = Some(SettlementId::external("set-1".to_string()));
        enterprise.raw_storage = WarehouseId::external("wh-ent-1".to_string());
        enterprise.production = ProductionState::default();
        enterprise.production.orders.push(ProductionOrder {
            id: "order-1".to_string(),
            resource: resource.to_string(),
            quantity,
            produced: 0,
            assigned: None,
            required_tool: String::new(),
            active: true,
        });
        enterprise
    }

    fn warehouse(id: &str, owner_kind: &str, owner_id: &str, contents: ResourceVec) -> Warehouse {
        Warehouse {
            id: WarehouseId::external(id.to_string()),
            owner_kind: owner_kind.to_string(),
            owner_id: owner_id.to_string(),
            contents,
            capacity: 1000,
            sealed: false,
        }
    }

    fn trade_plans(ctx: &StepContext) -> Vec<&TradePlan> {
        ctx.plans
            .iter()
            .filter_map(|envelope| match &envelope.body {
                Plan::Trade(plan) => Some(plan),
                _ => None,
            })
            .collect()
    }

    fn has_event(events: &[EngineEvent], kind: &str) -> bool {
        events.iter().any(|event| event.kind == kind)
    }

    #[test]
    fn a_missing_resource_is_planned_as_a_purchase_the_buyer_can_afford() {
        let mut state = EngineState::default();
        state.settlements.insert(SettlementId::external("set-1".to_string()), settlement());
        state
            .enterprises
            .insert(EnterpriseId::external("ent-1".to_string()), enterprise("minecraft:iron_ore", 10));
        // The local warehouse of the enterprise is empty.
        state.warehouses.insert(
            WarehouseId::external("wh-ent-1".to_string()),
            warehouse("wh-ent-1", "enterprise", "ent-1", ResourceVec::new()),
        );
        let _ = state
            .ledger
            .credit(
                0,
                &enterprise_cash_account("ent-1"),
                Money::from_copper(100),
                MoneyFlow::Production,
                "fixture",
            );

        state.engine_tick = 10;
        let mut ctx = context(state.engine_tick);
        let events = step(&mut state, &mut ctx);

        let plans = trade_plans(&ctx);
        assert_eq!(plans.len(), 1, "one trade plan is expected: {:?}", ctx.plans);
        let plan = plans[0];
        assert!(plan.is_buy);
        assert_eq!(plan.resource, "minecraft:iron_ore");
        assert_eq!(plan.enterprise_id.as_deref(), Some("ent-1"));
        assert_eq!(plan.settlement_id.as_deref(), Some("set-1"));
        assert!(plan.quantity > 0);
        // The price respects the market and the total is covered by the buyer.
        assert_eq!(plan.unit_price, state.market.price_of("minecraft:iron_ore"));
        assert!(plan.unit_price.copper() >= 1);
        assert_eq!(
            plan.max_total_price,
            Money::from_copper(plan.quantity * plan.unit_price.copper())
        );
        assert!(
            plan.max_total_price <= state.ledger.balance_of(&enterprise_cash_account("ent-1")),
            "the buyer must be able to pay"
        );
        assert!(has_event(&events, "trade_buy"));
    }

    #[test]
    fn a_surplus_resource_is_planned_as_a_sale_limited_by_the_stock() {
        let mut state = EngineState::default();
        state.settlements.insert(SettlementId::external("set-1".to_string()), settlement());
        state
            .enterprises
            .insert(EnterpriseId::external("ent-1".to_string()), enterprise("minecraft:iron_ore", 10));
        state.warehouses.insert(
            WarehouseId::external("wh-set-1".to_string()),
            warehouse(
                "wh-set-1",
                "settlement",
                "set-1",
                ResourceVec::single("minecraft:iron_ore", 30),
            ),
        );

        state.engine_tick = 10;
        let mut ctx = context(state.engine_tick);
        let events = step(&mut state, &mut ctx);

        let plans = trade_plans(&ctx);
        assert_eq!(plans.len(), 1, "one trade plan is expected: {:?}", ctx.plans);
        let plan = plans[0];
        assert!(!plan.is_buy);
        assert_eq!(plan.resource, "minecraft:iron_ore");
        assert!(plan.quantity > 0);
        assert!(
            plan.quantity <= 30,
            "the sale may not exceed the stock of the warehouse"
        );
        assert_eq!(
            plan.max_total_price,
            Money::from_copper(plan.quantity * plan.unit_price.copper())
        );
        assert!(has_event(&events, "trade_sell"));
    }

    #[test]
    fn the_same_trade_is_not_planned_twice() {
        let mut state = EngineState::default();
        state.settlements.insert(SettlementId::external("set-1".to_string()), settlement());
        state
            .enterprises
            .insert(EnterpriseId::external("ent-1".to_string()), enterprise("minecraft:iron_ore", 10));
        state.warehouses.insert(
            WarehouseId::external("wh-ent-1".to_string()),
            warehouse("wh-ent-1", "enterprise", "ent-1", ResourceVec::new()),
        );
        let _ = state
            .ledger
            .credit(
                0,
                &enterprise_cash_account("ent-1"),
                Money::from_copper(100),
                MoneyFlow::Production,
                "fixture",
            );

        state.engine_tick = 10;
        let mut ctx = context(state.engine_tick);
        step(&mut state, &mut ctx);
        assert_eq!(trade_plans(&ctx).len(), 1);

        // The next tick plans the same trade again, the subsystem must not.
        let mut ctx = context(state.engine_tick);
        step(&mut state, &mut ctx);
        assert!(
            trade_plans(&ctx).is_empty(),
            "the trade must not be planned twice: {:?}",
            ctx.plans
        );

        // When the stock arrives the trade is planned again.
        state.warehouses.insert(
            WarehouseId::external("wh-ent-1".to_string()),
            warehouse(
                "wh-ent-1",
                "enterprise",
                "ent-1",
                ResourceVec::single("minecraft:iron_ore", 10),
            ),
        );
        let mut ctx = context(state.engine_tick);
        step(&mut state, &mut ctx);
        assert!(trade_plans(&ctx).is_empty());
    }

    #[test]
    fn the_prices_of_the_market_never_fall_below_one_copper() {
        let mut state = EngineState::default();
        state.settlements.insert(SettlementId::external("set-1".to_string()), settlement());
        state
            .enterprises
            .insert(EnterpriseId::external("ent-1".to_string()), enterprise("minecraft:iron_ore", 10));
        state.warehouses.insert(
            WarehouseId::external("wh-set-1".to_string()),
            warehouse(
                "wh-set-1",
                "settlement",
                "set-1",
                ResourceVec::single("minecraft:iron_ore", 5000),
            ),
        );
        state.market.supply.insert("minecraft:iron_ore".to_string(), 5000);
        state.market.demand.insert("minecraft:iron_ore".to_string(), 0);
        state.market.recompute(1);

        state.engine_tick = 10;
        let mut ctx = context(state.engine_tick);
        step(&mut state, &mut ctx);
        assert!(state.market.price_of("minecraft:iron_ore").copper() >= 1);
        let plans = trade_plans(&ctx);
        assert_eq!(plans.len(), 1);
        assert!(plans[0].unit_price.copper() >= 1);
    }

    #[test]
    fn a_buyer_that_cannot_pay_gets_no_purchase() {
        let mut state = EngineState::default();
        state.settlements.insert(SettlementId::external("set-1".to_string()), settlement());
        state
            .enterprises
            .insert(EnterpriseId::external("ent-1".to_string()), enterprise("minecraft:iron_ore", 10));
        state.warehouses.insert(
            WarehouseId::external("wh-ent-1".to_string()),
            warehouse("wh-ent-1", "enterprise", "ent-1", ResourceVec::new()),
        );

        state.engine_tick = 10;
        let mut ctx = context(state.engine_tick);
        let events = step(&mut state, &mut ctx);
        assert!(trade_plans(&ctx).is_empty());
        assert!(has_event(&events, "trade_insufficient_funds"));
    }

    #[test]
    fn the_open_plans_are_booked_in_the_market_maps() {
        let mut state = EngineState::default();
        state.settlements.insert(SettlementId::external("set-1".to_string()), settlement());
        state
            .enterprises
            .insert(EnterpriseId::external("ent-1".to_string()), enterprise("minecraft:iron_ore", 10));
        state.warehouses.insert(
            WarehouseId::external("wh-ent-1".to_string()),
            warehouse("wh-ent-1", "enterprise", "ent-1", ResourceVec::new()),
        );
        let _ = state
            .ledger
            .credit(
                0,
                &enterprise_cash_account("ent-1"),
                Money::from_copper(100),
                MoneyFlow::Production,
                "fixture",
            );

        state.engine_tick = 10;
        let mut ctx = context(state.engine_tick);
        step(&mut state, &mut ctx);

        let mut names: BTreeMap<&str, String> = BTreeMap::new();
        names.insert(
            "buy",
            plan_key(BUY_PREFIX, "set-1", "ent-1", "minecraft:iron_ore"),
        );
        assert_eq!(
            names["buy"],
            "buy|set-1|ent-1|minecraft:iron_ore"
        );
        assert!(state.market.demand.contains_key(&names["buy"]));
        assert_eq!(state.ledger.supply, Money::from_copper(100));
    }
}
