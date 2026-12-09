"""Apply explicit performance presets without resetting unrelated player options."""
from pathlib import Path
import re
import tomllib
from pkfiles import atomic, read_json, write_json

PROFILES = {"Слабый": (4, 6, 32), "Средний": (6, 10, 64), "Мощный": (8, 16, 128)}


def edit_table(lines, section, key, value):
    header = "[" + section + "]"
    start = next((i for i, line in enumerate(lines) if line.strip() == header), None)
    if start is None:
        lines.extend(["", header, f"{key} = {value}"])
        return
    stop = next((i for i in range(start + 1, len(lines)) if lines[i].lstrip().startswith("[")), len(lines))
    for i in range(start + 1, stop):
        if re.match(r"^\s*" + re.escape(key) + r"\s*=", lines[i]):
            lines[i] = f"{key} = {value}"
            return
    lines.insert(stop, f"{key} = {value}")


def apply(game, profile):
    _, distance, lod = PROFILES[profile]
    marker = game / ".kingdom/profile.json"
    if read_json(marker) == profile:
        return
    opts = game / "options.txt"
    lines = opts.read_text(encoding="utf-8").splitlines() if opts.exists() else []
    lines = [line for line in lines if not line.startswith("renderDistance:")]
    lines.append(f"renderDistance:{distance}")
    cfg = game / "config/DistantHorizons.toml"
    values = cfg.read_text(encoding="utf-8").splitlines() if cfg.exists() else []
    edit_table(values, "client.advanced.graphics.quality", "lodChunkRenderDistanceRadius", lod)
    edit_table(values, "common.worldGenerator", "enableDistantGeneration", "false")
    result = "\n".join(values) + "\n"
    tomllib.loads(result)
    atomic(cfg, result.encode())
    atomic(opts, ("\n".join(lines) + "\n").encode())
    write_json(marker, profile)
