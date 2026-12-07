//! Plans: the actions the engine proposes to the Java mod.
//!
//! A plan is never executed by the engine itself. The Java mod verifies the
//! preconditions (tool, reach distance, storage space, money) and reports the
//! real result. Every plan carries a `dedup_key`; the engine refuses to issue
//! the same key twice, which protects against duplicated operations when a
//! connection is retried.

use std::collections::BTreeMap;

use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};

use crate::ids::{Location, PlanId};
use crate::money::Money;
use crate::observations::ResourceAmount;
use crate::resources::ResourceVec;

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub enum PlanKind {
    AssignWork,
    DeliverGoods,
    PayWage,
    CollectTax,
    Trade,
    Construction,
    Logistics,
    Development,
    Bank,
}

impl PlanKind {
    pub fn as_str(&self) -> &'static str {
        match self {
            PlanKind::AssignWork => "assign_work",
            PlanKind::DeliverGoods => "deliver_goods",
            PlanKind::PayWage => "pay_wage",
            PlanKind::CollectTax => "collect_tax",
            PlanKind::Trade => "trade",
            PlanKind::Construction => "construction",
            PlanKind::Logistics => "logistics",
            PlanKind::Development => "development",
            PlanKind::Bank => "bank",
        }
    }
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct AssignWorkPlan {
    pub npc_id: String,
    pub task_id: String,
    pub kind: String,
    pub enterprise_id: Option<String>,
    pub workplace_id: Option<String>,
    pub target_resource: Option<String>,
    pub target_amount: i64,
    pub location: Option<Location>,
    pub required_tool: String,
    pub priority: i32,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct DeliverGoodsPlan {
    pub npc_id: String,
    pub from_storage: String,
    pub to_storage: String,
    pub resources: ResourceVec,
    pub priority: i32,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct PayWagePlan {
    pub npc_id: String,
    pub enterprise_id: Option<String>,
    pub from_account: String,
    pub to_account: String,
    pub amount: Money,
    pub arrears: Money,
    pub is_hourly: bool,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct CollectTaxPlan {
    pub settlement_id: String,
    pub nation_id: Option<String>,
    pub from_account: String,
    pub to_account: String,
    pub amount: Money,
    pub rate: f64,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct TradePlan {
    pub settlement_id: Option<String>,
    pub enterprise_id: Option<String>,
    pub resource: String,
    pub quantity: i64,
    pub unit_price: Money,
    pub max_total_price: Money,
    pub market: String,
    pub is_buy: bool,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct ConstructionPlan {
    pub site_id: String,
    pub settlement_id: Option<String>,
    pub blueprint: String,
    pub enterprise_id: Option<String>,
    pub enterprise_name: Option<String>,
    pub required: ResourceVec,
    pub deliver: ResourceVec,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct LogisticsPlan {
    pub route_id: String,
    pub mode: String,
    pub from_node: String,
    pub to_node: String,
    pub cargo: ResourceVec,
    pub carrier_id: Option<String>,
    pub departure_tick: u64,
    pub arrival_tick: u64,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct DevelopmentPlan {
    pub enterprise_id: String,
    pub settlement_id: Option<String>,
    pub feature: String,
    pub cost: Money,
    pub description: String,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub enum BankAction {
    GrantLoan,
    RepayLoan,
    DepositReserve,
    WithdrawReserve,
}

impl BankAction {
    pub fn as_str(&self) -> &'static str {
        match self {
            BankAction::GrantLoan => "grant_loan",
            BankAction::RepayLoan => "repay_loan",
            BankAction::DepositReserve => "deposit_reserve",
            BankAction::WithdrawReserve => "withdraw_reserve",
        }
    }
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct BankPlan {
    pub bank_id: String,
    pub action: BankAction,
    pub account_id: String,
    pub amount: Money,
    pub interest_rate: f64,
    pub term_ticks: u64,
}

/// The body of a plan.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub enum Plan {
    AssignWork(AssignWorkPlan),
    DeliverGoods(DeliverGoodsPlan),
    PayWage(PayWagePlan),
    CollectTax(CollectTaxPlan),
    Trade(TradePlan),
    Construction(ConstructionPlan),
    Logistics(LogisticsPlan),
    Development(DevelopmentPlan),
    Bank(BankPlan),
}

impl Plan {
    pub fn kind(&self) -> PlanKind {
        match self {
            Plan::AssignWork(_) => PlanKind::AssignWork,
            Plan::DeliverGoods(_) => PlanKind::DeliverGoods,
            Plan::PayWage(_) => PlanKind::PayWage,
            Plan::CollectTax(_) => PlanKind::CollectTax,
            Plan::Trade(_) => PlanKind::Trade,
            Plan::Construction(_) => PlanKind::Construction,
            Plan::Logistics(_) => PlanKind::Logistics,
            Plan::Development(_) => PlanKind::Development,
            Plan::Bank(_) => PlanKind::Bank,
        }
    }

    /// Stable key of the plan. Two plans with the same key describe the same
    /// intent and must never be issued twice.
    pub fn dedup_key(&self) -> String {
        let payload = serde_json::to_string(self).unwrap_or_default();
        let mut hasher = Sha256::new();
        hasher.update(payload.as_bytes());
        let digest = hasher.finalize();
        format!("{:x}", digest)[..32].to_string()
    }
}

/// A plan together with its bookkeeping.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct PlanEnvelope {
    pub plan_id: PlanId,
    pub dedup_key: String,
    pub issued_tick: u64,
    pub expires_tick: u64,
    pub kind: PlanKind,
    pub body: Plan,
}

impl PlanEnvelope {
    pub fn new(tick: u64, ttl_ticks: u64, body: Plan) -> Self {
        let dedup_key = body.dedup_key();
        Self {
            // The tick is part of the identifier: the same intent in a later tick is a
            // new operation (an hourly wage, a daily tax) and must not be swallowed.
            plan_id: PlanId::external(format!("plan-{:08x}-{:016x}", tick, sha16(&dedup_key))),
            dedup_key,
            issued_tick: tick,
            expires_tick: tick + ttl_ticks,
            kind: body.kind(),
            body,
        }
    }
}

fn sha16(input: &str) -> u64 {
    let mut hasher = Sha256::new();
    hasher.update(input.as_bytes());
    let digest = hasher.finalize();
    let mut bytes = [0u8; 8];
    bytes.copy_from_slice(&digest[..8]);
    u64::from_be_bytes(bytes)
}

/// Outcome of a plan as reported by the Java mod.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct PlanAck {
    pub plan_id: String,
    pub dedup_key: String,
    pub applied: bool,
    pub reason: String,
    pub actual_amount: Money,
    pub resources: Vec<ResourceAmount>,
    pub engine_tick: u64,
}

/// Registry of the issued plans, protects against duplicated operations.
#[derive(Clone, Debug, Default, PartialEq, Serialize, Deserialize)]
pub struct PlanRegistry {
    pub issued: BTreeMap<String, PlanEnvelope>,
    pub by_tick: BTreeMap<u64, Vec<String>>,
    pub acknowledged: BTreeMap<String, PlanAck>,
    /// Dedup key -> tick of the last issue. The same key inside one tick is a
    /// duplicate (a repeated delivery), in a later tick it is a new operation.
    pub seen_keys: BTreeMap<String, u64>,
    pub ttl_ticks: u64,
}

impl PlanRegistry {
    pub fn new(ttl_ticks: u64) -> Self {
        Self { ttl_ticks, ..Default::default() }
    }

    /// Registers a plan. Returns `false` when the same intent was already issued
    /// inside the same tick.
    pub fn register(&mut self, envelope: PlanEnvelope) -> bool {
        if self.seen_keys.get(&envelope.dedup_key) == Some(&envelope.issued_tick) {
            return false;
        }
        self.seen_keys.insert(envelope.dedup_key.clone(), envelope.issued_tick);
        self.by_tick.entry(envelope.issued_tick).or_default().push(envelope.plan_id.as_str().to_string());
        self.issued.insert(envelope.plan_id.as_str().to_string(), envelope);
        true
    }

    /// True when the key was already issued inside the given tick.
    pub fn is_known_key(&self, dedup_key: &str, tick: u64) -> bool {
        self.seen_keys.get(dedup_key) == Some(&tick)
    }

    pub fn acknowledge(&mut self, ack: PlanAck) -> bool {
        if self.acknowledged.contains_key(&ack.plan_id) {
            return false;
        }
        self.acknowledged.insert(ack.plan_id.clone(), ack);
        true
    }

    pub fn is_acknowledged(&self, plan_id: &str) -> bool {
        self.acknowledged.contains_key(plan_id)
    }

    pub fn plans_of_tick(&self, tick: u64) -> Vec<&PlanEnvelope> {
        match self.by_tick.get(&tick) {
            Some(ids) => ids.iter().filter_map(|id| self.issued.get(id)).collect(),
            None => Vec::new(),
        }
    }

    /// Removes plans that are neither acknowledged nor fresh.
    pub fn prune(&mut self, tick: u64) {
        let ttl = self.ttl_ticks;
        let expired: Vec<String> = self
            .issued
            .iter()
            .filter(|(id, envelope)| envelope.expires_tick + ttl < tick && !self.acknowledged.contains_key(*id))
            .map(|(id, _)| id.clone())
            .collect();
        for id in expired {
            self.issued.remove(&id);
        }
    }

    pub fn open_plans(&self) -> usize {
        self.issued.len().saturating_sub(self.acknowledged.len())
    }
}
