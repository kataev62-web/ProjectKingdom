#!/usr/bin/env python3
"""Validate and extract first-party Sponge v2 blueprints; no world block edits."""
import argparse
import base64
import collections
import gzip
import hashlib
import io
import json
import os
from pathlib import Path
import re
import struct

HERE = Path(__file__).resolve().parent
LIMIT = 65536
MAX_GZIP = 2 * 1024 * 1024

def read_nbt(raw):
    stream = io.BytesIO(raw)
    def take(n):
        if n < 0 or n > 12 * 1024 * 1024:
            raise ValueError("NBT length")
        result = stream.read(n)
        if len(result) != n:
            raise ValueError("Truncated NBT")
        return result
    def num(fmt):
        return struct.unpack(fmt, take(struct.calcsize(fmt)))[0]
    def string():
        return take(num(">H")).decode("utf-8")
    def value(kind, depth=0):
        if depth > 8:
            raise ValueError("NBT nesting")
        if kind == 2:
            return num(">h")
        if kind == 3:
            return num(">i")
        if kind == 7:
            return take(num(">i"))
        if kind == 11:
            count = num(">i")
            if not 0 <= count <= 4096:
                raise ValueError("NBT int array")
            return [num(">i") for _ in range(count)]
        if kind == 10:
            result = {}
            while True:
                tag = num(">B")
                if not tag:
                    return result
                key = string()
                if key in result:
                    raise ValueError("Duplicate tag")
                result[key] = value(tag, depth + 1)
        raise ValueError("Unsupported tag: " + str(kind))
    if num(">B") != 10 or string() != "Schematic":
        raise ValueError("Wrong NBT root")
    root = value(10)
    if stream.read(1):
        raise ValueError("Trailing NBT")
    return root

def validate(blob, level):
    if not 30 <= len(blob) <= MAX_GZIP:
        raise ValueError("Compressed size")
    with gzip.GzipFile(fileobj=io.BytesIO(blob)) as stream:
        raw = stream.read(12 * 1024 * 1024 + 1)
    if len(raw) > 12 * 1024 * 1024:
        raise ValueError("Expanded size")
    root = read_nbt(raw)
    w, h, z = (root[k] for k in ("Width", "Height", "Length"))
    if root["Version"] != 2 or root["DataVersion"] != 3465:
        raise ValueError("Version")
    if [w,h,z] != level["size_xyz"] or not all(1 <= n <= 48 for n in (w,h,z)) or w*h*z > LIMIT:
        raise ValueError("Dimensions")
    if root["Offset"] != [0,0,0]:
        raise ValueError("Offset")
    palette = root["Palette"]
    if root["PaletteMax"] != len(palette) or set(palette.values()) != set(range(len(palette))):
        raise ValueError("Palette")
    allowed = {
        "air", "cobblestone", "stone_bricks", "spruce_planks", "spruce_log",
        "white_terracotta", "dark_oak_planks", "glass", "oak_planks", "iron_bars",
        "oak_fence", "chiseled_stone_bricks", "bricks", "stone",
        "spruce_stairs[facing=east,half=bottom,shape=straight,waterlogged=false]",
        "spruce_stairs[facing=west,half=bottom,shape=straight,waterlogged=false]"
    }
    if not set(palette).issubset({"minecraft:" + s for s in allowed}):
        raise ValueError("Unapproved state")
    inverse = {i:s for s,i in palette.items()}
    # Catalog palettes are intentionally <128, so all varints are one byte.
    data = root["BlockData"]
    if len(data) != w*h*z or any(i not in inverse for i in data):
        raise ValueError("BlockData")
    counts = collections.Counter(inverse[i] for i in data)
    counts.pop("minecraft:air", None)
    if not counts or dict(counts) != level["materials_blockstates"]:
        raise ValueError("Materials")
    for role, coordinates in level["manual_slots"].items():
        points = coordinates if isinstance(coordinates[0], list) else [coordinates]
        for x,y,p in points:
            if not (0 <= x < w and 1 <= y < h and 0 <= p < z):
                raise ValueError("Slot bounds")
            if inverse[data[(y*z+p)*w+x]] != "minecraft:air" or inverse[data[((y-1)*z+p)*w+x]] == "minecraft:air":
                raise ValueError("Slot occupancy/support")
    return sum(counts.values())

def load():
    catalog = json.loads((HERE / "catalog.json").read_text(encoding="utf-8"))
    if catalog["schema_version"] != 1:
        raise ValueError("Catalog schema")
    plans = {}
    for building in catalog["catalog"]:
        expected = 3 if building["enterprise"] else 1
        levels = building["levels"]
        if [p["level"] for p in levels] != list(range(1, expected+1)):
            raise ValueError("Levels")
        end = 0
        for level in levels:
            name = level["schematic"]
            if not re.fullmatch(r"[a-z0-9_-]{1,48}\.schem", name) or name in plans:
                raise ValueError("Duplicate/invalid file")
            x,y,z = level["offset_from_base"]
            if x < end or y or z:
                raise ValueError("Annex overlap")
            end = x + level["size_xyz"][0]
            plans[name] = level
    out = {}
    for entry in catalog["files"]:
        name = entry["name"]
        if name not in plans or name in out:
            raise ValueError("Unexpected file")
        blob = base64.b64decode(entry["gzip_nbt_base64"], validate=True)
        count = validate(blob, plans[name])
        out[name] = (blob, count)
    if set(out) != set(plans) or len(out) != 48:
        raise ValueError("Incomplete catalog")
    return out

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, help="Extract into staging directory")
    parser.add_argument("--world", type=Path, help="Install into existing world/data/kingdom_schematics; server offline")
    args = parser.parse_args()
    if args.output and args.world:
        parser.error("Choose only one destination")
    files = load()
    target = args.output
    if args.world:
        if not (args.world / "level.dat").is_file():
            parser.error("World level.dat not found")
        target = args.world / "data" / "kingdom_schematics"
    if target:
        if target.is_symlink():
            raise ValueError("Symlink target")
        target.mkdir(parents=True, exist_ok=True)
        existing = list(target.glob("*.schem"))
        if args.world and len({p.name for p in existing} | set(files)) > 64:
            raise ValueError("Existing importer exposes only 64 plans; select a smaller subset from staging")
        # Preflight every file before writing anything. No overwrite.
        for name, (blob, _) in files.items():
            p = target / name
            if p.is_symlink() or (p.exists() and (not p.is_file() or p.read_bytes() != blob)):
                raise ValueError("Existing different file: " + name)
        for name, (blob, _) in files.items():
            p = target / name
            if not p.exists():
                with p.open("xb") as f:
                    f.write(blob)
    for name, (blob, count) in sorted(files.items()):
        print(name, count, hashlib.sha256(blob).hexdigest())
    print("PASS: %d schematics, %d non-air cells; Forge runtime NOT tested" %
          (len(files), sum(n for _,n in files.values())))

if __name__ == "__main__":
    main()
