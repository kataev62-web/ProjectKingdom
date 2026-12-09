//! Kingdom Engine server.
//!
//! The engine is a standalone process: the Java mod connects to it over gRPC
//! and exchanges observations and plans with it.

use kingdom_engine_server::config::Config;
use kingdom_engine_server::service::EngineService;

use std::net::SocketAddr;
use std::path::PathBuf;
use std::sync::Arc;

use clap::{Parser, Subcommand};
use kingdom_engine_core::api::Engine;
use kingdom_engine_proto::v1::kingdom_engine_server::KingdomEngineServer;
use tracing::{info, warn};
use tracing_subscriber::EnvFilter;


#[derive(Parser, Debug)]
#[command(name = "kingdom-engine", version, about = "Kingdom Engine - server core of Project Kingdom")]
struct Cli {
    /// Path of the configuration file.
    #[arg(long, default_value = "config/engine.toml")]
    config: PathBuf,

    /// Overrides the address of the gRPC server.
    #[arg(long)]
    listen: Option<String>,

    #[command(subcommand)]
    command: Option<Command>,
}

#[derive(Subcommand, Debug)]
enum Command {
    /// Starts the gRPC server (default).
    Serve,
    /// Runs a headless simulation and prints the result.
    Simulate {
        /// Number of ticks to simulate.
        #[arg(long, default_value_t = 100)]
        ticks: u64,
        /// Prints the produced plans.
        #[arg(long, default_value_t = false)]
        verbose: bool,
    },
    /// Exports the persisted state as JSON.
    Snapshot {
        /// File the snapshot is written to.
        #[arg(long)]
        out: Option<PathBuf>,
    },
    /// Imports a state from a JSON file.
    Import {
        /// File with the state.
        #[arg(long)]
        file: PathBuf,
        /// Only checks the file without applying it.
        #[arg(long, default_value_t = false)]
        dry_run: bool,
    },
    /// Migrates the persisted state to another schema version.
    Migrate {
        /// Target schema version.
        #[arg(long, default_value_t = kingdom_engine_core::SCHEMA_VERSION)]
        target: u32,
        #[arg(long, default_value_t = false)]
        dry_run: bool,
    },
}

#[tokio::main]
async fn main() -> anyhow::Result<()> {
    tracing_subscriber::fmt()
        .with_env_filter(EnvFilter::try_from_default_env().unwrap_or_else(|_| EnvFilter::new("info")))
        .init();

    let cli = Cli::parse();
    let config = Config::load(&cli.config)?;
    let engine = Arc::new(Engine::new(config.engine_config())?);

    match cli.command.unwrap_or(Command::Serve) {
        Command::Serve => serve(engine, config, cli.listen).await,
        Command::Simulate { ticks, verbose } => simulate(engine, ticks, verbose),
        Command::Snapshot { out } => snapshot(engine, out),
        Command::Import { file, dry_run } => import(engine, file, dry_run),
        Command::Migrate { target, dry_run } => migrate(engine, target, dry_run),
    }
}

async fn serve(engine: Arc<Engine>, config: Config, listen: Option<String>) -> anyhow::Result<()> {
    let address: SocketAddr = match listen {
        Some(value) => value.parse()?,
        None => format!("{}:{}", config.server.host, config.server.port).parse()?,
    };
    info!(%address, workers = config.server.workers, "starting Kingdom Engine");

    let service = EngineService::new(Arc::clone(&engine));
    let server = tonic::transport::Server::builder()
        .add_service(KingdomEngineServer::new(service))
        .serve_with_shutdown(address, shutdown_signal());

    // Periodic autosave of the state.
    let autosave = {
        let engine = Arc::clone(&engine);
        let interval = config.server.autosave_ticks.max(100);
        tokio::spawn(async move {
            let mut ticker = tokio::time::interval(std::time::Duration::from_millis(interval as u64 * 50));
            loop {
                ticker.tick().await;
                if let Err(error) = engine.save() {
                    warn!(%error, "autosave failed");
                }
            }
        })
    };

    let result = server.await;
    autosave.abort();
    engine.save()?;
    result?;
    Ok(())
}

async fn shutdown_signal() {
    #[cfg(unix)]
    {
        let mut term = tokio::signal::unix::signal(tokio::signal::unix::SignalKind::terminate())
            .expect("install SIGTERM handler");
        tokio::select! {
            _ = tokio::signal::ctrl_c() => {},
            _ = term.recv() => {},
        }
    }
    #[cfg(not(unix))]
    let _ = tokio::signal::ctrl_c().await;
}

fn simulate(engine: Arc<Engine>, ticks: u64, verbose: bool) -> anyhow::Result<()> {
    for _ in 0..ticks {
        engine.enqueue_background_work();
        let outcome = engine.plan_tick(1, true, Default::default());
        if verbose {
            for plan in &outcome.plans {
                println!("plan {} {} {}", plan.kind.as_str(), plan.plan_id.as_str(), plan.dedup_key);
            }
            for event in &outcome.events {
                println!("event {} {} {}", event.kind, event.subject, event.detail);
            }
        }
    }
    let snapshot = engine.snapshot(true);
    println!("tick: {}", snapshot.engine_tick);
    println!("residents: {}", snapshot.npc_count);
    println!("enterprises: {}", snapshot.enterprise_count);
    println!("settlements: {}", snapshot.settlement_count);
    println!("nations: {}", snapshot.nation_count);
    println!("banks: {}", snapshot.bank_count);
    println!("open plans: {}", snapshot.open_plans);
    println!("money supply: {}", snapshot.money_supply.copper());
    engine.save()?;
    Ok(())
}

fn snapshot(engine: Arc<Engine>, out: Option<PathBuf>) -> anyhow::Result<()> {
    let (json, checksum) = engine.export_snapshot();
    match out {
        Some(path) => {
            if let Some(parent) = path.parent() {
                std::fs::create_dir_all(parent)?;
            }
            std::fs::write(&path, json)?;
            println!("snapshot written to {} (sha256 {})", path.display(), checksum);
        }
        None => println!("{}", json),
    }
    Ok(())
}

fn import(engine: Arc<Engine>, file: PathBuf, dry_run: bool) -> anyhow::Result<()> {
    let json = std::fs::read_to_string(&file)?;
    let outcome = engine.import_snapshot(&json, dry_run);
    println!("applied: {}, entities: {}, message: {}", outcome.applied, outcome.entities, outcome.message);
    if outcome.applied {
        engine.save()?;
    }
    Ok(())
}

fn migrate(engine: Arc<Engine>, target: u32, dry_run: bool) -> anyhow::Result<()> {
    let outcome = engine.migrate(target, dry_run);
    println!(
        "applied: {}, {} -> {}, message: {}",
        outcome.applied, outcome.from_version, outcome.to_version, outcome.message
    );
    if outcome.applied {
        engine.save()?;
    }
    Ok(())
}
