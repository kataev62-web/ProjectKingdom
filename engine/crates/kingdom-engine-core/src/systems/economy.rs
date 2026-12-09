//! Economy: wages, prices, taxes, income and expenses.
//!
//! The subsystem plans the money movements of the society:
//!
//!   * the hourly wage of every worker of an enterprise,
//!   * the daily tax of every settlement that belongs to a nation,
//!   * the market prices, recomputed from the local production and consumption.
//!
//! Rules of the subsystem:
//!
//!   * the engine never creates money: every movement is a ledger transfer
//!     between two accounts that already hold the coins, so the supply of the
//!     ledger stays the same;
//!   * a plan is only issued when the money is really there: the balance of
//!     the ledger account decides, a refused movement produces the event
//!     `economy_insufficient_funds` instead of a plan;
//!   * the accrual of a wage is exact: the daily rate is split into 24 hourly
//!     parts and the remainder copper is paid in the last hours of the day, so
//!     that a full day always pays exactly the daily rate of the worker;
//!   * the time remainder of an hour is kept in `Enterprise::last_wage_tick`,
//!     which is moved by whole hours only - the remaining ticks stay in the
//!     field and are paid with the next hour.

use std::collections::BTreeMap;

use crate::ids::{EnterpriseId, NpcId, SettlementId};
use crate::money::Money;
use crate::plans::{CollectTaxPlan, PayWagePlan, Plan};
use crate::state::{EngineState, HOURS_PER_DAY, TICKS_PER_DAY};
use crate::systems::{EngineEvent, StepContext, SubsystemInfo};

pub const INFO: SubsystemInfo = SubsystemInfo {
    id: "economy",
    order: 50,
    title: "Economy: wages, prices, taxes, income and expenses",
    depends_on: &[],
};

/// Base price of a resource the market does not know yet.
pub(crate) const DEFAULT_BASE_PRICE: Money = Money::from_copper(10);

/// The lowest price a resource may have.
pub(crate) const MIN_PRICE: Money = Money::from_copper(1);

/// Ledger account of the cash desk of an enterprise.
pub(crate) fn enterprise_cash_account(enterprise_id: &str) -> String {
    format!("enterprise:{}:cash", enterprise_id)
}

/// Ledger account of the purse of a resident.
pub(crate) fn resident_account(npc_id: &str) -> String {
    format!("npc:{}", npc_id)
}

/// Ledger account of the treasury of a settlement.
pub(crate) fn settlement_treasury_account(settlement_id: &str) -> String {
    format!("settlement:{}:treasury", settlement_id)
}

/// Ledger account of the treasury of a nation.
pub(crate) fn nation_treasury_account(nation_id: &str) -> String {
    format!("nation:{}:treasury", nation_id)
}

/// Ledger account of the vault of a bank.
pub(crate) fn bank_reserve_account(bank_id: &str) -> String {
    format!("bank:{}:reserve", bank_id)
}

/// One hourly wage of a worker.
struct WageRun {
    /// Enterprise that pays the wage.
    enterprise: String,
    /// Worker that earns the wage.
    worker: String,
    /// Agreed daily rate.
    daily: Money,
    /// Wage of the earlier hours that was not paid yet.
    arrears: Money,
    /// First hour of the run inside the 24 hour cycle.
    from_hour: u64,
    /// Number of the hours of real work that are paid.
    hours: u64,
    /// Work ticks that are booked by this run.
    worked_ticks: u64,
}

/// Runs one planning step of the subsystem.
pub fn step(state: &mut EngineState, ctx: &mut StepContext) -> Vec<EngineEvent> {
    let mut events = Vec::new();
    collect_wages(state, ctx, &mut events);
    collect_taxes(state, ctx, &mut events);
    update_prices(state, ctx, &mut events);
    events
}

/// Pays the hourly wage of the workers of every enterprise.
fn collect_wages(state: &mut EngineState, ctx: &mut StepContext, events: &mut Vec<EngineEvent>) {
    let ticks_per_hour = ctx.ticks_per_hour.max(1);
    let tick = state.engine_tick;
    // The wages follow the clock of the world, not the number of the requests
    // that reached the engine: one game hour of work pays one hour of wage.
    let clock = state.game_clock();

    // The runs of the tick are collected first: the state is borrowed
    // immutably while the model is read and mutably while it is written.
    let mut runs: Vec<WageRun> = Vec::new();
    let mut elapsed: Vec<(EnterpriseId, u64)> = Vec::new();
    for (enterprise_id, enterprise) in state.enterprises.iter() {
        if enterprise.workers.is_empty() {
            continue;
        }
        let ticks = clock.saturating_sub(enterprise.last_wage_tick);
        let hours = ticks / ticks_per_hour;
        if hours == 0 {
            // The remainder of the hour stays in `last_wage_tick`.
            continue;
        }
        let from_hour = (enterprise.last_wage_tick / ticks_per_hour) % HOURS_PER_DAY as u64;
        for worker in &enterprise.workers {
            let Some(npc) = state.npcs.get(worker) else { continue };
            if npc.wage_per_day.copper() <= 0 {
                continue;
            }
            if npc.wage_managed_by_mod {
                // The ledger of the mod owns this wage: the engine must never pay
                // the same work a second time.
                continue;
            }
            // The wage follows the really observed work of the resident: the
            // hours of the wall clock without work pay nothing.
            let worked = npc.worked_ticks.saturating_sub(npc.paid_worked_ticks);
            let worked_hours = worked / ticks_per_hour;
            if worked_hours == 0 {
                continue;
            }
            runs.push(WageRun {
                enterprise: enterprise_id.as_str().to_string(),
                worker: worker.as_str().to_string(),
                daily: npc.wage_per_day,
                arrears: npc.arrears,
                from_hour,
                hours: worked_hours,
                worked_ticks: worked_hours * ticks_per_hour,
            });
        }
        elapsed.push((enterprise_id.clone(), hours));
    }

    for run in runs {
        let current = accrued_wage(run.daily, run.from_hour, run.hours);
        let owed = run.arrears + current;
        let from_account = enterprise_cash_account(&run.enterprise);
        let to_account = resident_account(&run.worker);
        let balance = state.ledger.balance_of(&from_account);
        let desk = state
            .enterprises
            .get(&EnterpriseId::external(run.enterprise.clone()))
            .map(|enterprise| enterprise.cash_desk)
            .unwrap_or(Money::ZERO);
        // The cash desk and the ledger account describe the same coins, so the
        // better informed of the two decides whether the money is there.
        let available = balance.max(desk);
        let amount = owed.min(available);
        if amount.is_zero() {
            unpaid_wage(state, &run, owed, events);
            continue;
        }
        // The arrears are paid first, the hour of the current run after them.
        let arrears = run.arrears.min(amount);
        let proof = format!("wage:{}:{}:{}", run.enterprise, run.worker, run.from_hour);
        match state.ledger.transfer(tick, &from_account, &to_account, amount, &proof) {
            Ok(_) => {
                let unpaid = owed - amount;
                if let Some(npc) = state.npcs.get_mut(&NpcId::external(run.worker.clone())) {
                    npc.arrears = unpaid;
                    // The work of this run is booked: it is never paid twice.
                    npc.paid_worked_ticks += run.worked_ticks;
                }
                if let Some(enterprise) =
                    state.enterprises.get_mut(&EnterpriseId::external(run.enterprise.clone()))
                {
                    enterprise.cash_desk = enterprise.cash_desk.saturating_sub(amount);
                    if let Some(nation_id) = enterprise.nation.clone() {
                        if let Some(nation) = state.nations.get_mut(&nation_id) {
                            // The state pays the wage of its own enterprises.
                            nation.expenses = nation.expenses + amount;
                        }
                    }
                }
                ctx.push_plan(Plan::PayWage(PayWagePlan {
                    npc_id: run.worker.clone(),
                    enterprise_id: Some(run.enterprise.clone()),
                    from_account,
                    to_account,
                    amount,
                    arrears,
                    is_hourly: true,
                }));
                events.push(
                    EngineEvent::new(
                        tick,
                        "economy_wage",
                        run.worker.clone(),
                        format!(
                            "{} paid {} copper to {} (arrears {})",
                            run.enterprise,
                            amount.copper(),
                            run.worker,
                            arrears.copper()
                        ),
                    )
                    .with_amount(amount.copper()),
                );
            }
            Err(_) => unpaid_wage(state, &run, owed, events),
        }
    }

    // The clock of the enterprise moves by whole hours, the rest stays.
    for (enterprise_id, hours) in elapsed {
        let Some(enterprise) = state.enterprises.get_mut(&enterprise_id) else { continue };
        enterprise.last_wage_tick += hours * ticks_per_hour;
        let pool: Money = enterprise
            .workers
            .iter()
            .filter_map(|worker| state.npcs.get(worker).map(|npc| npc.arrears))
            .fold(Money::ZERO, |acc, value| acc + value);
        enterprise.arrears_pool = pool;
    }
}

/// Books a wage that the enterprise cannot pay and reports it.
fn unpaid_wage(state: &mut EngineState, run: &WageRun, owed: Money, events: &mut Vec<EngineEvent>) {
    let tick = state.engine_tick;
    if let Some(npc) = state.npcs.get_mut(&NpcId::external(run.worker.clone())) {
        npc.arrears = owed;
        // The work is booked as a debt: it is never paid twice.
        npc.paid_worked_ticks += run.worked_ticks;
    }
    let account = enterprise_cash_account(&run.enterprise);
    let available = state.ledger.balance_of(&account);
    events.push(
        EngineEvent::new(
            tick,
            "economy_insufficient_funds",
            run.worker.clone(),
            format!(
                "{} owes {} copper to {} but owns {} copper",
                run.enterprise,
                owed.copper(),
                run.worker,
                available.copper()
            ),
        )
        .with_amount(owed.copper()),
    );
}

/// The wage of the hours `from_hour .. from_hour + hours` of the day cycle.
///
/// The daily rate is split into 24 hourly parts. The remainder of the
/// division is paid in the last hours of the cycle, so that a full day
/// always pays exactly the daily rate and no copper is lost.
fn accrued_wage(daily: Money, from_hour: u64, hours: u64) -> Money {
    let per_day = HOURS_PER_DAY as u64;
    let per_hour = daily.copper() / HOURS_PER_DAY as i64;
    let remainder = daily.copper() % HOURS_PER_DAY as i64;
    let full_days = (hours / per_day) as i64;
    let rest = hours % per_day;
    let mut total = full_days * daily.copper() + rest as i64 * per_hour;
    if remainder > 0 {
        let first_extra = per_day - remainder as u64;
        for offset in 0..rest {
            let hour = (from_hour + offset) % per_day;
            if hour >= first_extra {
                total += 1;
            }
        }
    }
    Money::from_copper(total)
}

/// Collects the daily tax of the settlements that belong to a nation.
fn collect_taxes(state: &mut EngineState, ctx: &mut StepContext, events: &mut Vec<EngineEvent>) {
    let tick = state.engine_tick;
    // The tax of a day is collected once per game day, not once per request.
    let day = state.game_clock() / TICKS_PER_DAY;
    let settlement_ids: Vec<SettlementId> = state.settlements.keys().cloned().collect();
    for settlement_id in settlement_ids {
        let Some(settlement) = state.settlements.get(&settlement_id) else { continue };
        let Some(nation_id) = settlement.nation.clone() else { continue };
        // Physical tribute is handled by the world authority, never by a simulated ledger transfer.
        if state.nations.get(&nation_id).map(|n| n.world_authority).unwrap_or(false) { continue; }
        let rate = settlement.tax_rate;
        if rate <= 0.0 || settlement.treasury.is_zero() {
            continue;
        }
        let from_account = settlement_treasury_account(settlement_id.as_str());
        let to_account = nation_treasury_account(nation_id.as_str());
        if taxed_today(state, &from_account, day) {
            continue;
        }
        let amount = Money::from_copper((settlement.treasury.copper() as f64 * rate).floor() as i64);
        if amount.copper() <= 0 {
            continue;
        }
        let balance = state.ledger.balance_of(&from_account);
        if balance < amount {
            events.push(
                EngineEvent::new(
                    tick,
                    "economy_insufficient_funds",
                    settlement_id.as_str().to_string(),
                    format!(
                        "the treasury of {} owns {} copper and cannot pay the tax of {} copper",
                        settlement_id,
                        balance.copper(),
                        amount.copper()
                    ),
                )
                .with_amount(amount.copper()),
            );
            continue;
        }
        let proof = format!("tax:{}:{}", settlement_id, day);
        match state.ledger.transfer(tick, &from_account, &to_account, amount, &proof) {
            Ok(_) => {
                if let Some(settlement) = state.settlements.get_mut(&settlement_id) {
                    settlement.treasury = settlement.treasury.saturating_sub(amount);
                }
                if let Some(nation) = state.nations.get_mut(&nation_id) {
                    nation.treasury = nation.treasury + amount;
                    nation.income = nation.income + amount;
                }
                ctx.push_plan(Plan::CollectTax(CollectTaxPlan {
                    settlement_id: settlement_id.as_str().to_string(),
                    nation_id: Some(nation_id.as_str().to_string()),
                    from_account,
                    to_account,
                    amount,
                    rate,
                }));
                events.push(
                    EngineEvent::new(
                        tick,
                        "economy_tax",
                        settlement_id.as_str().to_string(),
                        format!(
                            "{} paid {} copper of tax to {}",
                            settlement_id,
                            amount.copper(),
                            nation_id
                        ),
                    )
                    .with_amount(amount.copper()),
                );
            }
            Err(_) => {
                events.push(
                    EngineEvent::new(
                        tick,
                        "economy_insufficient_funds",
                        settlement_id.as_str().to_string(),
                        format!(
                            "the treasury of {} cannot pay the tax of {} copper",
                            settlement_id,
                            amount.copper()
                        ),
                    )
                    .with_amount(amount.copper()),
                );
            }
        }
    }
}

/// True when the treasury already paid its tax in the given day.
///
/// The proof of a tax carries the day of the game it belongs to.
fn taxed_today(state: &EngineState, from_account: &str, day: u64) -> bool {
    state.ledger.entries.iter().any(|entry| {
        if entry.from != from_account || !entry.proof.starts_with("tax:") {
            return false;
        }
        entry
            .proof
            .rsplit(':')
            .next()
            .map(|part| part == day.to_string())
            .unwrap_or(false)
    })
}

/// Feeds the market with the local production and consumption and recomputes
/// the prices.
fn update_prices(state: &mut EngineState, _ctx: &mut StepContext, events: &mut Vec<EngineEvent>) {
    let tick = state.engine_tick;
    let mut production: BTreeMap<String, i64> = BTreeMap::new();
    for enterprise in state.enterprises.values() {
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
    let mut consumption: BTreeMap<String, i64> = BTreeMap::new();
    for site in state.constructions.values() {
        for (resource, amount) in site.delivered.iter() {
            *consumption.entry(resource.clone()).or_insert(0) += *amount;
        }
    }
    for (resource, amount) in &production {
        state.market.supply.insert(resource.clone(), *amount);
        if state.market.price_of(resource).is_zero() {
            state.market.ensure_price(resource, DEFAULT_BASE_PRICE);
        }
    }
    for (resource, amount) in &consumption {
        state.market.demand.insert(resource.clone(), *amount);
        if state.market.price_of(resource).is_zero() {
            state.market.ensure_price(resource, DEFAULT_BASE_PRICE);
        }
    }
    let before: BTreeMap<String, Money> = state
        .market
        .prices
        .iter()
        .map(|(resource, price)| (resource.clone(), price.current))
        .collect();
    state.market.recompute(tick);
    for (resource, price) in state.market.prices.iter() {
        let old = before.get(resource).copied().unwrap_or(Money::ZERO);
        if old != price.current {
            events.push(
                EngineEvent::new(
                    tick,
                    "economy_price",
                    resource.clone(),
                    format!(
                        "the price of {} changed from {} to {} copper",
                        resource,
                        old.copper(),
                        price.current.copper()
                    ),
                )
                .with_amount(price.current.copper()),
            );
        }
    }
}

#[cfg(test)]
mod tests {
    use std::collections::{BTreeMap, BTreeSet};

    use crate::domain::economy::{Development, Enterprise, ProductionOrder, ProductionState};
    use crate::domain::npc::{Npc, NpcStatus};
    use crate::domain::world::{NationState, Settlement, SettlementKind};
    use crate::ids::{EnterpriseId, NationId, NpcId, SettlementId};
    use crate::money::Money;
    use crate::plans::Plan;
    use crate::state::{EngineState, TICKS_PER_HOUR};
    use crate::systems::{EngineEvent, StepContext};

    use super::*;

    fn context(game_time: i64) -> StepContext {
        let clock = game_time.max(0) as u64;
        StepContext {
            tick: clock,
            game_time,
            hour: ((clock / TICKS_PER_HOUR) % 24) as u8,
            ticks_per_hour: TICKS_PER_HOUR,
            focus_chunks: BTreeSet::new(),
            include_background: false,
            observations: Vec::new(),
            plans: Vec::new(),
            events: Vec::new(),
        }
    }

    fn enterprise(id: &str, kind: &str) -> Enterprise {
        let mut enterprise = Enterprise::new(EnterpriseId::external(id.to_string()), id, kind);
        enterprise.development = Development::default();
        enterprise.production = ProductionState::default();
        enterprise
    }

    fn worker(id: &str, daily: i64) -> Npc {
        let mut npc = Npc::new(NpcId::external(id.to_string()), id);
        npc.status = NpcStatus::Working;
        npc.wage_per_day = Money::from_copper(daily);
        // The resident really worked one hour: the wage follows the work.
        npc.worked_ticks = TICKS_PER_HOUR;
        npc
    }

    fn settle(id: &str, treasury: i64, rate: f64) -> Settlement {
        let mut settlement = Settlement::new(SettlementId::external(id.to_string()), id, SettlementKind::Village);
        settlement.treasury = Money::from_copper(treasury);
        settlement.tax_rate = rate;
        settlement
    }

    fn wage_plans(ctx: &StepContext) -> Vec<&PayWagePlan> {
        ctx.plans
            .iter()
            .filter_map(|envelope| match &envelope.body {
                Plan::PayWage(plan) => Some(plan),
                _ => None,
            })
            .collect()
    }

    fn tax_plans(ctx: &StepContext) -> Vec<&CollectTaxPlan> {
        ctx.plans
            .iter()
            .filter_map(|envelope| match &envelope.body {
                Plan::CollectTax(plan) => Some(plan),
                _ => None,
            })
            .collect()
    }

    fn has_event(events: &[EngineEvent], kind: &str) -> bool {
        events.iter().any(|event| event.kind == kind)
    }

    #[test]
    fn one_worker_accrues_exactly_one_hour_after_a_full_hour() {
        let mut state = EngineState::default();
        let mut enterprise = enterprise("ent-1", "mine");
        enterprise.workers.push(NpcId::external("npc-1"));
        state
            .enterprises
            .insert(EnterpriseId::external("ent-1".to_string()), enterprise);
        state.npcs.insert(NpcId::external("npc-1"), worker("npc-1", 24));
        let _ = state
            .ledger
            .credit(0, &enterprise_cash_account("ent-1"), Money::from_copper(100), crate::money::MoneyFlow::Production, "fixture");

        state.game_time = TICKS_PER_HOUR as i64;
        let mut ctx = context(state.game_time);
        let events = step(&mut state, &mut ctx);

        let plans = wage_plans(&ctx);
        assert_eq!(plans.len(), 1, "one wage plan is expected: {:?}", ctx.plans);
        assert_eq!(plans[0].amount, Money::from_copper(1));
        assert_eq!(plans[0].arrears, Money::ZERO);
        assert!(plans[0].is_hourly);
        assert_eq!(plans[0].from_account, enterprise_cash_account("ent-1"));
        assert_eq!(plans[0].to_account, resident_account("npc-1"));
        assert!(has_event(&events, "economy_wage"));
        // The coins moved from the cash desk of the enterprise to the resident.
        assert_eq!(state.ledger.balance_of(&enterprise_cash_account("ent-1")), Money::from_copper(99));
        assert_eq!(state.ledger.balance_of(&resident_account("npc-1")), Money::from_copper(1));
        // The engine did not create money.
        assert_eq!(state.ledger.supply, Money::from_copper(100));
        assert!(state.ledger.is_balanced());
    }

    #[test]
    fn a_broke_enterprise_gets_no_wage_plan() {
        let mut state = EngineState::default();
        let mut enterprise = enterprise("ent-1", "mine");
        enterprise.workers.push(NpcId::external("npc-1"));
        state
            .enterprises
            .insert(EnterpriseId::external("ent-1".to_string()), enterprise);
        state.npcs.insert(NpcId::external("npc-1"), worker("npc-1", 24));

        state.game_time = TICKS_PER_HOUR as i64;
        let mut ctx = context(state.game_time);
        let events = step(&mut state, &mut ctx);

        assert!(wage_plans(&ctx).is_empty(), "no wage plan is expected");
        assert!(has_event(&events, "economy_insufficient_funds"));
        // The wage is owed as arrears.
        let npc = state.npcs.get(&NpcId::external("npc-1")).expect("npc");
        assert_eq!(npc.arrears, Money::from_copper(1));
        assert_eq!(state.ledger.supply, Money::ZERO);
    }

    #[test]
    fn the_arrears_are_paid_before_the_current_hour() {
        let mut state = EngineState::default();
        let mut enterprise = enterprise("ent-1", "mine");
        enterprise.workers.push(NpcId::external("npc-1"));
        state
            .enterprises
            .insert(EnterpriseId::external("ent-1".to_string()), enterprise);
        let mut npc = worker("npc-1", 24);
        npc.arrears = Money::from_copper(3);
        state.npcs.insert(NpcId::external("npc-1"), npc);
        let _ = state
            .ledger
            .credit(0, &enterprise_cash_account("ent-1"), Money::from_copper(100), crate::money::MoneyFlow::Production, "fixture");

        state.game_time = TICKS_PER_HOUR as i64;
        let mut ctx = context(state.game_time);
        step(&mut state, &mut ctx);

        let plans = wage_plans(&ctx);
        assert_eq!(plans.len(), 1);
        assert_eq!(plans[0].arrears, Money::from_copper(3));
        assert_eq!(plans[0].amount, Money::from_copper(4));
        let npc = state.npcs.get(&NpcId::external("npc-1")).expect("npc");
        assert_eq!(npc.arrears, Money::ZERO);
    }

    #[test]
    fn a_resident_without_work_earns_no_wage() {
        let mut state = EngineState::default();
        let mut enterprise = enterprise("ent-1", "mine");
        enterprise.workers.push(NpcId::external("npc-1"));
        state
            .enterprises
            .insert(EnterpriseId::external("ent-1".to_string()), enterprise);
        let mut npc = worker("npc-1", 24);
        // The resident did not work: the clock alone pays nothing.
        npc.worked_ticks = 0;
        state.npcs.insert(NpcId::external("npc-1"), npc);
        let _ = state
            .ledger
            .credit(0, &enterprise_cash_account("ent-1"), Money::from_copper(100), crate::money::MoneyFlow::Production, "fixture");

        state.game_time = TICKS_PER_HOUR as i64;
        let mut ctx = context(state.game_time);
        step(&mut state, &mut ctx);

        assert!(wage_plans(&ctx).is_empty(), "an idle resident earns nothing");
        assert_eq!(state.ledger.balance_of(&resident_account("npc-1")), Money::ZERO);
    }

    #[test]
    fn the_wage_follows_the_observed_work() {
        let mut state = EngineState::default();
        let mut enterprise = enterprise("ent-1", "mine");
        enterprise.workers.push(NpcId::external("npc-1"));
        state
            .enterprises
            .insert(EnterpriseId::external("ent-1".to_string()), enterprise);
        let mut npc = worker("npc-1", 24);
        // Three hours of real work in a long shift.
        npc.worked_ticks = 3 * TICKS_PER_HOUR;
        state.npcs.insert(NpcId::external("npc-1"), npc);
        let _ = state
            .ledger
            .credit(0, &enterprise_cash_account("ent-1"), Money::from_copper(100), crate::money::MoneyFlow::Production, "fixture");

        state.game_time = (10 * TICKS_PER_HOUR) as i64;
        let mut ctx = context(state.game_time);
        step(&mut state, &mut ctx);

        let plans = wage_plans(&ctx);
        assert_eq!(plans.len(), 1, "one wage plan is expected");
        // Three hours of the daily rate of 24 copper.
        assert_eq!(plans[0].amount, Money::from_copper(3));
    }

    #[test]
    fn the_wage_of_a_resident_of_the_ledger_of_the_mod_is_not_paid_twice() {
        let mut state = EngineState::default();
        let mut enterprise = enterprise("ent-1", "mine");
        enterprise.workers.push(NpcId::external("npc-1"));
        state
            .enterprises
            .insert(EnterpriseId::external("ent-1".to_string()), enterprise);
        let mut npc = worker("npc-1", 24);
        npc.wage_managed_by_mod = true;
        state.npcs.insert(NpcId::external("npc-1"), npc);
        let _ = state
            .ledger
            .credit(0, &enterprise_cash_account("ent-1"), Money::from_copper(100), crate::money::MoneyFlow::Production, "fixture");

        state.game_time = TICKS_PER_HOUR as i64;
        let mut ctx = context(state.game_time);
        step(&mut state, &mut ctx);

        assert!(wage_plans(&ctx).is_empty(), "the ledger of the mod owns this wage");
        assert_eq!(state.ledger.balance_of(&resident_account("npc-1")), Money::ZERO);
    }

    #[test]
    fn a_full_day_pays_exactly_the_daily_rate() {        let daily = Money::from_copper(30);
        let mut total = Money::ZERO;
        for hour in 0..24u64 {
            total = total + accrued_wage(daily, hour, 1);
        }
        assert_eq!(total, daily);
    }

    #[test]
    fn the_remainder_of_an_hour_is_kept() {
        let mut state = EngineState::default();
        let mut enterprise = enterprise("ent-1", "mine");
        enterprise.workers.push(NpcId::external("npc-1"));
        state
            .enterprises
            .insert(EnterpriseId::external("ent-1".to_string()), enterprise);
        state.npcs.insert(NpcId::external("npc-1"), worker("npc-1", 24));
        let _ = state
            .ledger
            .credit(0, &enterprise_cash_account("ent-1"), Money::from_copper(100), crate::money::MoneyFlow::Production, "fixture");

        // Half an hour: nothing is paid yet.
        state.game_time = (TICKS_PER_HOUR / 2) as i64;
        let mut ctx = context(state.game_time);
        step(&mut state, &mut ctx);
        assert!(wage_plans(&ctx).is_empty());
        let enterprise = state.enterprises.get(&EnterpriseId::external("ent-1".to_string())).expect("enterprise");
        assert_eq!(enterprise.last_wage_tick, 0);

        // The rest of the hour completes it.
        state.game_time = TICKS_PER_HOUR as i64;
        let mut ctx = context(state.game_time);
        step(&mut state, &mut ctx);
        assert_eq!(wage_plans(&ctx).len(), 1);
        let enterprise = state.enterprises.get(&EnterpriseId::external("ent-1".to_string())).expect("enterprise");
        assert_eq!(enterprise.last_wage_tick, TICKS_PER_HOUR);
    }

    #[test]
    fn a_settlement_pays_the_tax_only_when_the_treasury_can_afford_it() {
        let mut state = EngineState::default();
        state.nations.insert(
            NationId::external("nat-1".to_string()),
            NationState::new(NationId::external("nat-1"), "Nation"),
        );
        let mut settlement = settle("set-1", 1000, 0.05);
        settlement.nation = Some(NationId::external("nat-1"));
        state.settlements.insert(SettlementId::external("set-1".to_string()), settlement);
        let _ = state
            .ledger
            .credit(0, &settlement_treasury_account("set-1"), Money::from_copper(1000), crate::money::MoneyFlow::Production, "fixture");

        state.game_time = 10;
        let mut ctx = context(state.game_time);
        let events = step(&mut state, &mut ctx);

        let plans = tax_plans(&ctx);
        assert_eq!(plans.len(), 1, "one tax plan is expected");
        assert_eq!(plans[0].amount, Money::from_copper(50));
        assert_eq!(plans[0].rate, 0.05);
        assert_eq!(plans[0].from_account, settlement_treasury_account("set-1"));
        assert_eq!(plans[0].to_account, nation_treasury_account("nat-1"));
        assert!(has_event(&events, "economy_tax"));
        let nation = state.nations.get(&NationId::external("nat-1".to_string())).expect("nation");
        assert_eq!(nation.income, Money::from_copper(50));
        assert_eq!(state.ledger.balance_of(&nation_treasury_account("nat-1")), Money::from_copper(50));

        // The tax of the same day is not collected twice.
        let mut ctx = context(state.game_time);
        step(&mut state, &mut ctx);
        assert!(tax_plans(&ctx).is_empty());
    }

    #[test]
    fn a_settlement_without_money_pays_no_tax() {
        let mut state = EngineState::default();
        state.nations.insert(
            NationId::external("nat-1".to_string()),
            NationState::new(NationId::external("nat-1"), "Nation"),
        );
        let mut settlement = settle("set-1", 0, 0.05);
        settlement.nation = Some(NationId::external("nat-1"));
        state.settlements.insert(SettlementId::external("set-1".to_string()), settlement);

        state.game_time = 10;
        let mut ctx = context(state.game_time);
        let events = step(&mut state, &mut ctx);

        assert!(tax_plans(&ctx).is_empty(), "no tax plan is expected");
        assert!(!has_event(&events, "economy_tax"));
    }

    #[test]
    fn the_prices_follow_the_local_production() {
        let mut state = EngineState::default();
        let mut enterprise = enterprise("ent-1", "mine");
        enterprise.production.orders.push(ProductionOrder {
            id: "order-1".to_string(),
            resource: "minecraft:iron_ore".to_string(),
            quantity: 100,
            produced: 0,
            assigned: None,
            required_tool: String::new(),
            active: true,
        });
        state
            .enterprises
            .insert(EnterpriseId::external("ent-1".to_string()), enterprise);

        state.game_time = 5;
        let mut ctx = context(state.game_time);
        let events = step(&mut state, &mut ctx);

        assert_eq!(state.market.supply.get("minecraft:iron_ore"), Some(&100));
        assert!(state.market.price_of("minecraft:iron_ore").copper() >= 1);
        assert!(has_event(&events, "economy_price"));
        let history: Vec<String> = state
            .market
            .history
            .iter()
            .map(|point| point.resource.clone())
            .collect();
        assert!(history.contains(&"minecraft:iron_ore".to_string()));
    }

    #[test]
    fn the_nation_counts_the_wages_it_pays() {
        let mut state = EngineState::default();
        state.nations.insert(
            NationId::external("nat-1".to_string()),
            NationState::new(NationId::external("nat-1"), "Nation"),
        );
        let mut enterprise = enterprise("ent-1", "mine");
        enterprise.nation = Some(NationId::external("nat-1"));
        enterprise.workers.push(NpcId::external("npc-1"));
        state
            .enterprises
            .insert(EnterpriseId::external("ent-1".to_string()), enterprise);
        state.npcs.insert(NpcId::external("npc-1"), worker("npc-1", 24));
        let _ = state
            .ledger
            .credit(0, &enterprise_cash_account("ent-1"), Money::from_copper(100), crate::money::MoneyFlow::Production, "fixture");

        state.game_time = TICKS_PER_HOUR as i64;
        let mut ctx = context(state.game_time);
        step(&mut state, &mut ctx);

        let nation = state.nations.get(&NationId::external("nat-1".to_string())).expect("nation");
        assert_eq!(nation.expenses, Money::from_copper(1));
        assert_eq!(nation.income, Money::ZERO);
    }

    #[test]
    fn the_accounts_are_stable() {
        let mut names: BTreeMap<&str, String> = BTreeMap::new();
        names.insert("enterprise", enterprise_cash_account("ent-1"));
        names.insert("resident", resident_account("npc-1"));
        names.insert("settlement", settlement_treasury_account("set-1"));
        names.insert("nation", nation_treasury_account("nat-1"));
        names.insert("bank", bank_reserve_account("bank-1"));
        assert_eq!(names["enterprise"], "enterprise:ent-1:cash");
        assert_eq!(names["resident"], "npc:npc-1");
        assert_eq!(names["settlement"], "settlement:set-1:treasury");
        assert_eq!(names["nation"], "nation:nat-1:treasury");
        assert_eq!(names["bank"], "bank:bank-1:reserve");
    }
}
