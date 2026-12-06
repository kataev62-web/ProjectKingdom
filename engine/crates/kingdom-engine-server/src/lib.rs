//! Kingdom Engine server library.
//!
//! The binary of this crate is the gRPC server of the Kingdom Engine. The
//! library part exposes the service implementation so that the integration
//! tests can start the real server on a free port.

pub mod config;
pub mod service;

pub use config::Config;
pub use service::EngineService;
