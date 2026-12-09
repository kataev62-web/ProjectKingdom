//! Persistence of the engine state.
//!
//! The engine keeps two files in its data directory:
//!   * `snapshot.json` - the full state, written atomically;
//!   * `journal.jsonl` - an append only log of the events that happened.
//!
//! Snapshots carry a schema version and a checksum. Older snapshots are
//! migrated forward by [`migrations`], so an update of the mod never loses
//! the state of an existing world.

use std::fs;
use std::io::Write;
use std::path::{Path, PathBuf};

use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};

use crate::state::{EngineState, SCHEMA_VERSION};

#[derive(Clone, Debug, PartialEq, Eq, thiserror::Error)]
pub enum StorageError {
    #[error("io error at {path}: {message}")]
    Io { path: String, message: String },
    #[error("snapshot is corrupt: {message}")]
    Corrupt { message: String },
    #[error("unsupported schema version {version}")]
    UnsupportedVersion { version: u32 },
    #[error("migration failed: {message}")]
    Migration { message: String },
}

fn io_error(path: &Path, error: std::io::Error) -> StorageError {
    StorageError::Io { path: path.display().to_string(), message: error.to_string() }
}

/// A record of the append only journal.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct JournalRecord {
    pub tick: u64,
    pub kind: String,
    pub subject: String,
    pub detail: String,
    pub amount: i64,
}

impl JournalRecord {
    pub fn new(tick: u64, kind: &str, subject: impl Into<String>, detail: impl Into<String>) -> Self {
        Self { tick, kind: kind.to_string(), subject: subject.into(), detail: detail.into(), amount: 0 }
    }
}

/// Storage backend of the engine.
pub trait EngineStorage: Send + Sync {
    fn save(&self, state: &EngineState) -> Result<(), StorageError>;
    fn load(&self) -> Result<Option<EngineState>, StorageError>;
    fn append_journal(&self, records: &[JournalRecord]) -> Result<(), StorageError>;
    fn read_journal(&self, limit: usize) -> Result<Vec<JournalRecord>, StorageError>;
    fn describe(&self) -> String;
}

/// File based storage of the engine state.
#[derive(Clone, Debug)]
pub struct FileStorage {
    dir: PathBuf,
}

impl FileStorage {
    pub fn new(dir: impl Into<PathBuf>) -> Self {
        Self { dir: dir.into() }
    }

    pub fn dir(&self) -> &Path {
        &self.dir
    }

    pub fn snapshot_path(&self) -> PathBuf {
        self.dir.join("snapshot.json")
    }

    pub fn checksum_path(&self) -> PathBuf {
        self.dir.join("snapshot.sha256")
    }

    pub fn journal_path(&self) -> PathBuf {
        self.dir.join("journal.jsonl")
    }

    fn ensure_dir(&self) -> Result<(), StorageError> {
        fs::create_dir_all(&self.dir).map_err(|error| io_error(&self.dir, error))
    }
}

impl EngineStorage for FileStorage {
    fn save(&self, state: &EngineState) -> Result<(), StorageError> {
        self.ensure_dir()?;
        let payload = serde_json::to_vec_pretty(state)
            .map_err(|error| StorageError::Corrupt { message: error.to_string() })?;
        let checksum = checksum(&payload);
        let temporary = self.snapshot_path().with_extension("json.tmp");
        {
            let mut file = fs::File::create(&temporary).map_err(|error| io_error(&temporary, error))?;
            file.write_all(&payload).map_err(|error| io_error(&temporary, error))?;
            file.sync_all().map_err(|error| io_error(&temporary, error))?;
        }
        // The pending digest lets a restart distinguish a completed atomic replace
        // from corruption, including the window before the canonical digest moves.
        let pending = self.dir.join("snapshot.sha256.next");
        let mut digest = fs::File::create(&pending).map_err(|error| io_error(&pending, error))?;
        digest.write_all(checksum.as_bytes()).map_err(|error| io_error(&pending, error))?;
        digest.sync_all().map_err(|error| io_error(&pending, error))?;
        drop(digest);
        fs::rename(&temporary, self.snapshot_path()).map_err(|error| io_error(&temporary, error))?;
        #[cfg(unix)]
        fs::File::open(&self.dir).and_then(|dir| dir.sync_all()).map_err(|e| io_error(&self.dir, e))?;
        fs::rename(&pending, self.checksum_path()).map_err(|error| io_error(&pending, error))?;
        #[cfg(unix)]
        fs::File::open(&self.dir).and_then(|dir| dir.sync_all()).map_err(|e| io_error(&self.dir, e))?;
        Ok(())
    }

    fn load(&self) -> Result<Option<EngineState>, StorageError> {
        let path = self.snapshot_path();
        if !path.exists() {
            return Ok(None);
        }
        let payload = fs::read(&path).map_err(|error| io_error(&path, error))?;
        if let Ok(expected) = fs::read_to_string(self.checksum_path()) {
            let expected = expected.trim();
            let actual = checksum(&payload);
            let pending = fs::read_to_string(self.dir.join("snapshot.sha256.next")).ok();
            if expected != actual && pending.as_deref() != Some(actual.as_str()) {
                return Err(StorageError::Corrupt {
                    message: format!("checksum mismatch: expected {}, got {}", expected, actual),
                });
            }
        }
        let mut value: serde_json::Value = serde_json::from_slice(&payload)
            .map_err(|error| StorageError::Corrupt { message: error.to_string() })?;
        let from = value
            .get("schema_version")
            .and_then(|value| value.as_u64())
            .unwrap_or(1) as u32;
        if from > SCHEMA_VERSION {
            return Err(StorageError::UnsupportedVersion { version: from });
        }
        if from < SCHEMA_VERSION {
            migrations::migrate_value(&mut value, from, SCHEMA_VERSION)
                .map_err(|error| StorageError::Migration { message: error })?;
        }
        let state: EngineState = serde_json::from_value(value)
            .map_err(|error| StorageError::Corrupt { message: error.to_string() })?;
        Ok(Some(state))
    }

    fn append_journal(&self, records: &[JournalRecord]) -> Result<(), StorageError> {
        if records.is_empty() {
            return Ok(());
        }
        self.ensure_dir()?;
        let mut file = fs::OpenOptions::new()
            .create(true)
            .append(true)
            .open(self.journal_path())
            .map_err(|error| io_error(&self.journal_path(), error))?;
        for record in records {
            let line = serde_json::to_string(record)
                .map_err(|error| StorageError::Corrupt { message: error.to_string() })?;
            writeln!(file, "{}", line).map_err(|error| io_error(&self.journal_path(), error))?;
        }
        Ok(())
    }

    fn read_journal(&self, limit: usize) -> Result<Vec<JournalRecord>, StorageError> {
        let path = self.journal_path();
        if !path.exists() {
            return Ok(Vec::new());
        }
        let content = fs::read_to_string(&path).map_err(|error| io_error(&path, error))?;
        let records: Vec<JournalRecord> = content
            .lines()
            .filter(|line| !line.trim().is_empty())
            .filter_map(|line| serde_json::from_str(line).ok())
            .collect();
        let start = records.len().saturating_sub(limit);
        Ok(records[start..].to_vec())
    }

    fn describe(&self) -> String {
        format!("file:{}", self.dir.display())
    }
}

/// Storage that keeps everything in memory, used by the tests and by the
/// `--ephemeral` mode of the server.
#[derive(Default)]
pub struct MemoryStorage {
    snapshot: std::sync::Mutex<Option<EngineState>>,
    journal: std::sync::Mutex<Vec<JournalRecord>>,
}

impl MemoryStorage {
    pub fn new() -> Self {
        Self::default()
    }
}

impl EngineStorage for MemoryStorage {
    fn save(&self, state: &EngineState) -> Result<(), StorageError> {
        *self.snapshot.lock().expect("lock") = Some(state.clone());
        Ok(())
    }

    fn load(&self) -> Result<Option<EngineState>, StorageError> {
        Ok(self.snapshot.lock().expect("lock").clone())
    }

    fn append_journal(&self, records: &[JournalRecord]) -> Result<(), StorageError> {
        self.journal.lock().expect("lock").extend_from_slice(records);
        Ok(())
    }

    fn read_journal(&self, limit: usize) -> Result<Vec<JournalRecord>, StorageError> {
        let journal = self.journal.lock().expect("lock");
        let start = journal.len().saturating_sub(limit);
        Ok(journal[start..].to_vec())
    }

    fn describe(&self) -> String {
        "memory".to_string()
    }
}

/// Checksum of a snapshot payload.
pub fn checksum(payload: &[u8]) -> String {
    let mut hasher = Sha256::new();
    hasher.update(payload);
    format!("{:x}", hasher.finalize())
}

/// Schema migrations of the engine state.
pub mod migrations {
    use serde_json::{json, Map, Value};

    use crate::state::SCHEMA_VERSION;

    /// Migrates a raw snapshot to the given schema version.
    pub fn migrate_value(value: &mut Value, from: u32, to: u32) -> Result<Vec<String>, String> {
        if from > to {
            return Err(format!("cannot migrate forward from {} to {}", from, to));
        }
        let mut applied = Vec::new();
        let mut version = from;
        while version < to {
            let step = match version {
                1 => migrate_1_to_2,
                2 => migrate_2_to_3,
                other => return Err(format!("no migration from version {}", other)),
            };
            step(value)?;
            version += 1;
            applied.push(format!("{} -> {}", version - 1, version));
        }
        value["schema_version"] = json!(to);
        Ok(applied)
    }

    /// v1 -> v2: residents gained character traits, abilities and a schedule.
    fn migrate_1_to_2(value: &mut Value) -> Result<(), String> {
        let npcs = match value.get_mut("npcs").and_then(|value| value.as_object_mut()) {
            Some(map) => map,
            None => return Ok(()),
        };
        for (_, npc) in npcs.iter_mut() {
            let object = match npc.as_object_mut() {
                Some(object) => object,
                None => continue,
            };
            if !object.contains_key("traits") {
                object.insert("traits".to_string(), default_traits());
            }
            if !object.contains_key("abilities") {
                object.insert("abilities".to_string(), json!({ "skills": {} }));
            }
            if !object.contains_key("schedule") {
                object.insert("schedule".to_string(), default_schedule());
            }
            // v1 stored the daily wage under `wage`.
            if let Some(wage) = object.remove("wage") {
                object.insert("wage_per_day".to_string(), wage);
            }
            if !object.contains_key("needs") {
                object.insert(
                    "needs".to_string(),
                    json!({ "hunger": 1.0, "rest": 1.0, "social": 1.0, "safety": 1.0 }),
                );
            }
        }
        Ok(())
    }

    /// v2 -> v3: arrears, market history limit and plot status normalisation.
    fn migrate_2_to_3(value: &mut Value) -> Result<(), String> {
        if let Some(npcs) = value.get_mut("npcs").and_then(|value| value.as_object_mut()) {
            for (_, npc) in npcs.iter_mut() {
                if let Some(object) = npc.as_object_mut() {
                    if !object.contains_key("arrears") {
                        object.insert("arrears".to_string(), json!(0));
                    }
                    if !object.contains_key("current_task") {
                        object.insert("current_task".to_string(), Value::Null);
                    }
                }
            }
        }
        if let Some(market) = value.get_mut("market").and_then(|value| value.as_object_mut()) {
            if !market.contains_key("history_limit") {
                market.insert("history_limit".to_string(), json!(512));
            }
            if !market.contains_key("price_index") {
                market.insert("price_index".to_string(), json!(1.0));
            }
        }
        if let Some(settlements) = value.get_mut("settlements").and_then(|value| value.as_object_mut()) {
            for (_, settlement) in settlements.iter_mut() {
                let plots = match settlement.get_mut("plots").and_then(|value| value.as_object_mut()) {
                    Some(map) => map,
                    None => continue,
                };
                for (_, plot) in plots.iter_mut() {
                    if let Some(object) = plot.as_object_mut() {
                        if let Some(status) = object.get("status").and_then(|value| value.as_str()) {
                            let normalized = match status {
                                "reserved" | "rezerv" => "reserved",
                                "leased" | "arenda" => "leased",
                                "owned" => "owned",
                                _ => "free",
                            };
                            object.insert("status".to_string(), json!(normalized));
                        }
                    }
                }
            }
        }
        Ok(())
    }

    fn default_traits() -> Value {
        json!({
            "diligence": 0.5,
            "greed": 0.5,
            "loyalty": 0.5,
            "bravery": 0.5,
            "sociability": 0.5,
            "curiosity": 0.5
        })
    }

    fn default_schedule() -> Value {
        let mut entries = Map::new();
        for hour in 0..24u8 {
            let activity = match hour {
                0..=5 => "Sleep",
                6..=7 => "Rest",
                8..=17 => "Work",
                18..=20 => "Socialize",
                21..=22 => "Trade",
                _ => "Idle",
            };
            entries.insert(hour.to_string(), json!(activity));
        }
        json!({ "entries": Value::Object(entries) })
    }

    /// The version the engine currently writes.
    pub fn current_version() -> u32 {
        SCHEMA_VERSION
    }
}
