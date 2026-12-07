//! Configuration of the Kingdom Engine server.

use std::path::{Path, PathBuf};

use kingdom_engine_core::api::EngineConfig;
use serde::{Deserialize, Serialize};

/// Whole configuration file.
#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct Config {
    #[serde(default)]
    pub server: ServerSection,
    #[serde(default)]
    pub engine: EngineSection,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct ServerSection {
    pub host: String,
    pub port: u16,
    /// Number of worker threads of the background simulation.
    pub workers: usize,
    /// How often the engine saves its state, in ticks.
    pub autosave_ticks: u64,
}

impl Default for ServerSection {
    fn default() -> Self {
        Self { host: "127.0.0.1".to_string(), port: 50051, workers: 2, autosave_ticks: 20_000 }
    }
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct EngineSection {
    pub data_dir: PathBuf,
    pub plan_ttl_ticks: u64,
    pub seed: u64,
    pub ephemeral: bool,
}

impl Default for EngineSection {
    fn default() -> Self {
        Self {
            data_dir: PathBuf::from("kingdom-engine-data"),
            plan_ttl_ticks: 1000,
            seed: 0x5EED_1234_ABCD_0001,
            ephemeral: false,
        }
    }
}

impl Default for Config {
    fn default() -> Self {
        Self { server: ServerSection::default(), engine: EngineSection::default() }
    }
}

impl Config {
    /// Loads the configuration from a TOML file, falling back to the defaults.
    pub fn load(path: &Path) -> anyhow::Result<Self> {
        if !path.exists() {
            return Ok(Config::default());
        }
        let content = std::fs::read_to_string(path)?;
        let config: Config = toml::from_str(&content)?;
        Ok(config)
    }

    /// Builds the configuration of the engine core.
    pub fn engine_config(&self) -> EngineConfig {
        EngineConfig {
            data_dir: self.engine.data_dir.clone(),
            workers: self.server.workers.max(1),
            plan_ttl_ticks: self.engine.plan_ttl_ticks,
            autosave_ticks: self.server.autosave_ticks,
            seed: self.engine.seed,
            ephemeral: self.engine.ephemeral,
        }
    }
}
