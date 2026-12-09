//! Professions: work planning, shifts, production tasks.
//!
//! The subsystem assigns the residents to the workplaces of the enterprises:
//! it looks for a free workplace, scores the candidates of the settlement by
//! their skill, their diligence and their needs, and plans the work that the
//! Java mod executes in the world.
//!
//! The rules of the subsystem:
//!   * a resident that is starving or exhausted is never assigned;
//!   * no new assignment is started during the sleep block of the schedule;
//!   * the identifier of the task only depends on the resident, the enterprise
//!     and the kind of the work, so the plan registry deduplicates the
//!     assignments that are already known.

use std::collections::BTreeSet;

use crate::domain::economy::Enterprise;
use crate::domain::npc::{Activity, Npc, NpcStatus, ProfessionKind};
use crate::ids::{EnterpriseId, NpcId, WorkplaceId};
use crate::plans::{AssignWorkPlan, Plan};
use crate::state::EngineState;
use crate::systems::{EngineEvent, StepContext, SubsystemInfo};

use super::npc::{skill_key, MIN_WORK_HUNGER, MIN_WORK_REST};

pub const INFO: SubsystemInfo = SubsystemInfo {
    id: "professions",
    order: 30,
    title: "Professions: work planning, shifts, production tasks",
    depends_on: &["npc"],
};

/// Last hour of the sleep block, no new assignment is started before it ends.
const SLEEP_HOURS: u8 = 5;
/// Priority of a work assignment.
const BASE_PRIORITY: i32 = 5;
/// Priority of a work assignment that serves an active production order.
const ORDER_PRIORITY: i32 = 7;
/// Amount of the resource that is produced when the enterprise has no order.
const DEFAULT_TARGET_AMOUNT: i64 = 1;

/// The kind of the profession of a resident: the registry of the Java mod
/// knows it, the name of the profession is the fallback.
fn profession_kind(state: &EngineState, npc: &Npc) -> ProfessionKind {
    let Some(profession) = npc.profession.as_ref() else { return ProfessionKind::Other };
    match state.professions.get(profession) {
        Some(definition) => definition.kind,
        None => ProfessionKind::from_id(profession),
    }
}

/// The tool a resident needs for the given kind of work.
fn required_tool(state: &EngineState, kind: ProfessionKind) -> String {
    state
        .professions
        .professions
        .values()
        .filter(|profession| profession.kind == kind)
        .map(|profession| profession.required_tool.clone())
        .find(|tool| !tool.is_empty())
        .unwrap_or_default()
}

/// The resource the enterprise produces: the active order first, the trade of
/// the profession otherwise.
fn target_of(enterprise: &Enterprise, kind: ProfessionKind) -> (Option<String>, i64) {
    if let Some(order) = enterprise
        .production
        .orders
        .iter()
        .find(|order| order.active && (order.quantity - order.produced) > 0)
    {
        return (Some(order.resource.clone()), (order.quantity - order.produced).max(1));
    }
    match kind.produces().first() {
        Some(resource) => (Some((*resource).to_string()), DEFAULT_TARGET_AMOUNT),
        None => (None, DEFAULT_TARGET_AMOUNT),
    }
}

/// True when the resident may be sent to work right now.
fn is_available(npc: &Npc, enterprise: &Enterprise, hour: u8) -> bool {
    if !npc.is_alive() || npc.is_child() {
        return false;
    }
    if matches!(npc.status, NpcStatus::Dead | NpcStatus::Sick | NpcStatus::Working) {
        return false;
    }
    if npc.current_task.is_some() {
        return false;
    }
    // The resident lives in the settlement of the enterprise.
    if let Some(settlement) = enterprise.settlement.as_ref() {
        if npc.settlement.as_ref() != Some(settlement) {
            return false;
        }
    }
    // The shift: no new assignment during the sleep block, unless the
    // resident already works for the enterprise.
    let on_contract = npc.enterprise.as_ref() == Some(&enterprise.id);
    if !on_contract && (hour <= SLEEP_HOURS || npc.schedule.activity_at(hour) == Activity::Sleep) {
        return false;
    }
    // A starving or exhausted resident does not work.
    if npc.needs.hunger < MIN_WORK_HUNGER || npc.needs.rest < MIN_WORK_REST {
        return false;
    }
    true
}

/// The score of a candidate: the skill of the trade, the diligence and the
/// state of the needs.
fn score(state: &EngineState, npc: &Npc, kind: ProfessionKind) -> f32 {
    let mut score = npc.abilities.skill(skill_key(kind)) * 3.0;
    if npc.enterprise.is_none() && npc.workplace.is_none() {
        // A free resident brings the skill of its own trade along.
        let own = skill_key(profession_kind(state, npc));
        score += npc.abilities.skill(own) * 2.0;
        // The trade of the resident fits the trade of the enterprise: a miner
        // fits a mine better than a farmer.
        if profession_kind(state, npc) == kind {
            score += 1.5;
        }
    }
    score += npc.traits.diligence * 2.0;
    score -= (1.0 - npc.needs.hunger) * 0.5 + (1.0 - npc.needs.rest) * 0.5;
    score
}

/// The best candidate for a workplace of the enterprise.
fn select_worker(
    state: &EngineState,
    enterprise: &Enterprise,
    kind: ProfessionKind,
    busy: &BTreeSet<String>,
    taken: &BTreeSet<String>,
    hour: u8,
) -> Option<NpcId> {
    let mut best: Option<(NpcId, f32)> = None;
    for (id, npc) in &state.npcs {
        if busy.contains(id.as_str()) || taken.contains(id.as_str()) {
            continue;
        }
        if !is_available(npc, enterprise, hour) {
            continue;
        }
        // The resident either knows the trade of the enterprise or is free.
        let unemployed = npc.enterprise.is_none() && npc.workplace.is_none();
        if profession_kind(state, npc) != kind && !unemployed {
            continue;
        }
        let value = score(state, npc, kind);
        // The residents are visited in the order of their id, a tie is won by
        // the first one.
        if best.as_ref().map(|(_, best)| value > *best).unwrap_or(true) {
            best = Some((id.clone(), value));
        }
    }
    best.map(|(id, _)| id)
}

/// Runs one planning step of the subsystem.
pub fn step(state: &mut EngineState, ctx: &mut StepContext) -> Vec<EngineEvent> {
    let mut events = Vec::new();
    let hour = ctx.hour;

    // The residents that already have a work plan cannot be planned again.
    let busy: BTreeSet<String> = state
        .plans
        .issued
        .values()
        .filter_map(|envelope| match &envelope.body {
            Plan::AssignWork(plan) => Some(plan.npc_id.clone()),
            _ => None,
        })
        .collect();

    let enterprises: Vec<EnterpriseId> = state.enterprises.keys().cloned().collect();
    let mut taken_workers: BTreeSet<String> = BTreeSet::new();
    let mut taken_workplaces: BTreeSet<String> = BTreeSet::new();

    for enterprise_id in &enterprises {
        let Some(enterprise) = state.enterprises.get(enterprise_id) else { continue };
        if !enterprise.operational {
            continue;
        }
        let kind = enterprise.profession_kind();
        let tool = required_tool(state, kind);
        let (target_resource, target_amount) = target_of(enterprise, kind);
        let has_order = enterprise
            .production
            .orders
            .iter()
            .any(|order| order.active && (order.quantity - order.produced) > 0);
        let priority = if has_order { ORDER_PRIORITY } else { BASE_PRIORITY };

        let workplaces: Vec<WorkplaceId> = enterprise
            .workplaces
            .values()
            .filter(|workplace| workplace.assigned.is_none() && workplace.unlocked)
            .map(|workplace| workplace.id.clone())
            .collect();

        for workplace_id in workplaces {
            if taken_workplaces.contains(workplace_id.as_str()) {
                continue;
            }
            let Some(npc_id) = select_worker(state, enterprise, kind, &busy, &taken_workers, hour) else {
                continue;
            };
            let location = enterprise
                .workplaces
                .get(&workplace_id)
                .and_then(|workplace| workplace.location.clone());
            let task_id = format!("task-{}-{}-{}", npc_id.as_str(), enterprise.id.as_str(), kind_key(enterprise));
            let plan = AssignWorkPlan {
                npc_id: npc_id.as_str().to_string(),
                task_id: task_id.clone(),
                kind: enterprise.kind.clone(),
                enterprise_id: Some(enterprise.id.as_str().to_string()),
                workplace_id: Some(workplace_id.as_str().to_string()),
                target_resource: target_resource.clone(),
                target_amount,
                location,
                required_tool: tool.clone(),
                priority,
            };
            ctx.push_plan(Plan::AssignWork(plan));
            events.push(EngineEvent::new(
                ctx.tick,
                "profession_assign",
                npc_id.as_str(),
                format!(
                    "{} at {} task={} target={}",
                    enterprise.kind,
                    workplace_id.as_str(),
                    task_id,
                    target_resource.clone().unwrap_or_else(|| "-".to_string())
                ),
            ));
            taken_workers.insert(npc_id.as_str().to_string());
            taken_workplaces.insert(workplace_id.as_str().to_string());
        }
    }

    // The shifts of the employed residents.
    let residents: Vec<NpcId> = state.npcs.keys().cloned().collect();
    for id in residents {
        let Some(npc) = state.npcs.get(&id) else { continue };
        if !npc.is_alive() || npc.enterprise.is_none() {
            continue;
        }
        let current = npc.schedule.activity_at(hour);
        let previous = npc.schedule.activity_at((hour + 23) % 24);
        if current == Activity::Work && previous != Activity::Work {
            events.push(EngineEvent::new(ctx.tick, "profession_shift", npc.id.as_str(), "shift started"));
        } else if current != Activity::Work && previous == Activity::Work {
            events.push(EngineEvent::new(ctx.tick, "profession_shift", npc.id.as_str(), "shift ended"));
        }
    }

    events
}

/// The stable key of the kind of an enterprise, used inside the identifier of
/// the task.
fn kind_key(enterprise: &Enterprise) -> &'static str {
    skill_key(enterprise.profession_kind())
}

#[cfg(test)]
mod tests {
    use crate::domain::economy::{ProductionOrder, ProductionState, Workplace};
    use crate::domain::npc::Needs;
    use crate::ids::SettlementId;
    use crate::plans::PlanEnvelope;
    use crate::state::TICKS_PER_HOUR;

    use super::*;

    fn context(hour: u8) -> StepContext {
        StepContext {
            tick: 3,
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

    fn settlement() -> SettlementId {
        SettlementId::external("set-village".to_string())
    }

    fn mine() -> Enterprise {
        let mut enterprise = Enterprise::new(EnterpriseId::external("ent-mine".to_string()), "Mine", "mine");
        enterprise.settlement = Some(settlement());
        enterprise.workplaces.insert(
            WorkplaceId::external("wp-1".to_string()),
            Workplace {
                id: WorkplaceId::external("wp-1".to_string()),
                kind: "gallery".to_string(),
                building: None,
                assigned: None,
                slots: 1,
                location: None,
                unlocked: true,
            },
        );
        enterprise
    }

    fn miner() -> Npc {
        let mut npc = Npc::new(NpcId::external("npc-1".to_string()), "Digger");
        npc.profession = Some("miner".to_string());
        npc.settlement = Some(settlement());
        npc.status = NpcStatus::Idle;
        npc.needs = Needs { hunger: 0.9, rest: 0.9, social: 0.9, safety: 1.0 };
        npc
    }

    fn assign_work(plans: &[PlanEnvelope]) -> Vec<&AssignWorkPlan> {
        plans
            .iter()
            .filter_map(|envelope| match &envelope.body {
                Plan::AssignWork(plan) => Some(plan),
                _ => None,
            })
            .collect()
    }

    #[test]
    fn a_free_workplace_of_a_mine_gets_a_worker() {
        let mut state = EngineState::default();
        state.enterprises.insert(EnterpriseId::external("ent-mine".to_string()), mine());
        state.npcs.insert(NpcId::external("npc-1".to_string()), miner());
        let mut ctx = context(9);

        let events = step(&mut state, &mut ctx);

        let plans = assign_work(&ctx.plans);
        assert_eq!(plans.len(), 1, "the free workplace must be staffed");
        let plan = plans[0];
        assert_eq!(plan.npc_id, "npc-1");
        assert_eq!(plan.enterprise_id.as_deref(), Some("ent-mine"));
        assert_eq!(plan.workplace_id.as_deref(), Some("wp-1"));
        assert_eq!(plan.kind, "mine");
        assert_eq!(plan.target_resource.as_deref(), Some("tfc:rock/gravel/basalt"));
        assert!(plan.target_amount > 0);
        assert!(!plan.task_id.is_empty());
        assert!(events.iter().any(|event| event.kind == "profession_assign"));
    }

    #[test]
    fn no_assignment_when_every_workplace_is_taken() {
        let mut state = EngineState::default();
        let mut enterprise = mine();
        if let Some(workplace) = enterprise.workplaces.get_mut(&WorkplaceId::external("wp-1".to_string())) {
            workplace.assigned = Some(NpcId::external("npc-9".to_string()));
        }
        state.enterprises.insert(EnterpriseId::external("ent-mine".to_string()), enterprise);
        state.npcs.insert(NpcId::external("npc-1".to_string()), miner());
        let mut ctx = context(9);

        let events = step(&mut state, &mut ctx);

        assert!(ctx.plans.is_empty(), "a taken workplace must not be staffed again");
        assert!(!events.iter().any(|event| event.kind == "profession_assign"));
    }

    #[test]
    fn a_starving_resident_is_not_assigned() {
        let mut state = EngineState::default();
        state.enterprises.insert(EnterpriseId::external("ent-mine".to_string()), mine());
        let mut npc = miner();
        npc.needs.hunger = 0.05;
        state.npcs.insert(NpcId::external("npc-1".to_string()), npc);
        let mut ctx = context(9);

        let events = step(&mut state, &mut ctx);

        assert!(ctx.plans.is_empty(), "a starving resident must not work");
        assert!(!events.iter().any(|event| event.kind == "profession_assign"));
    }

    #[test]
    fn no_assignment_during_the_sleep_block() {
        let mut state = EngineState::default();
        state.enterprises.insert(EnterpriseId::external("ent-mine".to_string()), mine());
        state.npcs.insert(NpcId::external("npc-1".to_string()), miner());
        let mut ctx = context(2);

        step(&mut state, &mut ctx);

        assert!(ctx.plans.is_empty(), "the sleep block forbids a new assignment");
    }

    #[test]
    fn the_order_of_the_enterprise_is_the_target() {
        let mut state = EngineState::default();
        let mut enterprise = mine();
        enterprise.production = ProductionState {
            orders: vec![ProductionOrder {
                id: "order-1".to_string(),
                resource: "minecraft:iron_ore".to_string(),
                quantity: 32,
                produced: 4,
                assigned: None,
                required_tool: "minecraft:iron_pickaxe".to_string(),
                active: true,
            }],
            completed_total: 0,
            last_output: Default::default(),
        };
        state.enterprises.insert(EnterpriseId::external("ent-mine".to_string()), enterprise);
        state.npcs.insert(NpcId::external("npc-1".to_string()), miner());
        let mut ctx = context(9);

        step(&mut state, &mut ctx);

        let plans = assign_work(&ctx.plans);
        assert_eq!(plans.len(), 1);
        assert_eq!(plans[0].target_resource.as_deref(), Some("minecraft:iron_ore"));
        assert_eq!(plans[0].target_amount, 28);
        assert_eq!(plans[0].priority, ORDER_PRIORITY);
    }

    #[test]
    fn the_tool_of_the_profession_is_required() {
        let mut state = EngineState::default();
        let mut profession = crate::domain::npc::Profession::new(
            "miner",
            "Digger",
            crate::domain::npc::ProfessionKind::Miner,
        );
        profession.required_tool = "minecraft:iron_pickaxe".to_string();
        state.professions.upsert(profession);
        state.enterprises.insert(EnterpriseId::external("ent-mine".to_string()), mine());
        state.npcs.insert(NpcId::external("npc-1".to_string()), miner());
        let mut ctx = context(9);

        step(&mut state, &mut ctx);

        let plans = assign_work(&ctx.plans);
        assert_eq!(plans.len(), 1);
        assert_eq!(plans[0].required_tool, "minecraft:iron_pickaxe");
    }

    #[test]
    fn the_plan_is_stable_inside_a_tick() {
        let mut state = EngineState::default();
        state.enterprises.insert(EnterpriseId::external("ent-mine".to_string()), mine());
        state.npcs.insert(NpcId::external("npc-1".to_string()), miner());
        let mut first = context(9);
        let mut second = context(9);

        step(&mut state, &mut first);
        step(&mut state, &mut second);

        let first_key = first.plans[0].dedup_key.clone();
        let second_key = second.plans[0].dedup_key.clone();
        assert_eq!(first_key, second_key, "the plan must deduplicate itself");
    }
}
