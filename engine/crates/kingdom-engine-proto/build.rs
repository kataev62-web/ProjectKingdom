use std::path::PathBuf;

fn main() -> Result<(), Box<dyn std::error::Error>> {
    // The workspace root is two levels above the crate (crates/<name>).
    let manifest = PathBuf::from(env!("CARGO_MANIFEST_DIR"));
    let root = manifest
        .parent()
        .and_then(|path| path.parent())
        .map(|path| path.join("proto"))
        .ok_or("cannot resolve the proto root")?;
    let proto = root.join("kingdom").join("v1").join("kingdom_engine.proto");
    println!("cargo:rerun-if-changed={}", proto.display());
    tonic_build::configure()
        .build_server(true)
        .build_client(true)
        .compile_protos(&[proto], &[root])?;
    Ok(())
}
