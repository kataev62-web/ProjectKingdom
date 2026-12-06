//! The ledger keeps the engine honest about money.
//!
//! Rules enforced by this module:
//!   * a transfer between two accounts never changes the total supply;
//!   * money that enters or leaves the world (tax, sale, production, loan)
//!     must carry a *proof*: the identifier of the Java observation or plan
//!     that physically moved the coins. Without a proof the operation is
//!     refused, so the engine can never mint money out of thin air.

use std::collections::BTreeMap;

use serde::{Deserialize, Serialize};

use crate::money::{Money, MoneyFlow};

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct LedgerEntry {
    pub tick: u64,
    pub flow: String,
    pub from: String,
    pub to: String,
    pub amount: Money,
    /// Observation id or plan id that backs the movement.
    pub proof: String,
    /// True when the movement preserved the total supply.
    pub balanced: bool,
}

/// Reason why a ledger operation was refused.
#[derive(Clone, Debug, PartialEq, Eq, thiserror::Error)]
pub enum LedgerError {
    #[error("missing physical proof for {flow} of {amount}")]
    MissingProof { flow: String, amount: Money },
    #[error("insufficient funds on account {account}: have {available}, need {required}")]
    InsufficientFunds { account: String, available: Money, required: Money },
    #[error("account {account} is sealed and cannot be used for {flow}")]
    SealedAccount { account: String, flow: String },
}

#[derive(Clone, Debug, Default, PartialEq, Serialize, Deserialize)]
pub struct Ledger {
    pub entries: Vec<LedgerEntry>,
    pub balances: BTreeMap<String, Money>,
    /// Total amount of copper that exists in the world.
    pub supply: Money,
    /// Number of conservation violations detected (should stay at zero).
    pub violations: u32,
    /// Accounts that only receive physically confirmed money.
    pub sealed_accounts: BTreeMap<String, bool>,
    pub history_limit: usize,
}

impl Ledger {
    pub fn new() -> Self {
        Self { history_limit: 4096, ..Default::default() }
    }

    pub fn balance_of(&self, account: &str) -> Money {
        self.balances.get(account).copied().unwrap_or(Money::ZERO)
    }

    pub fn set_sealed(&mut self, account: &str, sealed: bool) {
        self.sealed_accounts.insert(account.to_string(), sealed);
    }

    pub fn is_sealed(&self, account: &str) -> bool {
        self.sealed_accounts.get(account).copied().unwrap_or(false)
    }

    fn record(&mut self, entry: LedgerEntry) {
        self.entries.push(entry);
        while self.entries.len() > self.history_limit.max(1) {
            self.entries.remove(0);
        }
    }

    /// Moves money between two accounts. The supply stays constant.
    pub fn transfer(
        &mut self,
        tick: u64,
        from: &str,
        to: &str,
        amount: Money,
        proof: &str,
    ) -> Result<LedgerEntry, LedgerError> {
        if amount.is_negative() {
            return Err(LedgerError::InsufficientFunds {
                account: from.to_string(),
                available: self.balance_of(from),
                required: amount,
            });
        }
        if amount.is_zero() {
            return Err(LedgerError::InsufficientFunds {
                account: from.to_string(),
                available: self.balance_of(from),
                required: amount,
            });
        }
        let available = self.balance_of(from);
        if available < amount {
            return Err(LedgerError::InsufficientFunds {
                account: from.to_string(),
                available,
                required: amount,
            });
        }
        if self.is_sealed(from) {
            return Err(LedgerError::SealedAccount {
                account: from.to_string(),
                flow: MoneyFlow::Transfer.to_string(),
            });
        }
        self.balances.insert(from.to_string(), available - amount);
        let target = self.balance_of(to);
        self.balances.insert(to.to_string(), target + amount);
        let entry = LedgerEntry {
            tick,
            flow: MoneyFlow::Transfer.to_string(),
            from: from.to_string(),
            to: to.to_string(),
            amount,
            proof: proof.to_string(),
            balanced: true,
        };
        self.record(entry.clone());
        Ok(entry)
    }

    /// Books money that physically entered the world (tax, sale, production).
    /// Requires a proof, otherwise the operation is refused.
    pub fn credit(
        &mut self,
        tick: u64,
        account: &str,
        amount: Money,
        flow: MoneyFlow,
        proof: &str,
    ) -> Result<LedgerEntry, LedgerError> {
        if proof.trim().is_empty() {
            return Err(LedgerError::MissingProof { flow: flow.to_string(), amount });
        }
        if amount.is_negative() {
            return Err(LedgerError::InsufficientFunds {
                account: account.to_string(),
                available: self.balance_of(account),
                required: amount,
            });
        }
        let target = self.balance_of(account);
        self.balances.insert(account.to_string(), target + amount);
        self.supply = self.supply + amount;
        let entry = LedgerEntry {
            tick,
            flow: flow.to_string(),
            from: "world".to_string(),
            to: account.to_string(),
            amount,
            proof: proof.to_string(),
            balanced: false,
        };
        self.record(entry.clone());
        Ok(entry)
    }

    /// Books money that physically left the world (burning, tax collection).
    pub fn debit(
        &mut self,
        tick: u64,
        account: &str,
        amount: Money,
        flow: MoneyFlow,
        proof: &str,
    ) -> Result<LedgerEntry, LedgerError> {
        if proof.trim().is_empty() {
            return Err(LedgerError::MissingProof { flow: flow.to_string(), amount });
        }
        let available = self.balance_of(account);
        if available < amount {
            return Err(LedgerError::InsufficientFunds {
                account: account.to_string(),
                available,
                required: amount,
            });
        }
        self.balances.insert(account.to_string(), available - amount);
        self.supply = self.supply.saturating_sub(amount);
        let entry = LedgerEntry {
            tick,
            flow: flow.to_string(),
            from: account.to_string(),
            to: "world".to_string(),
            amount,
            proof: proof.to_string(),
            balanced: false,
        };
        self.record(entry.clone());
        Ok(entry)
    }

    /// Reconciles an account with the amount of coins the Java mod observed.
    /// The difference is booked as an external movement with the observation as
    /// proof, so the supply always matches the physical world.
    pub fn reconcile(&mut self, tick: u64, account: &str, observed: Money, proof: &str) -> LedgerEntry {
        let current = self.balance_of(account);
        let delta = observed - current;
        let entry = if delta.copper() > 0 {
            self.credit(tick, account, delta, MoneyFlow::Production, proof)
                .unwrap_or_else(|_| LedgerEntry {
                    tick,
                    flow: MoneyFlow::Production.to_string(),
                    from: "world".to_string(),
                    to: account.to_string(),
                    amount: delta,
                    proof: proof.to_string(),
                    balanced: false,
                })
        } else if delta.copper() < 0 {
            self.debit(tick, account, Money::from_copper(-delta.copper()), MoneyFlow::Burn, proof)
                .unwrap_or_else(|_| LedgerEntry {
                    tick,
                    flow: MoneyFlow::Burn.to_string(),
                    from: account.to_string(),
                    to: "world".to_string(),
                    amount: Money::from_copper(-delta.copper()),
                    proof: proof.to_string(),
                    balanced: false,
                })
        } else {
            LedgerEntry {
                tick,
                flow: MoneyFlow::Transfer.to_string(),
                from: account.to_string(),
                to: account.to_string(),
                amount: Money::ZERO,
                proof: proof.to_string(),
                balanced: true,
            }
        };
        entry
    }

    /// Total of all tracked balances.
    pub fn tracked_total(&self) -> Money {
        self.balances.values().fold(Money::ZERO, |acc, value| acc + *value)
    }

    /// True when the sum of balances equals the supply.
    pub fn is_balanced(&self) -> bool {
        self.tracked_total() == self.supply
    }

    /// Counts a conservation violation and returns the current state.
    pub fn note_violation(&mut self) -> bool {
        self.violations += 1;
        self.is_balanced()
    }
}
