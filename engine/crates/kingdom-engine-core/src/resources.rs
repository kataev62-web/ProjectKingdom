//! Resource vectors.
//!
//! Resources are identified by Minecraft style names, e.g. `minecraft:iron_ore`
//! or `tfc:rock/gravel/basalt`. Quantities are integers so that the engine
//! can guarantee conservation: no subsystem may create resources, it may only
//! move or consume what an observation reported.

use std::collections::BTreeMap;

use serde::{Deserialize, Serialize};

#[derive(Clone, Debug, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(transparent)]
pub struct ResourceVec(BTreeMap<String, i64>);

impl ResourceVec {
    pub fn new() -> Self {
        Self(BTreeMap::new())
    }

    pub fn from_pairs<I, S>(pairs: I) -> Self
    where
        I: IntoIterator<Item = (S, i64)>,
        S: Into<String>,
    {
        let mut map = BTreeMap::new();
        for (key, amount) in pairs {
            map.insert(key.into(), amount);
        }
        Self(map)
    }

    pub fn single(resource: impl Into<String>, amount: i64) -> Self {
        let mut map = BTreeMap::new();
        map.insert(resource.into(), amount);
        Self(map)
    }

    pub fn get(&self, resource: &str) -> i64 {
        self.0.get(resource).copied().unwrap_or(0)
    }

    pub fn amount_of(&self, resource: &str) -> i64 {
        self.get(resource)
    }

    pub fn contains(&self, resource: &str) -> bool {
        self.0.contains_key(resource)
    }

    pub fn set(&mut self, resource: impl Into<String>, amount: i64) {
        let key = resource.into();
        if amount == 0 {
            self.0.remove(&key);
        } else {
            self.0.insert(key, amount);
        }
    }

    /// Adds the given amounts (may be negative to consume).
    pub fn add(&mut self, other: &ResourceVec) {
        for (key, amount) in &other.0 {
            self.add_amount(key.clone(), *amount);
        }
    }

    /// Adds a single amount.
    pub fn add_amount(&mut self, resource: impl Into<String>, amount: i64) {
        let key = resource.into();
        if amount == 0 {
            return;
        }
        let current = self.0.get(&key).copied().unwrap_or(0);
        let next = current + amount;
        if next == 0 {
            self.0.remove(&key);
        } else {
            self.0.insert(key, next);
        }
    }

    /// Removes the given amounts, returns the amount that could not be taken.
    pub fn remove(&mut self, other: &ResourceVec) -> ResourceVec {
        let mut missing = ResourceVec::new();
        for (key, amount) in &other.0 {
            let current = self.0.get(key).copied().unwrap_or(0);
            let taken = (*amount).min(current);
            let next = current - taken;
            if next == 0 {
                self.0.remove(key);
            } else {
                self.0.insert(key.clone(), next);
            }
            if taken != *amount {
                missing.add_amount(key.clone(), *amount - taken);
            }
        }
        missing
    }

    pub fn total(&self) -> i64 {
        self.0.values().sum()
    }

    pub fn is_empty(&self) -> bool {
        self.0.is_empty()
    }

    pub fn iter(&self) -> impl Iterator<Item = (&String, &i64)> {
        self.0.iter()
    }

    pub fn keys(&self) -> impl Iterator<Item = &String> {
        self.0.keys()
    }

    pub fn len(&self) -> usize {
        self.0.len()
    }

    pub fn is_empty_map(&self) -> bool {
        self.0.is_empty()
    }

    /// Scales every amount by the given factor and rounds towards zero.
    pub fn scaled(&self, factor: f64) -> ResourceVec {
        let mut out = ResourceVec::new();
        for (key, amount) in &self.0 {
            let scaled = ((*amount as f64) * factor).trunc() as i64;
            if scaled != 0 {
                out.add_amount(key.clone(), scaled);
            }
        }
        out
    }

    /// True when this vector covers every amount of `other`.
    pub fn covers(&self, other: &ResourceVec) -> bool {
        other.0.iter().all(|(key, amount)| self.get(key) >= *amount)
    }
}

impl FromIterator<(String, i64)> for ResourceVec {
    fn from_iter<T: IntoIterator<Item = (String, i64)>>(iter: T) -> Self {
        let mut out = ResourceVec::new();
        for (key, amount) in iter {
            out.add_amount(key, amount);
        }
        out
    }
}
