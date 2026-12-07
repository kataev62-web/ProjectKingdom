//! States: governance, treasury, taxes, diplomacy.
//!
//! The nation subsystem decides the rate of the taxes and keeps the
//! diplomacy of the states:
//!
//!   * the treasury of a state lives in `nation.treasury`, the matching
//!     ledger account is `nation:<id>:treasury`; the subsystem only reads it,
//!     the economy and bank subsystems own the money;
//!   * the tax rate of a state is the base rate of the state, moved towards
//!     the rate the state can justify: a rich treasury raises it, a war
//!     raises it as well (a state at war taxes its citizens to pay for the
//!     war), a law may shift it. The rate never leaves the interval
//!     `0.0 ..= 0.2` and it is applied to every settlement of the state;
//!   * the relations drift slowly back to neutral as long as there is no
//!     conflict.

use std::collections::BTreeSet;

use crate::domain::world::{NationState, RelationKind, SettlementKind};
use crate::ids::{NationId, SettlementId};
use crate::money::Money;
use crate::state::EngineState;
use crate::systems::{EngineEvent, StepContext, SubsystemInfo};

/// Static description of the subsystem.
pub const INFO: SubsystemInfo = SubsystemInfo {
    id: "nation",
    order: 88,
    title: "States: governance, treasury, taxes, diplomacy",
    depends_on: &["economy", "settlement"],
};

/// Lowest tax rate a state may use.
pub const MIN_TAX_RATE: f64 = 0.0;

/// Highest tax rate a state may use.
pub const MAX_TAX_RATE: f64 = 0.2;

/// Rate a state starts with.
const DEFAULT_TAX_RATE: f64 = 0.05;

/// Share of the distance to the justified rate that is taken per step.
const TAX_REVERSION: f64 = 0.5;

/// Surcharge a state at war adds to its rate, per war.
const WAR_SURCHARGE: f64 = 0.01;

/// Trust a relation loses per step towards neutrality.
const TRUST_DRIFT: f64 = 0.05;

/// Runs one planning step of the subsystem.
pub fn step(state: &mut EngineState, ctx: &mut StepContext) -> Vec<EngineEvent> {
    let mut events = Vec::new();
    events.extend(drift_diplomacy(state, ctx));
    events.extend(recalculate_taxes(state, ctx));
    events
}

/// Ledger account of the treasury of a state.
pub fn treasury_account(nation: &NationId) -> String {
    format!("nation:{}:treasury", nation.as_str())
}

/// Treasury of a state: the ledger account when it is known, otherwise the
/// amount the world reported.
fn treasury_of(state: &EngineState, nation: &NationState) -> Money {
    if nation.world_authority {
        return nation.capital.as_ref().map(|id| state.ledger.balance_of(&format!("settlement:{}:treasury", id.as_str()))).unwrap_or(Money::ZERO);
    }
    let account = treasury_account(&nation.id);
    if state.ledger.balances.contains_key(&account) {
        state.ledger.balance_of(&account)
    } else {
        nation.treasury
    }
}

/// Level of the treasury of a state, derived from the amount of money.
fn treasury_level(amount: Money) -> u32 {
    let copper = amount.copper();
    if copper >= 100_000 {
        3
    } else if copper >= 10_000 {
        2
    } else if copper >= 1_000 {
        1
    } else {
        0
    }
}

/// Effect the tax laws of a state have on its rate.
fn tax_law_effect(nation: &NationState) -> f64 {
    nation
        .laws
        .values()
        .filter(|law| {
            law.id.to_lowercase().contains("tax") || law.name.to_lowercase().contains("tax")
        })
        .map(|law| law.effect)
        .sum()
}

/// Settlements that belong to a state.
fn settlements_of(state: &EngineState, nation: &NationState) -> Vec<SettlementId> {
    let mut settlements: BTreeSet<SettlementId> = nation.settlements.iter().cloned().collect();
    for (id, settlement) in &state.settlements {
        if settlement.nation.as_ref() == Some(&nation.id) {
            settlements.insert(id.clone());
        }
    }
    settlements.into_iter().collect()
}

/// Moves the relations of the states back towards neutrality.
fn drift_diplomacy(state: &mut EngineState, ctx: &StepContext) -> Vec<EngineEvent> {
    let nation_ids: Vec<NationId> = state.nations.keys().cloned().collect();
    let mut events = Vec::new();
    for nation_id in nation_ids {
        let Some(nation) = state.nations.get(&nation_id) else { continue };
        if nation.world_authority { continue; }
        let other_ids: Vec<NationId> = nation.diplomacy.keys().cloned().collect();
        for other_id in other_ids {
            let Some(nation) = state.nations.get_mut(&nation_id) else { break };
            let Some(relation) = nation.diplomacy.get_mut(&other_id) else { continue };
            let before = (relation.kind, relation.trust);
            match relation.kind {
                RelationKind::War => {
                    if relation.trust > -1.0 {
                        relation.trust = (relation.trust - TRUST_DRIFT).max(-1.0);
                    }
                }
                RelationKind::Trade | RelationKind::Alliance => {
                    relation.trust = towards_zero(relation.trust);
                    if relation.trust == 0.0 && relation.kind != RelationKind::Neutral {
                        relation.kind = RelationKind::Neutral;
                        relation.since_tick = ctx.tick;
                    }
                }
                RelationKind::Neutral | RelationKind::Armistice | RelationKind::Vassal => {
                    relation.trust = towards_zero(relation.trust);
                }
            }
            let after = (relation.kind, relation.trust);
            if before != after {
                events.push(
                    EngineEvent::new(
                        ctx.tick,
                        "nation_diplomacy",
                        nation_id.as_str(),
                        format!(
                            "{} {:?} -> {:?} (trust {:.2})",
                            other_id.as_str(),
                            before.0,
                            after.0,
                            after.1
                        ),
                    )
                    .with_amount((after.1 * 100.0) as i64),
                );
            }
        }
    }
    events
}

/// Moves a trust value one step towards zero.
fn towards_zero(trust: f64) -> f64 {
    if trust > 0.0 {
        (trust - TRUST_DRIFT).max(0.0)
    } else if trust < 0.0 {
        (trust + TRUST_DRIFT).min(0.0)
    } else {
        0.0
    }
}

/// Recalculates the tax rate of the states and applies it to their settlements.
fn recalculate_taxes(state: &mut EngineState, ctx: &StepContext) -> Vec<EngineEvent> {
    let nation_ids: Vec<NationId> = state.nations.keys().cloned().collect();
    let mut events = Vec::new();
    for nation_id in nation_ids {
        let Some(nation) = state.nations.get(&nation_id) else { continue };
        if nation.world_authority {
            let rate = nation.tax_rate;
            let settlements = settlements_of(state, nation);
            for id in settlements { if let Some(settlement) = state.settlements.get_mut(&id) { settlement.tax_rate = rate; } }
            continue;
        }
        let wars = nation
            .diplomacy
            .values()
            .filter(|relation| relation.kind == RelationKind::War)
            .count() as f64;
        let treasury = treasury_of(state, nation);
        let bonus = treasury_level(treasury).saturating_sub(1) as f64 * 0.01;
        let target = (DEFAULT_TAX_RATE + bonus + wars * WAR_SURCHARGE + tax_law_effect(nation))
            .clamp(MIN_TAX_RATE, MAX_TAX_RATE);
        let base = nation.tax_rate.clamp(MIN_TAX_RATE, MAX_TAX_RATE);
        let rate = (base + (target - base) * TAX_REVERSION).clamp(MIN_TAX_RATE, MAX_TAX_RATE);
        let settlements = settlements_of(state, nation);
        if let Some(nation) = state.nations.get_mut(&nation_id) {
            nation.tax_rate = rate;
        }
        for settlement_id in &settlements {
            if let Some(settlement) = state.settlements.get_mut(settlement_id) {
                settlement.tax_rate = rate;
            }
        }
        events.push(
            EngineEvent::new(
                ctx.tick,
                "nation_tax",
                nation_id.as_str(),
                format!(
                    "rate={:.3} treasury={} wars={} settlements={}",
                    rate,
                    treasury.copper(),
                    wars,
                    settlements.len()
                ),
            )
            .with_amount((rate * 1000.0).round() as i64),
        );
    }
    events
}

/// Rate a state applies to its settlements.
pub fn tax_rate_of(state: &EngineState, nation: &NationId) -> f64 {
    state
        .nations
        .get(nation)
        .map(|nation| nation.tax_rate.clamp(MIN_TAX_RATE, MAX_TAX_RATE))
        .unwrap_or(DEFAULT_TAX_RATE)
}

/// Rank of the biggest settlement of a state.
pub fn capital_rank(state: &EngineState, nation: &NationId) -> SettlementKind {
    state
        .nations
        .get(nation)
        .and_then(|nation| {
            nation
                .settlements
                .iter()
                .filter_map(|id| state.settlements.get(id))
                .map(|settlement| settlement.kind)
                .max_by_key(|kind| kind.rank_index())
        })
        .unwrap_or(SettlementKind::Hamlet)
}

#[cfg(test)]
mod tests {
    use std::collections::BTreeSet;

    use super::*;
    use crate::domain::world::{Relation, Settlement};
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

    fn nation(id: &str, settlements: &[&str]) -> NationState {
        let mut nation = NationState::new(NationId::external(id), id);
        nation.settlements = settlements.iter().map(|value| SettlementId::external(*value)).collect();
        nation
    }

    fn settlement(id: &str, nation: &str) -> Settlement {
        let mut settlement = Settlement::new(SettlementId::external(id), id, SettlementKind::Village);
        settlement.nation = Some(NationId::external(nation));
        settlement
    }

    #[test]
    fn the_tax_rate_stays_within_the_limits_and_is_applied_to_the_settlements() {
        let mut state = EngineState::default();
        let mut state_nation = nation("nat-1", &["set-1"]);
        state_nation.tax_rate = 0.5;
        state.nations.insert(NationId::external("nat-1"), state_nation);
        state
            .settlements
            .insert(SettlementId::external("set-1"), settlement("set-1", "nat-1"));

        let mut ctx = context(1);
        let events = step(&mut state, &mut ctx);

        let nation = state.nations.get(&NationId::external("nat-1")).expect("nation");
        assert!(nation.tax_rate >= MIN_TAX_RATE && nation.tax_rate <= MAX_TAX_RATE);
        let settlement = state.settlements.get(&SettlementId::external("set-1")).expect("settlement");
        assert_eq!(settlement.tax_rate, nation.tax_rate);
        assert!(events.iter().any(|event| event.kind == "nation_tax"));
    }

    #[test]
    fn world_state_treaties_and_rate_are_authoritative() {
        let mut state = EngineState::default();
        let mut n = nation("nat-1", &["set-1"]);
        n.world_authority = true;
        n.capital = Some(SettlementId::external("set-1"));
        n.tax_rate = 0.0;
        n.diplomacy.insert(NationId::external("nat-2"),
            Relation { kind: RelationKind::Alliance, since_tick: 0, trust: 0.0 });
        state.nations.insert(NationId::external("nat-1"), n);
        state.settlements.insert(SettlementId::external("set-1"), settlement("set-1", "nat-1"));
        let mut ctx = context(1);
        step(&mut state, &mut ctx);
        let n = state.nations.get(&NationId::external("nat-1")).unwrap();
        assert_eq!(n.tax_rate, 0.0);
        assert_eq!(n.diplomacy.get(&NationId::external("nat-2")).unwrap().kind, RelationKind::Alliance);
        assert_eq!(state.settlements.get(&SettlementId::external("set-1")).unwrap().tax_rate, 0.0);
    }

    #[test]
    fn a_war_raises_the_rate() {
        let mut state = EngineState::default();
        let mut peaceful = nation("nat-1", &["set-1"]);
        peaceful.treasury = Money::from_copper(1_000);
        let mut warlike = nation("nat-2", &["set-2"]);
        warlike.treasury = Money::from_copper(1_000);
        warlike.diplomacy.insert(
            NationId::external("nat-1"),
            Relation { kind: RelationKind::War, since_tick: 0, trust: -0.5 },
        );
        state.nations.insert(NationId::external("nat-1"), peaceful);
        state.nations.insert(NationId::external("nat-2"), warlike);

        let mut ctx = context(1);
        step(&mut state, &mut ctx);

        let peaceful_rate = state.nations.get(&NationId::external("nat-1")).expect("nation").tax_rate;
        let war_rate = state.nations.get(&NationId::external("nat-2")).expect("nation").tax_rate;
        assert!(war_rate > peaceful_rate, "a war raises the rate of the state");
        assert!(war_rate > DEFAULT_TAX_RATE);
    }

    #[test]
    fn the_diplomacy_drifts_back_to_neutral() {
        let mut state = EngineState::default();
        let mut state_nation = nation("nat-1", &[]);
        state_nation.diplomacy.insert(
            NationId::external("nat-2"),
            Relation { kind: RelationKind::Trade, since_tick: 0, trust: 0.2 },
        );
        state.nations.insert(NationId::external("nat-1"), state_nation);
        state.nations.insert(NationId::external("nat-2"), nation("nat-2", &[]));

        let mut ctx = context(1);
        let mut events = Vec::new();
        for _ in 0..8 {
            events.extend(step(&mut state, &mut ctx));
            ctx.tick += 1;
        }

        let relation = state
            .nations
            .get(&NationId::external("nat-1"))
            .expect("nation")
            .diplomacy
            .get(&NationId::external("nat-2"))
            .expect("relation");
        assert_eq!(relation.kind, RelationKind::Neutral);
        assert_eq!(relation.trust, 0.0);
        assert!(events.iter().any(|event| event.kind == "nation_diplomacy"));
    }

    #[test]
    fn a_tax_law_shifts_the_rate() {
        let mut state = EngineState::default();
        let mut state_nation = nation("nat-1", &["set-1"]);
        state_nation.laws.insert(
            "tax_tithe".to_string(),
            crate::domain::world::Law {
                id: "tax_tithe".to_string(),
                name: "Tithe".to_string(),
                effect: 0.05,
                enacted_tick: 0,
            },
        );
        state.nations.insert(NationId::external("nat-1"), state_nation);
        state
            .settlements
            .insert(SettlementId::external("set-1"), settlement("set-1", "nat-1"));

        let mut ctx = context(1);
        step(&mut state, &mut ctx);

        let nation = state.nations.get(&NationId::external("nat-1")).expect("nation");
        assert!(nation.tax_rate > DEFAULT_TAX_RATE, "the law raises the rate");
        assert!(nation.tax_rate <= MAX_TAX_RATE);
    }

    #[test]
    fn the_treasury_is_read_from_the_ledger_account() {
        let mut state = EngineState::default();
        let mut state_nation = nation("nat-1", &[]);
        state_nation.treasury = Money::from_copper(10);
        state.nations.insert(NationId::external("nat-1"), state_nation);
        state
            .ledger
            .balances
            .insert(treasury_account(&NationId::external("nat-1")), Money::from_copper(100_000));

        let nation = state.nations.get(&NationId::external("nat-1")).expect("nation");
        assert_eq!(treasury_of(&state, nation), Money::from_copper(100_000));
        assert_eq!(treasury_level(Money::from_copper(100_000)), 3);
    }
}
