//! Contract tests of the Kingdom Engine core.
//!
//! These tests cover the promises of the engine: the Minecraft world stays the source of truth,
//! money is never created, plans are never issued twice and the state survives a restart.

use std::collections::BTreeSet;

use kingdom_engine_core::api::{Engine, EngineConfig};
use kingdom_engine_core::money::Money;
use kingdom_engine_core::observations::{
    EnterpriseObservation, MoneyObservation, NpcObservation, Observation, ObservationAck, SettlementObservation,
    StockObservation,
};
use kingdom_engine_core::plans::{Plan, PlanAck};
use kingdom_engine_core::resources::ResourceVec;
use kingdom_engine_core::storage::{migrations, EngineStorage, FileStorage, StorageError};

fn engine() -> Engine {
    Engine::new(EngineConfig {
        data_dir: std::env::temp_dir().join(format!("kingdom-engine-test-{}", std::process::id())),
        workers: 1,
        plan_ttl_ticks: 1000,
        autosave_ticks: 1000,
        seed: 42,
        ephemeral: true,
    })
    .expect("engine starts")
}

fn npc_observation(id: &str, name: &str, job: &str) -> Observation {
    Observation::Npc(NpcObservation {
        npc_id: id.to_string(),
        name: name.to_string(),
        gender: "male".to_string(),
        age_years: 30,
        household_id: None,
        profession: Some(job.to_string()),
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
    })
}

/// The account of a settlement treasury, as the mod reports it.
fn treasury_observation(settlement: &str, amount: i64) -> Observation {
    Observation::Money(MoneyObservation {
        account_id: format!("settlement:{}:treasury", settlement),
        owner_kind: "settlement".to_string(),
        owner_id: settlement.to_string(),
        amount: Money::from_copper(amount),
        sealed: false,
    })
}

/// A resident that really worked for the enterprise: the wage follows the work.
fn working_npc_observation(id: &str, name: &str, job: &str, worked_ticks: u64) -> Observation {
    let mut observation = npc_observation(id, name, job);
    if let Observation::Npc(npc) = &mut observation {
        npc.enterprise_id = Some("ent-1".to_string());
        npc.wage_per_day = 120;
        npc.worked_ticks = worked_ticks;
    }
    observation
}

/// The account of the cash desk of an enterprise, as the mod reports it.
fn cash_desk_observation(enterprise: &str, amount: i64) -> Observation {
    Observation::Money(MoneyObservation {
        account_id: format!("enterprise:{}:cash", enterprise),
        owner_kind: "enterprise".to_string(),
        owner_id: enterprise.to_string(),
        amount: Money::from_copper(amount),
        sealed: false,
    })
}

/// The purse of a resident, as the mod reports it.
fn purse_observation(npc: &str, amount: i64) -> Observation {
    Observation::Money(MoneyObservation {
        account_id: format!("npc:{}", npc),
        owner_kind: "resident".to_string(),
        owner_id: npc.to_string(),
        amount: Money::from_copper(amount),
        sealed: false,
    })
}

fn stock_observation(stock: &str, resource: &str, amount: i64) -> Observation {
    Observation::Stock(StockObservation {
        stock_id: stock.to_string(),
        owner_kind: "enterprise".to_string(),
        owner_id: stock.to_string(),
        contents: ResourceVec::single(resource, amount),
        capacity: 1024,
        sealed: false,
    })
}

#[test]
fn observations_build_the_model_and_keep_the_money_balanced() {
    let engine = engine();
    let ack = engine.submit_observations(
        vec![
            npc_observation("7", "РЁР°С…С‚С‘СЂ", "miner"),
            treasury_observation("town", 500),
            stock_observation("ent-1", "minecraft:iron_ore", 12),
        ],
        6000,
        BTreeSet::new(),
    );
    assert_eq!(ack.accepted, 3);
    assert_eq!(ack.rejected, 0);
    let snapshot = engine.snapshot(true);
    assert_eq!(snapshot.npc_count, 1);
    // The stock observation names the enterprise of the storage: the model
    // knows the enterprise of the raw storage of the mine.
    assert_eq!(snapshot.enterprise_count, 1);
    assert!(engine.ledger_is_balanced(), "the ledger must stay balanced");
    assert_eq!(snapshot.money_supply.copper(), 500, "the supply follows the observed coins");
}

#[test]
fn duplicate_observations_are_ignored() {
    let engine = engine();
    let observation = npc_observation("7", "РЁР°С…С‚С‘СЂ", "miner");
    engine.submit_observations(vec![observation.clone()], 0, BTreeSet::new());
    let ack: ObservationAck = engine.submit_observations(vec![observation], 0, BTreeSet::new());
    assert_eq!(ack.duplicates, 1);
    assert_eq!(ack.accepted, 0);
    assert_eq!(engine.snapshot(false).npc_count, 1);
}

#[test]
fn the_same_plan_is_never_issued_twice() {
    let engine = engine();
    engine.submit_observations(vec![npc_observation("7", "РЁР°С…С‚С‘СЂ", "miner")], 0, BTreeSet::new());
    let first = engine.plan_tick(1, false, BTreeSet::new());
    let second = engine.plan_tick(1, false, BTreeSet::new());
    assert!(second.plans.is_empty(), "the plan registry must drop the repeated plans");
    let keys: Vec<String> = first.plans.iter().map(|plan| plan.dedup_key.clone()).collect();
    let mut unique = keys.clone();
    unique.sort();
    unique.dedup();
    assert_eq!(keys.len(), unique.len(), "every plan of a tick has its own key");
}

#[test]
fn an_acknowledged_payment_does_not_move_money_twice() {
    let engine = engine();
    engine.submit_observations(
        vec![cash_desk_observation("ent-1", 1000), purse_observation("7", 0)],
        0,
        BTreeSet::new(),
    );
    let plan = Plan::PayWage(kingdom_engine_core::plans::PayWagePlan {
        npc_id: "7".to_string(),
        enterprise_id: Some("ent-1".to_string()),
        from_account: "enterprise:ent-1:cash".to_string(),
        to_account: "npc:7".to_string(),
        amount: Money::from_copper(120),
        arrears: Money::ZERO,
        is_hourly: true,
    });
    let envelope = kingdom_engine_core::plans::PlanEnvelope::new(1, 100, plan);
    let plan_id = envelope.plan_id.as_str().to_string();
    let dedup_key = envelope.dedup_key.clone();
    engine.with_state(|state| {
        state.plans.register(envelope);
        // The planning subsystem reserves the money when it issues the plan.
        state.ledger.transfer(
            1,
            "enterprise:ent-1:cash",
            "npc:7",
            Money::from_copper(120),
            "wage:ent-1:7:1",
        )
        .expect("the reservation works");
    });
    let balances = engine.with_state(|state| {
        (
            state.ledger.balance_of("enterprise:ent-1:cash").copper(),
            state.ledger.balance_of("npc:7").copper(),
            state.ledger.supply.copper(),
        )
    });
    assert_eq!(balances.0, 880);
    assert_eq!(balances.1, 120);
    assert_eq!(balances.2, 1000, "a payment never changes the supply");

    // The confirmation of the mod must not book the payment a second time.
    let result = engine.acknowledge_plan(PlanAck {
        plan_id: plan_id.clone(),
        dedup_key: dedup_key.clone(),
        applied: true,
        reason: "paid".to_string(),
        actual_amount: Money::from_copper(120),
        resources: Vec::new(),
        engine_tick: 1,
    });
    assert!(result.accepted);
    let balances = engine.with_state(|state| {
        (
            state.ledger.balance_of("enterprise:ent-1:cash").copper(),
            state.ledger.balance_of("npc:7").copper(),
            state.ledger.supply.copper(),
        )
    });
    assert_eq!(balances.0, 880, "the payment is booked once");
    assert_eq!(balances.1, 120);
    assert_eq!(balances.2, 1000);
    assert!(engine.ledger_is_balanced());
}

#[test]
fn a_partially_paid_wage_is_corrected_by_the_acknowledgement() {
    let engine = engine();
    engine.submit_observations(
        vec![cash_desk_observation("ent-1", 1000), purse_observation("7", 0)],
        0,
        BTreeSet::new(),
    );
    let plan = Plan::PayWage(kingdom_engine_core::plans::PayWagePlan {
        npc_id: "7".to_string(),
        enterprise_id: Some("ent-1".to_string()),
        from_account: "enterprise:ent-1:cash".to_string(),
        to_account: "npc:7".to_string(),
        amount: Money::from_copper(120),
        arrears: Money::ZERO,
        is_hourly: true,
    });
    let envelope = kingdom_engine_core::plans::PlanEnvelope::new(1, 100, plan);
    let plan_id = envelope.plan_id.as_str().to_string();
    let dedup_key = envelope.dedup_key.clone();
    engine.with_state(|state| {
        state.plans.register(envelope);
        state
            .ledger
            .transfer(1, "enterprise:ent-1:cash", "npc:7", Money::from_copper(120), "wage:ent-1:7:1")
            .expect("the reservation works");
    });
    engine.acknowledge_plan(PlanAck {
        plan_id,
        dedup_key,
        applied: true,
        reason: "paid partially".to_string(),
        actual_amount: Money::from_copper(100),
        resources: Vec::new(),
        engine_tick: 1,
    });
    let balances = engine.with_state(|state| {
        (
            state.ledger.balance_of("enterprise:ent-1:cash").copper(),
            state.ledger.balance_of("npc:7").copper(),
            state.ledger.supply.copper(),
        )
    });
    assert_eq!(balances.0, 900, "the unpaid part returns to the enterprise");
    assert_eq!(balances.1, 100);
    assert_eq!(balances.2, 1000);
    assert!(engine.ledger_is_balanced());
}

#[test]
fn the_same_plan_is_issued_again_in_a_later_tick() {
    let engine = engine();
    engine.submit_observations(vec![npc_observation("7", "РЁР°С…С‚С‘СЂ", "miner")], 0, BTreeSet::new());
    let first = engine.plan_tick(1, false, BTreeSet::new());
    let second = engine.plan_tick(1, false, BTreeSet::new());
    let first_keys: Vec<String> = first.plans.iter().map(|plan| plan.dedup_key.clone()).collect();
    let second_keys: Vec<String> = second.plans.iter().map(|plan| plan.dedup_key.clone()).collect();
    for key in &first_keys {
        if second_keys.contains(key) {
            // The same intent in another tick is a new operation and must carry a
            // new identifier, otherwise the mod would skip it as a duplicate.
            let first_id = first
                .plans
                .iter()
                .find(|plan| &plan.dedup_key == key)
                .map(|plan| plan.plan_id.as_str().to_string())
                .unwrap_or_default();
            let second_id = second
                .plans
                .iter()
                .find(|plan| &plan.dedup_key == key)
                .map(|plan| plan.plan_id.as_str().to_string())
                .unwrap_or_default();
            assert_ne!(first_id, second_id, "the plan id must contain the tick");
        }
    }
}

#[test]
fn the_engine_survives_a_restart() {
    let directory = std::env::temp_dir().join(format!("kingdom-engine-restart-{}", std::process::id()));
    let config = EngineConfig {
        data_dir: directory.clone(),
        workers: 1,
        plan_ttl_ticks: 1000,
        autosave_ticks: 1000,
        seed: 7,
        ephemeral: false,
    };
    {
        let engine = Engine::new(config.clone()).expect("engine starts");
        engine.submit_observations(
            vec![
                npc_observation("7", "РЁР°С…С‚С‘СЂ", "miner"),
                Observation::Settlement(SettlementObservation {
                    settlement_id: "town-1".to_string(),
                    name: "РђРІР°Р»РѕРЅ".to_string(),
                    kind: "village".to_string(),
                    nation_id: None,
                    population: 1,
                    rank_index: 1,
                    plot_count: 64,
                    plot_capacity: 64,
                    founder_id: None,
                    mayor_id: None,
                    state_name: None,
                    state_tax_per_mille: 0,
                    state_relations: Default::default(),
                }),
                treasury_observation("town-1", 250),
            ],
            6000,
            BTreeSet::new(),
        );
        engine.plan_tick(1, false, BTreeSet::new());
        engine.save().expect("state saved");
    }
    let restored = Engine::new(config).expect("engine restarts");
    let snapshot = restored.snapshot(false);
    assert_eq!(snapshot.npc_count, 1);
    assert_eq!(snapshot.settlement_count, 1);
    assert_eq!(snapshot.money_supply.copper(), 250);
    assert!(restored.ledger_is_balanced());
}

#[test]
fn the_activity_of_a_chunk_survives_the_save_of_the_state() {
    let directory = std::env::temp_dir().join(format!("kingdom-engine-chunks-{}", std::process::id()));
    let storage = FileStorage::new(directory.clone());
    let chunk = kingdom_engine_core::ids::ChunkKey::new("minecraft:overworld", 217, -125);
    let mut state = kingdom_engine_core::EngineState::default();
    state.chunk_activity.insert(
        chunk.clone(),
        kingdom_engine_core::observations::ChunkActivity {
            chunk: chunk.clone(),
            npcs: vec!["7".to_string()],
            enterprises: vec!["mine-1".to_string()],
            pending_work: 3,
            last_tick: 42,
        },
    );
    state.loaded_chunks.insert(chunk.clone());
    storage.save(&state).expect("state saved");
    let restored = storage.load().expect("state loaded").expect("the state is there");
    assert_eq!(restored.chunk_activity.len(), 1);
    assert_eq!(
        restored.chunk_activity.get(&chunk).map(|activity| activity.pending_work),
        Some(3),
        "the work of the chunk must survive the save"
    );
    assert!(restored.loaded_chunks.contains(&chunk));
}

#[test]
fn an_enterprise_hires_a_free_resident() {
    let engine = engine();
    let mut resident = npc_observation("7", "Worker", "miner");
    if let Observation::Npc(npc) = &mut resident {
        // The resident lives in the settlement of the enterprise.
        npc.settlement_id = Some("town-1".to_string());
    }
    engine.submit_observations(
        vec![
            resident,
            Observation::Enterprise(EnterpriseObservation {
                enterprise_id: "ent-1".to_string(),
                name: "Mine 1".to_string(),
                kind: "mine".to_string(),
                settlement_id: Some("town-1".to_string()),
                location: None,
                workplace_id: Some("wp:ent-1".to_string()),
                workplace_location: None,
                operational: true,
            }),
        ],
        // Noon of the world: the residents work at this hour.
        12000,
        BTreeSet::new(),
    );
    let outcome = engine.plan_tick(1, false, BTreeSet::new());
    assert_eq!(outcome.plans.len(), 1, "the engine hires a free resident");
    match &outcome.plans[0].body {
        Plan::AssignWork(plan) => {
            assert_eq!(plan.npc_id, "7");
            assert_eq!(plan.enterprise_id.as_deref(), Some("ent-1"));
            assert_eq!(plan.workplace_id.as_deref(), Some("wp:ent-1"));
        }
        other => panic!("unexpected plan: {:?}", other),
    }
}

#[test]
fn an_old_snapshot_is_migrated_forward() {
    let legacy = serde_json::json!({
        "schema_version": 1,
        "engine_tick": 12,
        "game_time": 100,
        "npcs": {
            "npc-00000001": {
                "id": "npc-00000001",
                "name": "РЎС‚Р°СЂС‹Р№ Р¶РёС‚РµР»СЊ",
                "gender": "male",
                "age_years": 30,
                "wage": 20,
                "status": "Idle"
            }
        }
    });
    let mut value = legacy;
    let applied = migrations::migrate_value(&mut value, 1, kingdom_engine_core::SCHEMA_VERSION)
        .expect("migration works");
    assert_eq!(applied.len(), 2);
    assert_eq!(value["schema_version"], kingdom_engine_core::SCHEMA_VERSION);
    let npc = &value["npcs"]["npc-00000001"];
    assert!(npc.get("traits").is_some(), "the traits are added by the migration");
    assert!(npc.get("needs").is_some(), "the needs are added by the migration");
    assert_eq!(npc["wage_per_day"], 20, "the old wage field becomes the daily wage");
    assert_eq!(npc["arrears"], 0, "the arrears are added by the migration");
}

#[test]
fn an_export_can_be_imported_again() {
    let engine = engine();
    engine.submit_observations(vec![npc_observation("7", "РЁР°С…С‚С‘СЂ", "miner")], 0, BTreeSet::new());
    let (json, checksum) = engine.export_snapshot();
    assert_eq!(checksum.len(), 64);
    let outcome = engine.import_snapshot(&json, true);
    assert!(!outcome.applied, "a dry run changes nothing");
    assert_eq!(outcome.entities, 1);
    let outcome = engine.import_snapshot(&json, false);
    assert!(outcome.applied);
    assert_eq!(engine.snapshot(false).npc_count, 1);
}

#[test]
fn a_corrupted_snapshot_is_detected() {
    let directory = std::env::temp_dir().join(format!("kingdom-engine-corrupt-{}", std::process::id()));
    let storage = FileStorage::new(directory.clone());
    storage.save(&kingdom_engine_core::EngineState::default()).expect("state saved");
    let snapshot = storage.snapshot_path();
    let payload = std::fs::read_to_string(&snapshot).expect("snapshot readable");
    std::fs::write(&snapshot, payload.replace("\"engine_tick\": 0", "\"engine_tick\": 9")).expect("snapshot written");
    let error: StorageError = storage.load().expect_err("the checksum must fail");
    assert!(matches!(error, StorageError::Corrupt { .. }), "unexpected error: {:?}", error);
}

#[test]
fn the_engine_reports_a_degraded_state_without_observations() {
    let engine = engine();
    for _ in 0..30 {
        engine.plan_tick(1, false, BTreeSet::new());
    }
    let health = engine.health();
    assert!(health.degraded, "without observations the engine must report that it is degraded");
    assert!(!health.healthy);
}

#[test]
fn the_goods_leave_the_source_only_after_the_real_handover() {
    let engine = engine();
    // The goods really lie in the raw storage of the enterprise.
    engine.submit_observations(
        vec![stock_observation("wh-raw", "minecraft:stone", 10)],
        0,
        BTreeSet::new(),
    );
    let plan = Plan::DeliverGoods(kingdom_engine_core::plans::DeliverGoodsPlan {
        npc_id: "7".to_string(),
        from_storage: "wh-raw".to_string(),
        to_storage: "wh-site".to_string(),
        resources: ResourceVec::single("minecraft:stone", 10),
        priority: 0,
    });
    let envelope = kingdom_engine_core::plans::PlanEnvelope::new(1, 100, plan);
    let plan_id = envelope.plan_id.as_str().to_string();
    let dedup_key = envelope.dedup_key.clone();
    engine.with_state(|state| {
        state.plans.register(envelope);
        state.logistics.transit.insert(
            "7|wh-raw|wh-site".to_string(),
            kingdom_engine_core::domain::world::Transit {
                plan_id: plan_id.clone(),
                route: "7|wh-raw|wh-site".to_string(),
                carrier: "7".to_string(),
                from: "wh-raw".to_string(),
                to: "wh-site".to_string(),
                resources: ResourceVec::single("minecraft:stone", 10),
                site_id: None,
                opened_tick: 1,
            },
        );
    });
    // Before the handover the goods stay in the source.
    let before = engine.with_state(|state| {
        state
            .warehouses
            .get(&kingdom_engine_core::ids::WarehouseId::external("wh-raw"))
            .map(|warehouse| warehouse.contents.get("minecraft:stone"))
    });
    assert_eq!(before, Some(10), "the goods do not leave the source before the handover");

    engine.acknowledge_plan(PlanAck {
        plan_id,
        dedup_key,
        applied: true,
        reason: "the goods were handed over".to_string(),
        actual_amount: Money::from_copper(0),
        resources: Vec::new(),
        engine_tick: 1,
    });
    let after = engine.with_state(|state| {
        state
            .warehouses
            .get(&kingdom_engine_core::ids::WarehouseId::external("wh-raw"))
            .map(|warehouse| warehouse.contents.get("minecraft:stone"))
    });
    assert_eq!(after, Some(0), "the goods leave the source with the handover");
}

#[test]
fn the_operations_survive_the_restart_of_the_engine() {
    let dir = std::env::temp_dir().join(format!("kingdom-engine-operations-{}", std::process::id()));
    let _ = std::fs::remove_dir_all(&dir);
    let config = EngineConfig {
        data_dir: dir.clone(),
        workers: 1,
        plan_ttl_ticks: 1000,
        autosave_ticks: 1000,
        seed: 42,
        ephemeral: false,
    };
    {
        let engine = Engine::new(config.clone()).expect("engine starts");
        engine.submit_observations(
            vec![
                working_npc_observation("7", "Шахтёр", "miner", 0),
                cash_desk_observation("ent-1", 500),
                purse_observation("7", 120),
            ],
            1000,
            BTreeSet::new(),
        );
        let first = engine.plan_tick(1, true, BTreeSet::new());
        assert!(first.plans.is_empty(), "the first hour pays nothing yet");
        // The resident really worked one hour: the wage follows the work.
        engine.submit_observations(
            vec![working_npc_observation("7", "Шахтёр", "miner", 1000)],
            2000,
            BTreeSet::new(),
        );
        let outcome = engine.plan_tick(1, true, BTreeSet::new());
        assert!(!outcome.plans.is_empty(), "the engine plans the wage of the worker");
        engine.save().expect("the state is saved");
    }
    // The engine starts again with the same data directory.
    let engine = Engine::new(config).expect("engine starts");
    let balances = engine.with_state(|state| {
        (
            state.ledger.balance_of("enterprise:ent-1:cash"),
            state.ledger.balance_of("npc:7"),
        )
    });
    assert_eq!(balances.0, Money::from_copper(495), "the paid wage is not paid twice");
    assert_eq!(balances.1, Money::from_copper(125));
    assert!(engine.ledger_is_balanced());
    let _ = std::fs::remove_dir_all(&dir);
}