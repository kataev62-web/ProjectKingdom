//! Typed identifiers used across the Kingdom Engine.
//!
//! Identifiers are stable strings. The engine generates them deterministically
//! (`<prefix>-<counter>`) so that a replayed simulation produces the same ids.

use std::fmt;

use serde::{Deserialize, Serialize};

macro_rules! id_type {
    ($name:ident, $prefix:literal, $doc:literal) => {
        #[doc = $doc]
        #[derive(Clone, Debug, PartialEq, Eq, PartialOrd, Ord, Hash, Serialize, Deserialize)]
        pub struct $name(String);

        impl $name {
            /// Deterministic identifier built from a monotonically increasing counter.
            pub fn sequenced(seq: u64) -> Self {
                Self(format!("{}-{:08}", $prefix, seq))
            }

            /// Identifier taken verbatim from the Java mod.
            pub fn external(value: impl Into<String>) -> Self {
                Self(value.into())
            }

            pub fn as_str(&self) -> &str {
                &self.0
            }

            pub fn into_inner(self) -> String {
                self.0
            }
        }

        impl fmt::Display for $name {
            fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
                f.write_str(&self.0)
            }
        }

        impl From<String> for $name {
            fn from(value: String) -> Self {
                Self(value)
            }
        }

        impl From<&str> for $name {
            fn from(value: &str) -> Self {
                Self(value.to_string())
            }
        }
    };
}

id_type!(NpcId, "npc", "Identifier of a resident NPC.");
id_type!(HouseholdId, "house", "Identifier of a household.");
id_type!(EnterpriseId, "ent", "Identifier of an enterprise (mine, sawmill, farm...).");
id_type!(SettlementId, "set", "Identifier of a settlement.");
id_type!(NationId, "nat", "Identifier of a nation (state).");
id_type!(BankId, "bank", "Identifier of a bank.");
id_type!(PlotId, "plot", "Identifier of a land plot.");
id_type!(BuildingId, "bld", "Identifier of a building.");
id_type!(WorkplaceId, "wp", "Identifier of a workplace inside an enterprise.");
id_type!(WarehouseId, "wh", "Identifier of a warehouse.");
id_type!(RouteId, "route", "Identifier of a logistics route.");
id_type!(ShipmentId, "ship", "Identifier of a shipment in transit.");
id_type!(NodeId, "node", "Identifier of a logistics node (settlement or building).");
id_type!(LoanId, "loan", "Identifier of a bank loan.");
id_type!(PlanId, "plan", "Identifier of an issued plan.");
id_type!(JobId, "job", "Identifier of a background simulation job.");
id_type!(TaskId, "task", "Identifier of a work task assigned to an NPC.");

/// Chunk coordinates of the overworld (or any dimension).
///
/// The chunk is written as a compact string, because JSON only accepts strings
/// as the keys of an object: the activity of the chunks is a map of the state.
#[derive(Clone, Debug, PartialEq, Eq, PartialOrd, Ord, Hash)]
pub struct ChunkKey {
    pub dimension: String,
    pub x: i32,
    pub z: i32,
}

impl Serialize for ChunkKey {
    fn serialize<S: serde::Serializer>(&self, serializer: S) -> Result<S::Ok, S::Error> {
        serializer.collect_str(self)
    }
}

impl<'de> Deserialize<'de> for ChunkKey {
    fn deserialize<D: serde::Deserializer<'de>>(deserializer: D) -> Result<Self, D::Error> {
        // The object form of the old snapshots stays readable.
        #[derive(Deserialize)]
        #[serde(untagged)]
        enum Repr {
            Text(String),
            Fields { dimension: String, x: i32, z: i32 },
        }
        match Repr::deserialize(deserializer)? {
            Repr::Text(text) => parse_chunk_key(&text).map_err(serde::de::Error::custom),
            Repr::Fields { dimension, x, z } => Ok(ChunkKey { dimension, x, z }),
        }
    }
}

/// Reads the compact form `dimension:x,z` of a chunk key.
fn parse_chunk_key(text: &str) -> Result<ChunkKey, String> {
    let (dimension, coordinates) = text
        .rsplit_once(':')
        .ok_or_else(|| format!("wrong chunk key {text}"))?;
    let (x, z) = coordinates
        .split_once(',')
        .ok_or_else(|| format!("wrong chunk key {text}"))?;
    let x = x
        .parse::<i32>()
        .map_err(|_| format!("wrong chunk key {text}"))?;
    let z = z
        .parse::<i32>()
        .map_err(|_| format!("wrong chunk key {text}"))?;
    Ok(ChunkKey { dimension: dimension.to_string(), x, z })
}

impl ChunkKey {
    pub fn new(dimension: impl Into<String>, x: i32, z: i32) -> Self {
        Self { dimension: dimension.into(), x, z }
    }
}

impl std::fmt::Display for ChunkKey {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        write!(f, "{}:{},{}", self.dimension, self.x, self.z)
    }
}

impl Default for ChunkKey {
    fn default() -> Self {
        Self { dimension: "minecraft:overworld".to_string(), x: 0, z: 0 }
    }
}

/// Position of an entity or building inside the world.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Location {
    pub dimension: String,
    pub x: f64,
    pub y: f64,
    pub z: f64,
}

impl Location {
    pub fn chunk(&self) -> ChunkKey {
        ChunkKey::new(self.dimension.clone(), (self.x / 16.0).floor() as i32, (self.z / 16.0).floor() as i32)
    }
}

/// Engine side counter used to mint deterministic identifiers.
#[derive(Clone, Debug, Default, PartialEq, Eq, Serialize, Deserialize)]
pub struct IdSequence {
    pub counter: u64,
}

impl IdSequence {
    pub fn next(&mut self) -> u64 {
        self.counter += 1;
        self.counter
    }
}
