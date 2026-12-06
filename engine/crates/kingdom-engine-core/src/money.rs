//! Money representation.
//!
//! The engine never creates money on its own: balances are bookkeeping over
//! physically sealed coin piles owned by the Java mod. Copper is the base
//! unit (1 copper coin = 1 unit).

use serde::{Deserialize, Serialize};

pub type Copper = i64;

/// Amount of money in copper units.
#[derive(Copy, Clone, Debug, Default, PartialEq, Eq, PartialOrd, Ord, Serialize, Deserialize)]
#[serde(transparent)]
pub struct Money(pub Copper);

impl Money {
    pub const ZERO: Money = Money(0);

    pub const fn from_copper(copper: Copper) -> Self {
        Money(copper)
    }

    pub const fn copper(self) -> Copper {
        self.0
    }

    pub fn checked_add(self, other: Money) -> Option<Money> {
        self.0.checked_add(other.0).map(Money)
    }

    pub fn checked_sub(self, other: Money) -> Option<Money> {
        self.0.checked_sub(other.0).map(Money)
    }

    /// Subtract without going below zero.
    pub fn saturating_sub(self, other: Money) -> Money {
        Money(self.0.saturating_sub(other.0))
    }

    pub fn saturating_add(self, other: Money) -> Money {
        Money(self.0.saturating_add(other.0))
    }

    pub fn min(self, other: Money) -> Money {
        Money(self.0.min(other.0))
    }

    pub fn max(self, other: Money) -> Money {
        Money(self.0.max(other.0))
    }

    pub fn is_zero(self) -> bool {
        self.0 == 0
    }

    pub fn is_negative(self) -> bool {
        self.0 < 0
    }

    /// Split into `parts` shares, distributing the remainder to the first shares.
    pub fn split(self, parts: u32) -> Vec<Money> {
        if parts == 0 {
            return Vec::new();
        }
        let base = self.0 / parts as i64;
        let remainder = self.0 - base * parts as i64;
        (0..parts)
            .map(|index| Money(base + if (index as i64) < remainder { 1 } else { 0 }))
            .collect()
    }

    /// Proportional part, rounded down.
    pub fn part(self, numerator: u64, denominator: u64) -> Money {
        if denominator == 0 {
            return Money::ZERO;
        }
        Money(self.0 * numerator as i64 / denominator as i64)
    }
}

impl std::fmt::Display for Money {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        write!(f, "{} copper", self.0)
    }
}

impl std::ops::Add for Money {
    type Output = Money;

    fn add(self, other: Money) -> Money {
        Money(self.0.saturating_add(other.0))
    }
}

impl std::ops::AddAssign for Money {
    fn add_assign(&mut self, other: Money) {
        self.0 = self.0.saturating_add(other.0);
    }
}

impl std::ops::Sub for Money {
    type Output = Money;

    fn sub(self, other: Money) -> Money {
        Money(self.0.saturating_sub(other.0))
    }
}

impl std::ops::SubAssign for Money {
    fn sub_assign(&mut self, other: Money) {
        self.0 = self.0.saturating_sub(other.0);
    }
}

/// Reason why money enters or leaves the engine's world of accounts.
#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub enum MoneyFlow {
    /// Physical transfer between two accounts (never changes total supply).
    Transfer,
    /// Money physically collected by the state (tax, duty) - needs a proof.
    Tax,
    /// Money physically received from a trade - needs a proof.
    Sale,
    /// Money physically created by a production process (smelting) - needs a proof.
    Production,
    /// Money physically destroyed (tax burning, building decay) - needs a proof.
    Burn,
    /// Loan principal issued by a bank - needs a proof.
    Loan,
    /// Loan repayment - needs a proof.
    Repayment,
}

impl MoneyFlow {
    /// Movements that move value inside the economy keep the supply constant.
    pub fn is_internal(self) -> bool {
        matches!(self, MoneyFlow::Transfer)
    }
}

impl std::fmt::Display for MoneyFlow {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        let name = match self {
            MoneyFlow::Transfer => "Transfer",
            MoneyFlow::Tax => "Tax",
            MoneyFlow::Sale => "Sale",
            MoneyFlow::Production => "Production",
            MoneyFlow::Burn => "Burn",
            MoneyFlow::Loan => "Loan",
            MoneyFlow::Repayment => "Repayment",
        };
        f.write_str(name)
    }
}
