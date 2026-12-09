"""Build two release archives from one locked graph and the exact local build outputs."""
import argparse
import os
from pathlib import Path
import shutil
import sys
import tempfile
import zipfile

from pkfiles import HERE, FORGE, SHIP_IDS, get_file, mod_ids, read_json, sha, write_json


def make(args):
    lock = read_json(HERE / "mods.lock.json")
    if not args.mod.is_file() or "kingdomnpc" not in mod_ids(args.mod):
        raise ValueError("Нужен собранный JAR Project Kingdom")
    if not args.engine.is_file() or not os.access(args.engine, os.X_OK):
        raise ValueError("Нужен исполняемый файл Kingdom Engine")
    sys.path.insert(0, str(HERE.parent / "localization"))
    import install_ru
    args.out.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=args.out) as stage:
        base = Path(stage)
        files = base / "files"
        files.mkdir()
        installer = next(x for x in lock if x["side"] == "installer")
        records = []
        discovered = set()
        for row in lock:
            if row["side"] == "installer":
                continue
            dest = files / row["name"]
            get_file(row, dest, [args.cache])
            ids = mod_ids(dest)
            if (SHIP_IDS | discovered) & ids:
                raise ValueError(f"Конфликт {dest.name}: {ids}")
            discovered.update(ids)
            records.append(dict(row, path="mods/" + row["name"]))
        for mod in ("tfc", "mca", "townstead", "create", "recruits", "siegeworks", "smallships", "automodpack", "spark", "distanthorizons"):
            if mod not in discovered:
                raise ValueError(f"Обязательный мод {mod} отсутствует")
        def built(path, rel, side):
            shutil.copyfile(path, files / path.name)
            records.append(dict(name=path.name, path=rel, side=side, sha256=sha(path)))
        if args.site_mod:
            if args.site_mod.name != "kingdom-pack-integration-1.0.0.jar":
                raise ValueError("Нужен исходный kingdom-pack-integration-1.0.0.jar")
            ids = mod_ids(args.site_mod)
            if not ids or ids & (SHIP_IDS | discovered):
                raise ValueError("Конфликт локального интеграционного мода")
            built(args.site_mod, "mods/" + args.site_mod.name, "both")
        built(args.mod, "mods/" + args.mod.name, "both")
        archive = base / install_ru.NAME
        install_ru.build(archive)
        built(archive, "resourcepacks/" + archive.name, "client")
        for file in sorted((HERE / "common-config").glob("*")):
            built(file, "config/" + file.name, "both")
        engine_name = "kingdom-engine"
        shutil.copy2(args.engine, files / engine_name)
        records.append(dict(name=engine_name, path="bin/" + engine_name, side="server", sha256=sha(files / engine_name)))
        get_file(installer, files / installer["name"], [args.cache])
        write_json(base / "release.json", dict(forge=FORGE, files=records, installer=installer, revision=args.revision))
        for side in ("client", "server"):
            target = args.out / ("ProjectKingdom-" + side + ".zip")
            building = target.with_suffix(".part")
            with zipfile.ZipFile(building, "w", zipfile.ZIP_DEFLATED, compresslevel=1) as z:
                z.write(base / "release.json", "release.json")
                if side == "client" and args.launcher_exe:
                    z.write(args.launcher_exe, "ProjectKingdom.exe", zipfile.ZIP_STORED)
                for name in ("pkfiles.py", "profiles.py", "server.py", "backups.py", "README_RU.md", "connection.json"):
                    z.write(HERE / name, name)
                for path in (HERE / "launcher").rglob("*"):
                    # The build of the executable leaves its temporary folders in
                    # the launcher directory: they never belong to the release.
                    if path.is_file() and not {"__pycache__", "build", "dist"} & set(path.parts):
                        z.write(path, path.relative_to(HERE))
                z.write(HERE.parent / "localization/install_ru.py", "install_ru.py")
                for row in [*records, installer]:
                    # AutoModpack publishes the curated client set from the server package.
                    if side == "client" and row["side"] == "server":
                        continue
                    # Upstream binaries are installed from their pinned URLs by default.
                    if not args.offline and row.get("url"):
                        continue
                    z.write(files / row["name"], "files/" + row["name"], zipfile.ZIP_STORED)
            os.replace(building, target)
            print(target.name, sha(target))


if __name__ == "__main__":
    p = argparse.ArgumentParser(description=__doc__)
    for name in ("mod", "engine", "cache", "out"):
        p.add_argument("--" + name, type=Path, required=True)
    p.add_argument("--revision", required=True)
    p.add_argument("--offline", action="store_true")
    p.add_argument("--launcher-exe", type=Path)
    p.add_argument("--site-mod", type=Path)
    make(p.parse_args())
