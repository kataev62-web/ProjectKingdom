//! NPC: needs, character, abilities, schedule, decisions.
//!
//! The subsystem simulates the private life of the residents:
//!   * the needs decay with the passing time and the personal schedule
//!     restores what the current activity provides (sleep restores the rest,
//!     socializing restores the company);
//!   * an idle resident decides what to do when one of its needs asks for
//!     attention - it sleeps, eats, socializes or looks for work;
//!   * the character grows through the work: the resident learns its trade and
//!     the traits drift a little, always inside `0.0 ..= 1.0`.
//!
//! Every meaningful decision is reported as an event. The subsystem never
//! creates resources and never touches money: it plans and reports only, the
//! Java mod owns the world.

use crate::domain::npc::{Activity, Needs, NpcStatus, ProfessionKind};
use crate::ids::NpcId;
use crate::state::EngineState;
use crate::systems::{EngineEvent, StepContext, SubsystemInfo};

pub const INFO: SubsystemInfo = SubsystemInfo {
    id: "npc",
    order: 20,
    title: "NPC: needs, character, abilities, schedule, decisions",
    depends_on: &["population"],
};

/// Satisfaction below which a need becomes urgent and the resident acts.
pub(crate) const NEED_THRESHOLD: f32 = 0.35;
/// Minimum hunger a resident needs to be able to work.
pub(crate) const MIN_WORK_HUNGER: f32 = 0.2;
/// Minimum rest a resident needs to be able to work.
pub(crate) const MIN_WORK_REST: f32 = 0.2;
/// Rest restored by one hour of sleep.
const SLEEP_REST_GAIN: f32 = 0.15;
/// Rest restored by one hour of rest.
const REST_REST_GAIN: f32 = 0.05;
/// Social satisfaction restored by one hour of socializing.
const SOCIAL_GAIN: f32 = 0.08;
/// Skill gained by one hour of work.
const SKILL_GAIN: f32 = 0.004;
/// Drift of a trait after one hour of the matching activity.
const TRAIT_DRIFT: f32 = 0.001;

/// Stable key of a profession kind inside the abilities of a resident.
/// The professions subsystem scores the candidates with the same key.
pub(crate) fn skill_key(kind: ProfessionKind) -> &'static str {
    match kind {
        ProfessionKind::Miner => "miner",
        ProfessionKind::Lumberjack => "lumberjack",
        ProfessionKind::Farmer => "farmer",
        ProfessionKind::Smith => "smith",
        ProfessionKind::Merchant => "merchant",
        ProfessionKind::Builder => "builder",
        ProfessionKind::Hauler => "hauler",
        ProfessionKind::Sailor => "sailor",
        ProfessionKind::Banker => "banker",
        ProfessionKind::Governor => "governor",
        ProfessionKind::Child => "child",
        ProfessionKind::Other => "other",
    }
}

/// Deterministic salt of a resident id (FNV-1a). The salt never depends on
/// the tick, so the roll of a resident only depends on its identity and on the
/// tick of the state.
fn salt_of(id: &str) -> u64 {
    let mut hash: u64 = 0xcbf2_9ce4_8422_2325;
    for byte in id.as_bytes() {
        hash ^= *byte as u64;
        hash = hash.wrapping_mul(0x0000_0100_0000_01b3);
    }
    hash
}

/// The decision of a resident whose needs ask for attention.
///
/// The most urgent need wins. When two needs are equally urgent the tie is
/// broken with the deterministic roll of the tick, never with a global random
/// generator.
fn decide(needs: &Needs, roll: f64) -> Option<&'static str> {
    let candidates: [(&'static str, f32); 4] = [
        ("sleep", needs.rest),
        ("eat", needs.hunger),
        ("socialize", needs.social),
        ("seek_safety", needs.safety),
    ];
    let urgent: Vec<(&'static str, f32)> = candidates
        .iter()
        .copied()
        .filter(|(_, value)| *value < NEED_THRESHOLD)
        .collect();
    if urgent.is_empty() {
        // Nothing is urgent: the resident looks for work.
        return Some("seek_work");
    }
    let lowest = urgent.iter().map(|(_, value)| *value).fold(f32::MAX, f32::min);
    let tied: Vec<&'static str> = urgent
        .iter()
        .filter(|(_, value)| (*value - lowest).abs() < f32::EPSILON)
        .map(|(kind, _)| *kind)
        .collect();
    if tied.len() == 1 {
        return Some(tied[0]);
    }
    let index = ((roll * tied.len() as f64) as usize).min(tied.len() - 1);
    Some(tied[index])
}

/// The skill a resident improves while working: the skill of its profession,
/// or the skill of its enterprise when the profession is unknown.
fn work_skill_key(state: &EngineState, npc: &crate::domain::npc::Npc) -> Option<&'static str> {
    if let Some(profession) = npc.profession.as_ref() {
        let kind = match state.professions.get(profession) {
            Some(definition) => definition.kind,
            None => ProfessionKind::from_id(profession),
        };
        if kind != ProfessionKind::Other {
            return Some(skill_key(kind));
        }
    }
    npc.enterprise
        .as_ref()
        .and_then(|enterprise| state.enterprises.get(enterprise))
        .map(|enterprise| skill_key(enterprise.profession_kind()))
}

/// Runs one planning step of the subsystem.
pub fn step(state: &mut EngineState, ctx: &mut StepContext) -> Vec<EngineEvent> {
    let mut events = Vec::new();
    let hour = ctx.hour;
    // One planning pass covers one Minecraft hour: the plans of the engine
    // live exactly `ticks_per_hour` ticks, so the residents live one hour
    // between two passes.
    let elapsed_ticks = ctx.ticks_per_hour as f32;
    let ticks_per_hour = ctx.ticks_per_hour.max(1) as f32;

    let residents: Vec<NpcId> = state.npcs.keys().cloned().collect();

    // 1. The needs decay and the daily schedule is applied.
    let mut snapshots: Vec<(NpcId, Needs, Activity, NpcStatus)> = Vec::with_capacity(residents.len());
    for id in &residents {
        let Some(npc) = state.npcs.get_mut(id) else { continue };
        if !npc.is_alive() {
            continue;
        }
        let activity = npc.schedule.activity_at(hour);
        let status = npc.status;
        npc.needs.decay(elapsed_ticks, ticks_per_hour);
        match activity {
            Activity::Sleep => {
                npc.needs.rest = (npc.needs.rest + SLEEP_REST_GAIN).min(1.0);
                npc.status = NpcStatus::Sleeping;
            }
            Activity::Rest => {
                npc.needs.rest = (npc.needs.rest + REST_REST_GAIN).min(1.0);
            }
            Activity::Socialize => {
                npc.needs.social = (npc.needs.social + SOCIAL_GAIN).min(1.0);
                npc.traits.sociability = (npc.traits.sociability + TRAIT_DRIFT).clamp(0.0, 1.0);
            }
            Activity::Work | Activity::Trade | Activity::Idle => {}
        }
        snapshots.push((id.clone(), npc.needs.clone(), activity, status));
    }

    // 2. The decisions and the character growth.
    let mut decisions: Vec<(NpcId, Option<&'static str>, Option<&'static str>, f32)> = Vec::with_capacity(snapshots.len());
    for (id, needs, activity, status) in &snapshots {
        let roll = state.random(salt_of(id.as_str()));
        let decision = if *status == NpcStatus::Idle && *activity != Activity::Sleep {
            decide(needs, roll)
        } else {
            None
        };
        let (skill, gain) = match state.npcs.get(id) {
            Some(npc) if *status == NpcStatus::Working => match work_skill_key(state, npc) {
                Some(key) => {
                    let gain = SKILL_GAIN * (0.5 + npc.traits.diligence);
                    (Some(key), gain)
                }
                None => (None, 0.0),
            },
            _ => (None, 0.0),
        };
        decisions.push((id.clone(), decision, skill, gain));
    }

    // 3. The work teaches the trade and every decision is reported.
    for ((id, _, _, _), (_, decision, skill, gain)) in snapshots.iter().zip(decisions.iter()) {
        let Some(npc) = state.npcs.get_mut(id) else { continue };
        if let Some(key) = skill {
            npc.abilities.gain(*key, *gain);
            npc.traits.diligence = (npc.traits.diligence + TRAIT_DRIFT).clamp(0.0, 1.0);
            events.push(
                EngineEvent::new(ctx.tick, "npc_skill", npc.id.as_str(), format!("{} +{:.4}", key, gain))
                    .with_amount((gain * 1000.0) as i64),
            );
        }
        let (urgent, value) = npc.needs.most_urgent();
        if value < NEED_THRESHOLD {
            events.push(
                EngineEvent::new(
                    ctx.tick,
                    "npc_needs",
                    npc.id.as_str(),
                    format!(
                        "urgent={} hunger={:.2} rest={:.2} social={:.2} safety={:.2}",
                        urgent, npc.needs.hunger, npc.needs.rest, npc.needs.social, npc.needs.safety
                    ),
                )
                .with_amount(((1.0 - value) * 100.0) as i64),
            );
        }
        if let Some(decision) = decision {
            // Looking for work is only reported for the residents without a job.
            if *decision != "seek_work" || npc.enterprise.is_none() {
                events.push(EngineEvent::new(ctx.tick, "npc_decision", npc.id.as_str(), *decision));
            }
        }
    }

    events
}

#[cfg(test)]
mod tests {
    use std::collections::BTreeSet;

    use crate::domain::npc::{Activity, Npc, NpcStatus, Schedule};
    use crate::ids::NpcId;
    use crate::state::{EngineState, TICKS_PER_HOUR};
    use crate::systems::StepContext;

    use super::*;

    fn context(hour: u8) -> StepContext {
        StepContext {
            tick: 7,
            game_time: hour as i64 * TICKS_PER_HOUR as i64,
            hour,
            ticks_per_hour: TICKS_PER_HOUR,
            focus_chunks: BTreeSet::new(),
            include_background: false,
            observations: Vec::new(),
            plans: Vec::new(),
            events: Vec::new(),
        }
    }

    fn resident(id: &str, needs: Needs) -> Npc {
        let mut npc = Npc::new(NpcId::external(id.to_string()), id.to_string());
        npc.needs = needs;
        npc
    }

    #[test]
    fn needs_decay_over_an_hour() {
        let mut state = EngineState::default();
        state.npcs.insert(
            NpcId::external("npc-1".to_string()),
            resident("npc-1", Needs { hunger: 1.0, rest: 1.0, social: 1.0, safety: 1.0 }),
        );
        let mut ctx = context(9);

        let events = step(&mut state, &mut ctx);

        let npc = &state.npcs[&NpcId::external("npc-1".to_string())];
        // One hour of living costs 0.012 of hunger and 0.008 of rest.
        assert!((npc.needs.hunger - 0.988).abs() < 1e-6, "hunger was {}", npc.needs.hunger);
        assert!((npc.needs.rest - 0.992).abs() < 1e-6, "rest was {}", npc.needs.rest);
        assert!(!events.is_empty(), "the decay must be reported");
        assert!(events.iter().any(|event| event.kind == "npc_decision"));
    }

    #[test]
    fn the_schedule_is_honoured() {
        let mut state = EngineState::default();
        let mut npc = resident("npc-1", Needs { hunger: 0.5, rest: 0.4, social: 0.5, safety: 1.0 });
        npc.schedule = Schedule::default();
        state.npcs.insert(NpcId::external("npc-1".to_string()), npc);

        // 03:00 - the resident sleeps, the rest is restored and no decision
        // is taken.
        let mut ctx = context(3);
        let events = step(&mut state, &mut ctx);
        let npc = &state.npcs[&NpcId::external("npc-1".to_string())];
        assert_eq!(npc.status, NpcStatus::Sleeping);
        assert!(npc.needs.rest > 0.4, "the sleep must restore the rest");
        assert!(
            !events.iter().any(|event| event.kind == "npc_decision"),
            "a sleeping resident does not decide"
        );

        // 18:00 - the resident socializes.
        let npc = state.npcs.get_mut(&NpcId::external("npc-1".to_string())).expect("resident");
        npc.status = NpcStatus::Idle;
        npc.schedule = Schedule::default();
        let mut ctx = context(18);
        step(&mut state, &mut ctx);
        let npc = &state.npcs[&NpcId::external("npc-1".to_string())];
        assert!(npc.needs.social > 0.5, "the socializing must restore the company");
        assert_eq!(npc.schedule.activity_at(18), Activity::Socialize);
    }

    #[test]
    fn an_idle_resident_with_a_low_need_decides() {
        let mut state = EngineState::default();
        state.npcs.insert(
            NpcId::external("npc-1".to_string()),
            resident(
                "npc-1",
                Needs { hunger: 0.9, rest: 0.1, social: 0.9, safety: 1.0 },
            ),
        );
        let mut ctx = context(9);

        let events = step(&mut state, &mut ctx);

        let decision = events
            .iter()
            .find(|event| event.kind == "npc_decision")
            .expect("the resident must decide");
        assert_eq!(decision.subject, "npc-1");
        assert_eq!(decision.detail, "sleep");
        assert!(events.iter().any(|event| event.kind == "npc_needs"));
    }

    #[test]
    fn the_decisions_are_deterministic() {
        let build = || {
            let mut state = EngineState::default();
            state.npcs.insert(
                NpcId::external("npc-1".to_string()),
                resident(
                    "npc-1",
                    Needs { hunger: 0.9, rest: 0.1, social: 0.9, safety: 1.0 },
                ),
            );
            state
        };
        let mut first = build();
        let mut second = build();
        let mut ctx_a = context(9);
        let mut ctx_b = context(9);
        let events_a = step(&mut first, &mut ctx_a);
        let events_b = step(&mut second, &mut ctx_b);
        assert_eq!(events_a, events_b);
    }

    #[test]
    fn the_work_teaches_the_trade() {
        let mut state = EngineState::default();
        let mut npc = resident("npc-1", Needs { hunger: 1.0, rest: 1.0, social: 1.0, safety: 1.0 });
        npc.profession = Some("miner".to_string());
        npc.status = NpcStatus::Working;
        state.npcs.insert(NpcId::external("npc-1".to_string()), npc);

        let mut ctx = context(9);
        let events = step(&mut state, &mut ctx);

        let npc = &state.npcs[&NpcId::external("npc-1".to_string())];
        assert!(npc.abilities.skill("miner") > 0.0, "the resident must learn its trade");
        assert!(npc.traits.diligence <= 1.0 && npc.traits.diligence >= 0.0);
        assert!(events.iter().any(|event| event.kind == "npc_skill"));
    }
}
