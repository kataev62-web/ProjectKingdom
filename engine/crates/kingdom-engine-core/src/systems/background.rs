//! Background simulation: planning outside of loaded chunks.
//!
//! The world of the player is only a part of the kingdom: the residents keep
//! working in the chunks nobody looks at. The background subsystem keeps the
//! map of the chunks of the kingdom up to date:
//!
//!   * every resident with a known position is counted in the chunk he lives
//!     in, every enterprise in the chunk his workplace or his building is in;
//!   * the work that waits in a chunk is aggregated in `pending_work`: the
//!     unfinished production orders of the enterprises of that chunk;
//!   * the subsystem never issues a plan for a chunk that is not loaded - the
//!     Java mod could not execute it anyway. Only the aggregated workload is
//!     reported, the engine hands the heavy computation to the worker pool
//!     through `Engine::enqueue_background_work`.

use std::collections::{BTreeMap, BTreeSet};

use crate::domain::economy::Enterprise;
use crate::ids::ChunkKey;
use crate::observations::ChunkActivity;
use crate::state::EngineState;
use crate::systems::{EngineEvent, StepContext, SubsystemInfo};

/// Static description of the subsystem.
pub const INFO: SubsystemInfo = SubsystemInfo {
    id: "background",
    order: 90,
    title: "Background simulation: planning outside of loaded chunks",
    depends_on: &["enterprise", "settlement"],
};

/// Runs one planning step of the subsystem.
pub fn step(state: &mut EngineState, ctx: &mut StepContext) -> Vec<EngineEvent> {
    refresh_activity(state, ctx)
}

/// True when the chunk is loaded in the world of the player.
fn is_loaded(state: &EngineState, ctx: &StepContext, chunk: &ChunkKey) -> bool {
    ctx.focus_chunks.contains(chunk) || state.loaded_chunks.contains(chunk)
}

/// Chunk an enterprise works in.
fn enterprise_chunk(state: &EngineState, enterprise: &Enterprise) -> Option<ChunkKey> {
    for workplace in enterprise.workplaces.values() {
        if let Some(location) = &workplace.location {
            return Some(location.chunk());
        }
    }
    for building_id in &enterprise.buildings {
        if let Some(building) = state.buildings.get(building_id) {
            if let Some(location) = &building.location {
                return Some(location.chunk());
            }
        }
    }
    None
}

/// Work that waits in the chunk: the unfinished production orders of the
/// enterprises of that chunk.
fn pending_work(enterprise: &Enterprise) -> u32 {
    enterprise
        .production
        .orders
        .iter()
        .filter(|order| order.active)
        .map(|order| (order.quantity - order.produced).max(0) as u32)
        .sum()
}

/// Rebuilds the map of the chunks and reports the workload of the chunks that
/// are not loaded.
fn refresh_activity(state: &mut EngineState, ctx: &StepContext) -> Vec<EngineEvent> {
    // The residents of every chunk.
    let mut residents: BTreeMap<ChunkKey, Vec<String>> = BTreeMap::new();
    for (id, npc) in &state.npcs {
        if let Some(location) = &npc.location {
            residents
                .entry(location.chunk())
                .or_default()
                .push(id.as_str().to_string());
        }
    }
    // The enterprises of every chunk and the work that waits there.
    let mut enterprises: BTreeMap<ChunkKey, Vec<String>> = BTreeMap::new();
    let mut workload: BTreeMap<ChunkKey, u32> = BTreeMap::new();
    for (id, enterprise) in &state.enterprises {
        let Some(chunk) = enterprise_chunk(state, enterprise) else { continue };
        enterprises.entry(chunk.clone()).or_default().push(id.as_str().to_string());
        *workload.entry(chunk).or_default() += pending_work(enterprise);
    }
    // Rebuild the map of the activity.
    let mut chunks: BTreeSet<ChunkKey> = BTreeSet::new();
    chunks.extend(residents.keys().cloned());
    chunks.extend(enterprises.keys().cloned());
    state.chunk_activity.clear();
    for chunk in chunks {
        let background = !is_loaded(state, ctx, &chunk);
        let work = if background && !ctx.include_background {
            0
        } else {
            workload.get(&chunk).copied().unwrap_or(0)
        };
        state.chunk_activity.insert(
            chunk.clone(),
            ChunkActivity {
                chunk: chunk.clone(),
                npcs: residents.get(&chunk).cloned().unwrap_or_default(),
                enterprises: enterprises.get(&chunk).cloned().unwrap_or_default(),
                pending_work: work,
                last_tick: ctx.tick,
            },
        );
    }
    // Report the workload of the chunks nobody looks at.
    let mut events = Vec::new();
    let mut total = 0u32;
    let mut reported = 0usize;
    for (chunk, activity) in &state.chunk_activity {
        if is_loaded(state, ctx, chunk) {
            continue;
        }
        total += activity.pending_work;
        reported += 1;
        events.push(
            EngineEvent::new(
                ctx.tick,
                "background_workload",
                chunk.to_string(),
                format!(
                    "npcs={} enterprises={} pending={}",
                    activity.npcs.len(),
                    activity.enterprises.len(),
                    activity.pending_work
                ),
            )
            .with_amount(activity.pending_work as i64),
        );
    }
    events.push(
        EngineEvent::new(
            ctx.tick,
            "background_workload",
            "background",
            format!("chunks={} pending={}", reported, total),
        )
        .with_amount(total as i64),
    );
    events
}

/// Work that waits in the chunks nobody looks at.
pub fn background_workload(state: &EngineState) -> u32 {
    state
        .chunk_activity
        .values()
        .filter(|activity| !state.loaded_chunks.contains(&activity.chunk))
        .map(|activity| activity.pending_work)
        .sum()
}

/// Residents of a chunk.
pub fn residents_of(state: &EngineState, chunk: &ChunkKey) -> usize {
    state
        .chunk_activity
        .get(chunk)
        .map(|activity| activity.npcs.len())
        .unwrap_or(0)
}

#[cfg(test)]
mod tests {
    use std::collections::BTreeSet;

    use super::*;
    use crate::domain::economy::{ProductionOrder, ProductionState, Workplace};
    use crate::domain::npc::Npc;
    use crate::ids::{EnterpriseId, Location, NpcId, WorkplaceId};
    use crate::state::TICKS_PER_HOUR;

    fn context(tick: u64, include_background: bool) -> StepContext {
        StepContext {
            tick,
            game_time: 0,
            hour: 0,
            ticks_per_hour: TICKS_PER_HOUR,
            focus_chunks: BTreeSet::new(),
            include_background,
            observations: Vec::new(),
            plans: Vec::new(),
            events: Vec::new(),
        }
    }

    fn resident(id: &str, x: f64, z: f64) -> Npc {
        let mut npc = Npc::new(NpcId::external(id), id);
        npc.location = Some(Location { dimension: "minecraft:overworld".to_string(), x, y: 64.0, z });
        npc
    }

    fn mine(id: &str, chunk_x: i32, chunk_z: i32) -> Enterprise {
        let mut enterprise = Enterprise::new(EnterpriseId::external(id), "Mine", "mine");
        let workplace_id = WorkplaceId::external("wp-1");
        enterprise.workplaces.insert(
            workplace_id.clone(),
            Workplace {
                id: workplace_id,
                kind: "mine".to_string(),
                building: None,
                assigned: None,
                slots: 1,
                location: Some(Location {
                    dimension: "minecraft:overworld".to_string(),
                    x: chunk_x as f64 * 16.0 + 8.0,
                    y: 64.0,
                    z: chunk_z as f64 * 16.0 + 8.0,
                }),
                unlocked: true,
            },
        );
        enterprise.production = ProductionState {
            orders: vec![ProductionOrder {
                id: "order-1".to_string(),
                resource: "minecraft:iron_ore".to_string(),
                quantity: 100,
                produced: 40,
                assigned: None,
                required_tool: String::new(),
                active: true,
            }],
            completed_total: 0,
            last_output: Default::default(),
        };
        enterprise
    }

    #[test]
    fn the_activity_map_is_filled_from_the_resident_locations() {
        let mut state = EngineState::default();
        state.npcs.insert(NpcId::external("npc-1"), resident("npc-1", 8.0, 8.0));
        state.npcs.insert(NpcId::external("npc-2"), resident("npc-2", 40.0, 8.0));
        state.enterprises.insert(EnterpriseId::external("ent-1"), mine("ent-1", 0, 0));

        let mut ctx = context(1, true);
        step(&mut state, &mut ctx);

        let first = ChunkKey::new("minecraft:overworld", 0, 0);
        let second = ChunkKey::new("minecraft:overworld", 2, 0);
        let activity = state.chunk_activity.get(&first).expect("chunk activity");
        assert_eq!(activity.npcs, vec!["npc-1".to_string()]);
        assert_eq!(activity.enterprises, vec!["ent-1".to_string()]);
        assert_eq!(activity.last_tick, 1);
        assert_eq!(state.chunk_activity.get(&second).expect("chunk activity").npcs, vec!["npc-2".to_string()]);
        assert_eq!(residents_of(&state, &first), 1);
    }

    #[test]
    fn the_workload_of_an_unloaded_chunk_is_aggregated_without_plans() {
        let mut state = EngineState::default();
        state.npcs.insert(NpcId::external("npc-1"), resident("npc-1", 8.0, 8.0));
        state.enterprises.insert(EnterpriseId::external("ent-1"), mine("ent-1", 0, 0));

        let mut ctx = context(1, true);
        let events = step(&mut state, &mut ctx);

        assert!(ctx.plans.is_empty(), "an unloaded chunk never produces a plan");
        let chunk = ChunkKey::new("minecraft:overworld", 0, 0);
        let activity = state.chunk_activity.get(&chunk).expect("chunk activity");
        assert_eq!(activity.pending_work, 60);
        assert_eq!(background_workload(&state), 60);
        assert!(events.iter().any(|event| event.kind == "background_workload"));
    }

    #[test]
    fn the_workload_is_not_aggregated_when_the_background_is_switched_off() {
        let mut state = EngineState::default();
        state.npcs.insert(NpcId::external("npc-1"), resident("npc-1", 8.0, 8.0));
        state.enterprises.insert(EnterpriseId::external("ent-1"), mine("ent-1", 0, 0));

        let mut ctx = context(1, false);
        step(&mut state, &mut ctx);

        let chunk = ChunkKey::new("minecraft:overworld", 0, 0);
        let activity = state.chunk_activity.get(&chunk).expect("chunk activity");
        assert_eq!(activity.pending_work, 0);
    }

    #[test]
    fn a_loaded_chunk_is_not_part_of_the_background_workload() {
        let mut state = EngineState::default();
        state.npcs.insert(NpcId::external("npc-1"), resident("npc-1", 8.0, 8.0));
        state.enterprises.insert(EnterpriseId::external("ent-1"), mine("ent-1", 0, 0));

        let mut ctx = context(1, true);
        let chunk = ChunkKey::new("minecraft:overworld", 0, 0);
        ctx.focus_chunks.insert(chunk.clone());
        state.loaded_chunks.insert(chunk.clone());
        let events = step(&mut state, &mut ctx);

        assert_eq!(background_workload(&state), 0);
        assert!(!events
            .iter()
            .any(|event| event.kind == "background_workload" && event.subject == chunk.to_string()));
    }
}
