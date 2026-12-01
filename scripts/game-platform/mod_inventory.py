#!/usr/bin/env python3
"""Compare exported Forge mods folders and record versions and SHA-256."""

import argparse
import hashlib
import json
from pathlib import Path
import re
import sys
import tomllib
import zipfile


def scan(directory):
    if not directory.is_dir():
        raise ValueError(f"Mods directory missing: {directory}")
    mods = {}
    files = sorted(directory.glob("*.jar"))
    if not files:
        raise ValueError(f"No JAR files in {directory}")
    for path in files:
        with path.open("rb") as stream:
            checksum = hashlib.file_digest(stream, "sha256").hexdigest()
        with zipfile.ZipFile(path) as archive:
            metadata = tomllib.loads(archive.read("META-INF/mods.toml").decode("utf-8-sig"))
            manifest = ""
            if "META-INF/MANIFEST.MF" in archive.namelist():
                manifest = archive.read("META-INF/MANIFEST.MF").decode("utf-8", errors="replace")
            manifest = re.sub(r"\r?\n ", "", manifest)
            version = re.search(r"^Implementation-Version: ([^\r\n]+)", manifest, re.M | re.I)
        for mod in metadata["mods"]:
            mod_id = mod["modId"]
            if re.sub("[^a-z]", "", mod_id.lower()) in {"firmacivilization", "alekiniftyships", "niftyships"}:
                raise ValueError(f"Excluded mod: {mod_id} in {path.name}")
            if mod_id in mods:
                raise ValueError(f"Duplicate mod {mod_id}: {mods[mod_id]['file']}, {path.name}")
            declared = mod["version"]
            if declared == "${file.jarVersion}" and version:
                declared = version[1]
            mods[mod_id] = {"file": path.name, "version": declared, "sha256": checksum}
    return mods


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("client_mods", type=Path)
    parser.add_argument("server_mods", type=Path)
    parser.add_argument("--client-only", action="append", default=[], metavar="MOD_ID")
    parser.add_argument("--server-only", action="append", default=[], metavar="MOD_ID")
    args = parser.parse_args()
    try:
        client, server = scan(args.client_mods), scan(args.server_mods)
    except (OSError, ValueError, KeyError, zipfile.BadZipFile) as exc:
        parser.exit(2, f"{exc}\n")
    client_only = client.keys() - server.keys()
    server_only = server.keys() - client.keys()
    problems = {
        "client_only_unapproved": sorted(client_only - set(args.client_only)),
        "server_only_unapproved": sorted(server_only - set(args.server_only)),
        "stale_client_exceptions": sorted(set(args.client_only) - client_only),
        "stale_server_exceptions": sorted(set(args.server_only) - server_only),
        "different_shared_mods": sorted(
            mod_id for mod_id in client.keys() & server.keys()
            if client[mod_id]["sha256"] != server[mod_id]["sha256"]
        ),
    }
    json.dump({"client": client, "server": server, "problems": problems}, sys.stdout,
              indent=2, sort_keys=True)
    print()
    return int(any(problems.values()))


if __name__ == "__main__":
    raise SystemExit(main())
