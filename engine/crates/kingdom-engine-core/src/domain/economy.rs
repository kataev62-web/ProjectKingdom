//! Enterprises, banks and the market.

use std::collections::{BTreeMap, BTreeSet, VecDeque};

use serde::{Deserialize, Serialize};

use crate::ids::{BankId, BuildingId, EnterpriseId, LoanId, Location, NationId, NpcId, SettlementId, WarehouseId, WorkplaceId};
use crate::money::Money;
use crate::resources::ResourceVec;

/// A workplace inside an enterprise (a mine gallery, a field, a smithy bench...).
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Workplace {
    pub id: WorkplaceId,
    pub kind: String,
    pub building: Option<BuildingId>,
    pub assigned: Option<NpcId>,
    pub slots: u32,
    pub location: Option<Location>,
    /// Additional workplaces unlocked by development.
    pub unlocked: bool,
}

/// A production order inside an enterprise.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct ProductionOrder {
    pub id: String,
    pub resource: String,
    pub quantity: i64,
    pub produced: i64,
    pub assigned: Option<NpcId>,
    pub required_tool: String,
    pub active: bool,
}

/// Production state of an enterprise.
#[derive(Clone, Debug, Default, PartialEq, Serialize, Deserialize)]
pub struct ProductionState {
    pub orders: Vec<ProductionOrder>,
    pub completed_total: u64,
    pub last_output: ResourceVec,
}

/// Development level of an enterprise: levels unlock floors and workplaces.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Development {
    pub level: u32,
    pub features: BTreeSet<String>,
    pub workplaces_unlocked: u32,
    pub levels_unlocked: u32,
    pub invested: Money,
}

impl Default for Development {
    fn default() -> Self {
        Self { level: 1, features: BTreeSet::new(), workplaces_unlocked: 1, levels_unlocked: 1, invested: Money::ZERO }
    }
}

impl Development {
    /// Cost of the next level, growing with the current level.
    pub fn next_level_cost(&self) -> Money {
        Money::from_copper(120 * (self.level as i64 + 1) * (self.level as i64 + 1))
    }

    pub fn can_level_up(&self, max_level: u32) -> bool {
        self.level < max_level
    }
}

/// An enterprise: a mine, a sawmill, a farm, a smithy, a market or a port.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Enterprise {
    pub id: EnterpriseId,
    pub name: String,
    /// `mine`, `sawmill`, `farm`, `smithy`, `market`, `trading_post`, `port`, `bank`.
    pub kind: String,
    pub settlement: Option<SettlementId>,
    pub nation: Option<NationId>,
    pub workers: Vec<NpcId>,
    pub workplaces: BTreeMap<WorkplaceId, Workplace>,
    pub buildings: Vec<BuildingId>,
    pub raw_storage: WarehouseId,
    pub cash_desk: Money,
    pub production: ProductionState,
    pub development: Development,
    /// Money reserved for the next wage run.
    pub wage_reserve: Money,
    pub arrears_pool: Money,
    pub last_wage_tick: u64,
    pub operational: bool,
}

impl Enterprise {
    pub fn new(id: EnterpriseId, name: impl Into<String>, kind: impl Into<String>) -> Self {
        Self {
            id,
            name: name.into(),
            kind: kind.into(),
            settlement: None,
            nation: None,
            workers: Vec::new(),
            workplaces: BTreeMap::new(),
            buildings: Vec::new(),
            raw_storage: WarehouseId::external(format!("{}-raw", "ent")),
            cash_desk: Money::ZERO,
            production: ProductionState::default(),
            development: Development::default(),
            wage_reserve: Money::ZERO,
            arrears_pool: Money::ZERO,
            last_wage_tick: 0,
            operational: true,
        }
    }

    pub fn free_workplaces(&self) -> usize {
        self.workplaces
            .values()
            .filter(|workplace| workplace.assigned.is_none() && workplace.unlocked)
            .count()
    }

    pub fn profession_kind(&self) -> crate::domain::npc::ProfessionKind {
        crate::domain::npc::ProfessionKind::from_id(&self.kind)
    }
}

/// A warehouse holding physical items.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Warehouse {
    pub id: WarehouseId,
    /// `enterprise`, `settlement`, `household`, `bank`.
    pub owner_kind: String,
    pub owner_id: String,
    pub contents: ResourceVec,
    pub capacity: i64,
    pub sealed: bool,
}

impl Warehouse {
    pub fn free_capacity(&self) -> i64 {
        (self.capacity - self.contents.total()).max(0)
    }

    pub fn is_full(&self) -> bool {
        self.free_capacity() <= 0
    }
}

/// Status of a bank.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub enum BankStatus {
    Solvent,
    AtRisk,
    Bankrupt,
}

/// A loan issued by a bank.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Loan {
    pub id: LoanId,
    pub debtor_id: String,
    pub amount: Money,
    pub interest_rate: f64,
    pub issued_tick: u64,
    pub due_tick: u64,
    pub repaid: Money,
    pub defaulted: bool,
}

impl Loan {
    pub fn outstanding(&self) -> Money {
        Money::from_copper((self.amount.copper() - self.repaid.copper()).max(0))
    }

    pub fn interest_due(&self) -> Money {
        Money::from_copper((self.outstanding().copper() as f64 * self.interest_rate) as i64)
    }
}

/// A bank with deposits, loans and reserves.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Bank {
    pub id: BankId,
    pub name: String,
    pub settlement: Option<SettlementId>,
    pub nation: Option<NationId>,
    /// Deposits per account id (npc, enterprise, settlement).
    pub deposits: BTreeMap<String, Money>,
    pub loans: BTreeMap<LoanId, Loan>,
    /// Coins physically kept as reserve.
    pub reserves: Money,
    /// Capital of the bank owners.
    pub capital: Money,
    /// Annual interest paid to depositors.
    pub deposit_rate: f64,
    /// Annual interest charged to borrowers.
    pub loan_rate: f64,
    pub status: BankStatus,
    pub last_interest_tick: u64,
}

impl Bank {
    pub fn new(id: BankId, name: impl Into<String>) -> Self {
        Self {
            id,
            name: name.into(),
            settlement: None,
            nation: None,
            deposits: BTreeMap::new(),
            loans: BTreeMap::new(),
            reserves: Money::ZERO,
            capital: Money::ZERO,
            deposit_rate: 0.03,
            loan_rate: 0.12,
            status: BankStatus::Solvent,
            last_interest_tick: 0,
        }
    }

    pub fn total_deposits(&self) -> Money {
        self.deposits.values().fold(Money::ZERO, |acc, value| acc + *value)
    }

    pub fn total_outstanding(&self) -> Money {
        self.loans.values().fold(Money::ZERO, |acc, loan| acc + loan.outstanding())
    }

    /// A bank is at risk when the reserve cannot cover the deposits.
    pub fn evaluate_status(&mut self) -> BankStatus {
        self.status = if self.reserves < self.total_deposits() {
            BankStatus::AtRisk
        } else if self.capital.is_zero() && self.loans.is_empty() {
            BankStatus::Bankrupt
        } else {
            BankStatus::Solvent
        };
        self.status
    }
}

/// Price of a single resource.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Price {
    pub resource: String,
    pub base: Money,
    pub current: Money,
    /// How strongly the price reacts to a supply surplus.
    pub elasticity: f64,
    /// Random walk amplitude applied per market tick.
    pub volatility: f64,
}

/// One point of the price history.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct PricePoint {
    pub tick: u64,
    pub resource: String,
    pub price: Money,
}

/// The market of the whole world: prices, demand and supply.
#[derive(Clone, Debug, Default, PartialEq, Serialize, Deserialize)]
pub struct Market {
    pub prices: BTreeMap<String, Price>,
    /// Demand per resource, filled by observed consumption.
    pub demand: BTreeMap<String, i64>,
    /// Supply per resource, filled by observed production.
    pub supply: BTreeMap<String, i64>,
    pub history: VecDeque<PricePoint>,
    pub history_limit: usize,
    pub price_index: f64,
}

impl Market {
    pub fn with_history_limit(limit: usize) -> Self {
        Self { history_limit: limit, price_index: 1.0, ..Default::default() }
    }

    pub fn ensure_price(&mut self, resource: &str, base: Money) {
        self.prices.entry(resource.to_string()).or_insert(Price {
            resource: resource.to_string(),
            base,
            current: base,
            elasticity: 0.5,
            volatility: 0.02,
        });
    }

    pub fn price_of(&self, resource: &str) -> Money {
        self.prices.get(resource).map(|price| price.current).unwrap_or(Money::ZERO)
    }

    /// Recomputes prices from the observed supply/demand ratio.
    pub fn recompute(&mut self, tick: u64) {
        let mut index_sum = 0.0;
        let mut index_count = 0.0;
        let resources: Vec<String> = self.prices.keys().cloned().collect();
        for resource in resources {
            let supply = self.supply.get(&resource).copied().unwrap_or(0);
            let demand = self.demand.get(&resource).copied().unwrap_or(0);
            let (price, base) = {
                let entry = self.prices.get_mut(&resource).expect("resource exists");
                let base = entry.base.copper() as f64;
                let ratio = if supply <= 0 { 2.0 } else { demand as f64 / supply as f64 };
                let factor = 1.0 + entry.elasticity * (ratio - 1.0).clamp(-0.5, 1.0);
                let next = ((base * factor).max(1.0)).round() as i64;
                (Money::from_copper(next), base)
            };
            self.prices.insert(
                resource.clone(),
                Price {
                    resource: resource.clone(),
                    base: Money::from_copper(base as i64),
                    current: price,
                    elasticity: self.prices.get(&resource).map(|p| p.elasticity).unwrap_or(0.5),
                    volatility: self.prices.get(&resource).map(|p| p.volatility).unwrap_or(0.02),
                },
            );
            index_sum += price.copper() as f64 / base.max(1.0);
            index_count += 1.0;
            self.history.push_back(PricePoint { tick, resource, price });
        }
        while self.history.len() > self.history_limit.max(1) {
            self.history.pop_front();
        }
        if index_count > 0.0 {
            self.price_index = index_sum / index_count;
        }
    }
}
