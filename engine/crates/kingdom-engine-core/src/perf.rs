//! Performance layer: work queues, worker threads and load balancing.
//!
//! The engine plans the simulation in parallel. Every job is a pure function
//! of the data it carries, so the workers never touch the shared state; the
//! results are collected and merged by the engine thread.

use std::collections::VecDeque;
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::{Arc, Condvar, Mutex};
use std::thread::JoinHandle;

use serde::{Deserialize, Serialize};

use crate::ids::ChunkKey;

/// Payload of a background job.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub enum JobPayload {
    /// Recompute the price of a resource from the observed supply and demand.
    PriceUpdate {
        resource: String,
        supply: i64,
        demand: i64,
        base_price: i64,
        elasticity: f64,
    },
    /// Advance the production of an enterprise for a number of hours.
    ProductionTick {
        enterprise_id: String,
        hours: u32,
        base_output: i64,
        efficiency: f64,
    },
    /// Advance the shipments of the logistics network.
    ShipmentAdvance { tick: u64 },
    /// Estimate the workload of a chunk that is not loaded.
    ChunkWorkload { chunk: ChunkKey, residents: usize, enterprises: usize },
}

/// A job of the background simulation.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct BackgroundJob {
    pub id: String,
    pub kind: String,
    pub chunk: Option<ChunkKey>,
    /// Lower value means higher priority.
    pub priority: u8,
    pub tick: u64,
    pub payload: JobPayload,
}

/// Result of a background job.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub enum JobResult {
    PriceUpdate { resource: String, price: i64 },
    Production { enterprise_id: String, produced: i64 },
    ShipmentsArrived { shipment_ids: Vec<String> },
    ChunkWorkload { chunk: ChunkKey, pending: u32 },
}

#[derive(Default)]
struct SchedulerInner {
    queue: Mutex<VecDeque<BackgroundJob>>,
    results: Mutex<Vec<JobResult>>,
    signal: Condvar,
    running: AtomicBool,
    queued: AtomicU64,
    completed: AtomicU64,
}

/// Thread pool that executes the background jobs of the engine.
#[derive(Clone)]
pub struct Scheduler {
    inner: Arc<SchedulerInner>,
    handles: Arc<Mutex<Vec<JoinHandle<()>>>>,
    workers: usize,
}

impl Scheduler {
    /// Starts the worker threads.
    pub fn spawn(workers: usize) -> Self {
        let workers = workers.max(1);
        let inner = Arc::new(SchedulerInner {
            running: AtomicBool::new(true),
            ..Default::default()
        });
        let mut handles = Vec::new();
        for index in 0..workers {
            let inner = Arc::clone(&inner);
            let handle = std::thread::Builder::new()
                .name(format!("kingdom-engine-worker-{}", index))
                .spawn(move || worker_loop(inner))
                .expect("spawn worker");
            handles.push(handle);
        }
        Self { inner, handles: Arc::new(Mutex::new(handles)), workers }
    }

    /// Number of worker threads.
    pub fn worker_count(&self) -> usize {
        self.workers
    }

    /// Adds a job to the queue.
    pub fn enqueue(&self, job: BackgroundJob) {
        let mut queue = self.inner.queue.lock().expect("queue lock");
        queue.push_back(job);
        self.inner.queued.fetch_add(1, Ordering::Relaxed);
        self.inner.signal.notify_one();
    }

    /// Adds many jobs.
    pub fn enqueue_all(&self, jobs: Vec<BackgroundJob>) {
        let mut queue = self.inner.queue.lock().expect("queue lock");
        for job in jobs {
            queue.push_back(job);
            self.inner.queued.fetch_add(1, Ordering::Relaxed);
        }
        self.inner.signal.notify_all();
    }

    /// Number of jobs waiting in the queue.
    pub fn queue_depth(&self) -> usize {
        self.inner.queue.lock().expect("queue lock").len()
    }

    /// Total number of completed jobs.
    pub fn completed(&self) -> u64 {
        self.inner.completed.load(Ordering::Relaxed)
    }

    /// Removes and returns the results of the finished jobs.
    pub fn drain_results(&self) -> Vec<JobResult> {
        let mut results = self.inner.results.lock().expect("results lock");
        std::mem::take(&mut *results)
    }

    /// Stops the worker threads and waits for them.
    pub fn shutdown(&self) {
        self.inner.running.store(false, Ordering::Relaxed);
        self.inner.signal.notify_all();
        let mut handles = self.handles.lock().expect("handles lock");
        for handle in handles.drain(..) {
            let _ = handle.join();
        }
    }
}

impl Drop for Scheduler {
    fn drop(&mut self) {
        self.shutdown();
    }
}

fn worker_loop(inner: Arc<SchedulerInner>) {
    loop {
        let job = {
            let mut queue = inner.queue.lock().expect("queue lock");
            while queue.is_empty() {
                if !inner.running.load(Ordering::Relaxed) {
                    return;
                }
                queue = inner.signal.wait(queue).expect("queue lock");
            }
            queue.pop_front()
        };
        let Some(job) = job else { continue };
        let result = execute(&job);
        inner.results.lock().expect("results lock").push(result);
        inner.completed.fetch_add(1, Ordering::Relaxed);
    }
}

/// Executes a job. The function is pure: the job carries all the data it needs.
pub fn execute(job: &BackgroundJob) -> JobResult {
    match &job.payload {
        JobPayload::PriceUpdate { resource, supply, demand, base_price, elasticity } => {
            let ratio = if *supply <= 0 { 2.0 } else { *demand as f64 / *supply as f64 };
            let factor = 1.0 + elasticity * (ratio - 1.0).clamp(-0.5, 1.0);
            let price = ((*base_price as f64) * factor).max(1.0).round() as i64;
            JobResult::PriceUpdate { resource: resource.clone(), price }
        }
        JobPayload::ProductionTick { enterprise_id, hours, base_output, efficiency } => {
            let produced = ((*base_output as f64) * (*hours as f64) * efficiency).floor() as i64;
            JobResult::Production { enterprise_id: enterprise_id.clone(), produced: produced.max(0) }
        }
        JobPayload::ShipmentAdvance { .. } => JobResult::ShipmentsArrived { shipment_ids: Vec::new() },
        JobPayload::ChunkWorkload { chunk, residents, enterprises } => {
            let pending = (*residents as u32).saturating_mul(2) + (*enterprises as u32);
            JobResult::ChunkWorkload { chunk: chunk.clone(), pending }
        }
    }
}

/// Splits the jobs over the workers, balancing the load by priority.
pub fn balance_jobs(jobs: Vec<BackgroundJob>, workers: usize) -> Vec<Vec<BackgroundJob>> {
    let workers = workers.max(1);
    let mut buckets: Vec<Vec<BackgroundJob>> = (0..workers).map(|_| Vec::new()).collect();
    let mut load = vec![0usize; workers];
    let mut sorted = jobs;
    sorted.sort_by_key(|job| job.priority);
    for job in sorted {
        let target = load
            .iter()
            .enumerate()
            .min_by_key(|(_, value)| **value)
            .map(|(index, _)| index)
            .unwrap_or(0);
        load[target] += job.priority.max(1) as usize;
        buckets[target].push(job);
    }
    buckets
}

/// Simple round robin distribution, used by the tests.
pub fn round_robin<T>(items: Vec<T>, workers: usize) -> Vec<Vec<T>> {
    let workers = workers.max(1);
    let mut buckets: Vec<Vec<T>> = (0..workers).map(|_| Vec::new()).collect();
    for (index, item) in items.into_iter().enumerate() {
        buckets[index % workers].push(item);
    }
    buckets
}
