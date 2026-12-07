//! Population: households, births, growing up, inheritance.
//!
//! The subsystem keeps the demography of the kingdom in sync:
//!   * the residents grow older with the passing game days, using the same
//!     convention as the Java mod (one year is 24 Minecraft days);
//!   * the households aggregate the wages of their members and report the loss
//!     of their food stock;
//!   * a household with two adults, food and a passed cooldown plans the
//!     birth of a newborn: the engine consumes one item of the food stock and
//!     reports the birth, the Java mod creates the resident;
//!   * the wealth of a household whose resident died moves to the surviving
//!     adults - the engine never mints coins, it only moves what the
//!     household already owns.
//!
//! The engine works on the world clock only (`ctx.game_time`): it never
//! assumes how fast the server runs.

use std::collections::{BTreeMap, BTreeSet};

use crate::domain::npc::{Household, Npc};
use crate::ids::{HouseholdId, NpcId};
use crate::money::Money;
use crate::observations::Observation;
use crate::resources::ResourceVec;
use crate::state::{EngineState, TICKS_PER_DAY};
use crate::systems::{EngineEvent, StepContext, SubsystemInfo};

pub const INFO: SubsystemInfo = SubsystemInfo {
    id: "population",
    order: 10,
    title: "Population: households, births, growing up, inheritance",
    depends_on: &[],
};

/// Number of Minecraft days that make one year (the convention of the Java mod).
const DAYS_PER_YEAR: u64 = 24;
/// Maximum number of days a resident ages in a single pass: after a long
/// outage the Java mod reports the age again and overrules the engine.
const MAX_AGING_DAYS: u64 = 30;
/// Resources a household needs to feed a newborn.
const BIRTH_FOOD: [&str; 3] = ["minecraft:wheat", "minecraft:beef", "minecraft:carrots"];
/// Ticks between two births of the same household.
const BIRTH_COOLDOWN_TICKS: u64 = DAYS_PER_YEAR * TICKS_PER_DAY;
/// Hunger below which a household reports the loss of its food stock.
const HUNGER_THRESHOLD: f32 = 0.5;
/// Age at which a resident becomes an adult.
const ADULT_AGE: u32 = 16;

/// The income of a household: the sum of the daily wages of its members.
fn income_of(household: &Household, npcs: &BTreeMap<NpcId, Npc>) -> Money {
    household
        .members
        .iter()
        .filter_map(|member| npcs.get(member))
        .map(|npc| npc.wage_per_day)
        .fold(Money::ZERO, |sum, wage| sum + wage)
}

/// True when a member of the household is hungry.
fn is_hungry(household: &Household, npcs: &BTreeMap<NpcId, Npc>) -> bool {
    household
        .members
        .iter()
        .filter_map(|member| npcs.get(member))
        .any(|npc| npc.is_alive() && npc.needs.hunger < HUNGER_THRESHOLD)
}

/// The adults of a household that survived the death of their companion.
fn survivors_of(household: &Household, npcs: &BTreeMap<NpcId, Npc>) -> Vec<NpcId> {
    household
        .members
        .iter()
        .filter_map(|member| {
            npcs
                .get(member)
                .filter(|npc| npc.is_alive() && !npc.is_child())
                .map(|_| member.clone())
        })
        .collect()
}

/// The food a household can offer for a newborn.
fn birth_food(food: &ResourceVec) -> Option<String> {
    BIRTH_FOOD
        .iter()
        .find(|resource| food.get(resource) >= 1)
        .map(|resource| (*resource).to_string())
}

/// Runs one planning step of the subsystem.
pub fn step(state: &mut EngineState, ctx: &mut StepContext) -> Vec<EngineEvent> {
    let mut events = Vec::new();

    // The world clock: the day of the last pass is kept in the state, so the
    // engine knows how many days passed since then.
    let current_day = ctx.game_time.div_euclid(TICKS_PER_DAY as i64);
    let elapsed_days = (current_day - state.game_day as i64).max(0) as u64;
    state.game_day = current_day as i32;
    let elapsed_ticks = elapsed_days.saturating_mul(TICKS_PER_DAY);
    let years = (elapsed_days.min(MAX_AGING_DAYS) / DAYS_PER_YEAR) as u32;

    // The residents the Java mod reported in this round carry the age it
    // observed: only the other ones age.
    let observed: BTreeSet<String> = ctx
        .observations
        .iter()
        .filter_map(|observation| match observation {
            Observation::Npc(npc) => Some(npc.npc_id.clone()),
            _ => None,
        })
        .collect();

    // 1. The residents grow older.
    let residents: Vec<NpcId> = state.npcs.keys().cloned().collect();
    for id in residents {
        let Some(npc) = state.npcs.get_mut(&id) else { continue };
        if !npc.is_alive() || observed.contains(npc.id.as_str()) {
            continue;
        }
        let before = npc.age_years;
        npc.age_years = npc.age_years.saturating_add(years);
        if npc.age_years == before {
            continue;
        }
        events.push(EngineEvent::new(
            ctx.tick,
            "population_aging",
            npc.id.as_str(),
            format!("{} -> {}", before, npc.age_years),
        ));
        if before < ADULT_AGE && npc.age_years >= ADULT_AGE {
            events.push(EngineEvent::new(
                ctx.tick,
                "population_growing_up",
                npc.id.as_str(),
                format!("grew up at {} years", npc.age_years),
            ));
        }
    }

    // 2. The households: income, food and births.
    let households: Vec<HouseholdId> = state.households.keys().cloned().collect();
    for household_id in households {
        let (income, adults, hungry, has_food, cooldown) = {
            let Some(household) = state.households.get(&household_id) else { continue };
            (
                income_of(household, &state.npcs),
                household.adults(&state.npcs),
                is_hungry(household, &state.npcs),
                !household.food.is_empty(),
                household.birth_cooldown,
            )
        };

        let Some(household) = state.households.get_mut(&household_id) else { continue };
        household.income = income;
        household.birth_cooldown = cooldown.saturating_sub(elapsed_ticks);
        if !has_food && hungry {
            events.push(EngineEvent::new(
                ctx.tick,
                "household_food",
                household_id.as_str(),
                "the household has no food left",
            ));
        }
        if adults >= 2 && household.birth_cooldown == 0 {
            if let Some(resource) = birth_food(&household.food) {
                // The food leaves the stock of the household, the Java mod
                // creates the resident.
                household.food.add_amount(resource.clone(), -1);
                household.birth_cooldown = BIRTH_COOLDOWN_TICKS;
                events.push(
                    EngineEvent::new(
                        ctx.tick,
                        "population_birth",
                        household_id.as_str(),
                        format!("a newborn is expected (food={})", resource),
                    )
                    .with_amount(1),
                );
            }
        }
    }

    // 3. The residents that died leave their wealth to the family.
    let dead: Vec<(String, Option<String>)> = ctx
        .observations
        .iter()
        .filter_map(|observation| match observation {
            Observation::Npc(npc) if npc.state.eq_ignore_ascii_case("dead") => {
                Some((npc.npc_id.clone(), npc.household_id.clone()))
            }
            _ => None,
        })
        .collect();

    for (npc_id, household_id) in dead {
        let household_id = household_id.map(HouseholdId::external).or_else(|| {
            state
                .npcs
                .get(&NpcId::external(npc_id.clone()))
                .and_then(|npc| npc.household.clone())
        });
        let Some(household_id) = household_id else { continue };
        let (wealth, survivors) = {
            let Some(household) = state.households.get(&household_id) else { continue };
            (household.wealth, survivors_of(household, &state.npcs))
        };
        if wealth.is_zero() || survivors.is_empty() {
            // Without a survivor the wealth stays where it is, the engine
            // never destroys coins.
            continue;
        }
        let shares = wealth.split(survivors.len() as u32);
        for (member, share) in survivors.iter().zip(shares.iter()) {
            if let Some(npc) = state.npcs.get_mut(member) {
                npc.balance = npc.balance + *share;
            }
        }
        if let Some(household) = state.households.get_mut(&household_id) {
            household.wealth = Money::ZERO;
        }
        events.push(
            EngineEvent::new(
                ctx.tick,
                "population_inheritance",
                npc_id,
                format!("{} copper to {} survivors", wealth.copper(), survivors.len()),
            )
            .with_amount(wealth.copper()),
        );
    }

    events
}

#[cfg(test)]
mod tests {
    use crate::domain::npc::{Gender, NpcStatus};
    use crate::observations::NpcObservation;
    use crate::state::TICKS_PER_HOUR;

    use super::*;

    fn context(game_time: i64) -> StepContext {
        StepContext {
            tick: 11,
            game_time,
            hour: (game_time.rem_euclid(TICKS_PER_HOUR as i64) as u8).min(23),
            ticks_per_hour: TICKS_PER_HOUR,
            focus_chunks: BTreeSet::new(),
            include_background: false,
            observations: Vec::new(),
            plans: Vec::new(),
            events: Vec::new(),
        }
    }

    fn adult(id: &str, household: &str) -> Npc {
        let mut npc = Npc::new(NpcId::external(id.to_string()), id.to_string());
        npc.gender = Gender::Female;
        npc.age_years = 30;
        npc.household = Some(HouseholdId::external(household.to_string()));
        npc.status = NpcStatus::Idle;
        npc
    }

    fn household(id: &str, members: Vec<&str>, food: ResourceVec) -> Household {
        Household {
            id: HouseholdId::external(id.to_string()),
            name: id.to_string(),
            settlement: None,
            nation: None,
            members: members
                .iter()
                .map(|member| NpcId::external((*member).to_string()))
                .collect(),
            food,
            income: Money::ZERO,
            wealth: Money::ZERO,
            birth_cooldown: 0,
        }
    }

    #[test]
    fn the_aging_advances_the_age() {
        let mut state = EngineState::default();
        let mut npc = adult("npc-1", "house-1");
        npc.age_years = 20;
        state.npcs.insert(NpcId::external("npc-1".to_string()), npc);

        // 24 Minecraft days are one year.
        let mut ctx = context(24 * TICKS_PER_DAY as i64);
        let events = step(&mut state, &mut ctx);

        assert_eq!(state.npcs[&NpcId::external("npc-1".to_string())].age_years, 21);
        assert!(events.iter().any(|event| event.kind == "population_aging"));
    }

    #[test]
    fn a_household_with_food_and_two_adults_has_a_birth() {
        let mut state = EngineState::default();
        state.npcs.insert(NpcId::external("npc-1".to_string()), adult("npc-1", "house-1"));
        state.npcs.insert(NpcId::external("npc-2".to_string()), adult("npc-2", "house-1"));
        state.households.insert(
            HouseholdId::external("house-1".to_string()),
            household("house-1", vec!["npc-1", "npc-2"], ResourceVec::single("minecraft:wheat", 3)),
        );

        let mut ctx = context(0);
        let events = step(&mut state, &mut ctx);

        let birth = events
            .iter()
            .find(|event| event.kind == "population_birth")
            .expect("the household must have a newborn");
        assert_eq!(birth.subject, "house-1");
        // Exactly one item of the food stock is consumed.
        assert_eq!(state.households[&HouseholdId::external("house-1".to_string())].food.get("minecraft:wheat"), 2);
    }

    #[test]
    fn a_household_without_adults_has_no_birth() {
        let mut state = EngineState::default();
        state.npcs.insert(NpcId::external("npc-1".to_string()), adult("npc-1", "house-1"));
        state.households.insert(
            HouseholdId::external("house-1".to_string()),
            household("house-1", vec!["npc-1"], ResourceVec::single("minecraft:wheat", 3)),
        );

        let mut ctx = context(0);
        let events = step(&mut state, &mut ctx);

        assert!(!events.iter().any(|event| event.kind == "population_birth"));
        assert_eq!(state.households[&HouseholdId::external("house-1".to_string())].food.get("minecraft:wheat"), 3);
    }

    #[test]
    fn the_wealth_of_a_dead_resident_goes_to_the_survivors() {
        let mut state = EngineState::default();
        state.npcs.insert(NpcId::external("npc-1".to_string()), adult("npc-1", "house-1"));
        state.npcs.insert(NpcId::external("npc-2".to_string()), adult("npc-2", "house-1"));
        let mut dead = adult("npc-3", "house-1");
        dead.status = NpcStatus::Dead;
        state.npcs.insert(NpcId::external("npc-3".to_string()), dead);
        let mut family = household("house-1", vec!["npc-1", "npc-2", "npc-3"], ResourceVec::new());
        family.wealth = Money::from_copper(100);
        state.households.insert(HouseholdId::external("house-1".to_string()), family);

        let mut ctx = context(0);
        ctx.observations.push(Observation::Npc(NpcObservation {
            npc_id: "npc-3".to_string(),
            name: "npc-3".to_string(),
            gender: "male".to_string(),
            age_years: 30,
            household_id: Some("house-1".to_string()),
            profession: None,
            enterprise_id: None,
            workplace_id: None,
            settlement_id: None,
            state: "dead".to_string(),
            health: 0.0,
            hunger: 1.0,
            rest: 1.0,
            social: 1.0,
            safety: 1.0,
            location: None,
            carried: ResourceVec::new(),
            wage_per_day: 0,
            worked_ticks: 0,
            wage_managed_by_mod: false,
        }));
        let events = step(&mut state, &mut ctx);

        let inheritance = events
            .iter()
            .find(|event| event.kind == "population_inheritance")
            .expect("the family must inherit the wealth");
        assert_eq!(inheritance.subject, "npc-3");
        assert_eq!(inheritance.amount, 100);
        // The wealth is shared by the two surviving adults.
        assert_eq!(state.npcs[&NpcId::external("npc-1".to_string())].balance, Money::from_copper(50));
        assert_eq!(state.npcs[&NpcId::external("npc-2".to_string())].balance, Money::from_copper(50));
        assert!(state.households[&HouseholdId::external("house-1".to_string())].wealth.is_zero());
    }

    #[test]
    fn a_household_without_food_reports_the_loss() {
        let mut state = EngineState::default();
        let mut hungry = adult("npc-1", "house-1");
        hungry.needs.hunger = 0.1;
        state.npcs.insert(NpcId::external("npc-1".to_string()), hungry);
        state.households.insert(
            HouseholdId::external("house-1".to_string()),
            household("house-1", vec!["npc-1"], ResourceVec::new()),
        );

        let mut ctx = context(0);
        let events = step(&mut state, &mut ctx);

        assert!(events.iter().any(|event| event.kind == "household_food"));
    }
}
