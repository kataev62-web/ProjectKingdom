#!/usr/bin/env python3
"""Build and smoke-test a new revision from a stopped, isolated Forge server."""

import argparse
import hashlib
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile


def copy_mods(manifest, package, destination):
    destination.mkdir()
    names = set()
    for line in manifest.read_text(encoding="utf-8").splitlines():
        match = re.fullmatch(r"([a-f0-9]{64})  ([A-Za-z0-9_][A-Za-z0-9_.+ -]*\.jar)", line)
        if not match:
            raise ValueError(f"Malformed SHA256SUMS row: {line!r}")
        digest, name = match.groups()
        if name.casefold() in names:
            raise ValueError(f"Duplicate JAR: {name}")
        names.add(name.casefold())
        jar = package / name
        if not jar.is_file() or jar.is_symlink():
            raise ValueError(f"Missing regular JAR: {jar}")
        target = destination / name
        shutil.copyfile(jar, target)
        with target.open("rb") as stream:
            if hashlib.file_digest(stream, "sha256").hexdigest() != digest:
                raise ValueError(f"SHA-256 mismatch: {name}")
    if not names or names != {p.name.casefold() for p in package.glob("*.jar")}:
        raise ValueError("The manifest must cover every JAR in the package.")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("stopped_test_server", type=Path)
    parser.add_argument("package", type=Path, help="directory with SHA256SUMS and all target JARs")
    parser.add_argument("new_revision", type=Path, help="new directory beside the stopped server")
    args = parser.parse_args()
    source = args.stopped_test_server.resolve()
    target = args.new_revision.absolute()
    if target.parent.resolve() != source.parent or target.exists() or target.is_symlink():
        parser.error("Choose a fresh sibling directory for the new revision.")
    if not source.is_dir() or not (source / "server.properties").is_file():
        parser.error("Provide a stopped, isolated Forge server directory.")
    smoke = Path(__file__).resolve().parents[1] / "npc-unified-life/smoke.py"
    try:
        # Keep the stopped source as the rollback snapshot. Failed candidates are temporary.
        with tempfile.TemporaryDirectory(prefix=".kingdom-update-", dir=source.parent) as temp:
            temporary = Path(temp)
            mods = temporary / "mods"
            copy_mods(args.package / "SHA256SUMS", args.package, mods)
            candidate = temporary / "server"
            for path in source.rglob("*"):
                if path.is_symlink():
                    raise ValueError(f"Server snapshots must contain regular files: {path}")
            shutil.copytree(source, candidate)
            if (candidate / "mods").exists():
                shutil.rmtree(candidate / "mods")
            mods.rename(candidate / "mods")
            check = subprocess.run(
                [sys.executable, str(smoke), str(candidate), "--forge", "47.4.10"],
                check=False,
            )
            if check.returncode:
                log = candidate / "npc-dedicated-smoke.log"
                if log.is_file():
                    with tempfile.NamedTemporaryFile(prefix="kingdom-failed-smoke-", suffix=".log",
                                                     dir=source.parent, delete=False) as copy:
                        with log.open("rb") as stream:
                            shutil.copyfileobj(stream, copy)
                        print(f"Failed startup log: {copy.name}", file=sys.stderr)
                return 1
            if target.exists() or target.is_symlink():
                raise ValueError(f"Revision already exists: {target}")
            candidate.rename(target)
    except (OSError, ValueError) as exc:
        parser.exit(2, f"{exc}\n")
    print(f"Verified revision: {target}\nRollback snapshot: {source}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
