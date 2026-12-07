"""Coordinated, offline world and simulation checkpoints of one server instance."""
import hashlib
import os
from pathlib import Path
import shutil
import stat
import tempfile
import uuid
import zipfile
from datetime import datetime, timezone
from pkfiles import atomic, read_json, safe, sha, write_json

# Only generated / redistributable installation files are excluded. Custom mod
# state, all dimensions, playerdata, auth database and simulation files travel together.
SKIP = {"mods", "libraries", "bin", "logs", "crash-reports", "debug", "automodpack",
        ".kingdom", "downloads", "versions", "run.sh", "run.bat", "user_jvm_args.txt"}


def persistent(live):
    return {p.name for p in live.iterdir() if p.name not in SKIP and not p.name.endswith("-installer.jar.log")}


def create(root):
    live = root / "runtime"
    folders = persistent(live)
    if not any((live / n / "level.dat").is_file() for n in folders):
        raise ValueError("В экземпляре нет сохранённого мира")
    folder = root / "backups"
    folder.mkdir(exist_ok=True)
    stamp = datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%SZ")
    out = folder / (stamp + "-" + uuid.uuid4().hex[:6] + ".zip")
    temp = out.with_suffix(".partial")
    try:
        checksums = {}
        with zipfile.ZipFile(temp, "w", zipfile.ZIP_DEFLATED, compresslevel=2) as z:
            for name in sorted(folders):
                top = safe(live, name)
                for p in ([top] if top.is_file() else sorted(top.rglob("*"))):
                    rel = p.relative_to(live).as_posix()
                    safe(live, rel)
                    if p.is_dir():
                        continue
                    if not p.is_file():
                        raise ValueError(f"Некорректный файл {p}")
                    checksums[rel] = sha(p)
                    z.write(p, "data/" + rel)
            import json
            z.writestr("checkpoint.json", json.dumps({"instance": read_json(root / "instance.json")["id"],
                                                       "sha256": checksums}))
        os.replace(temp, out)
    finally:
        temp.unlink(missing_ok=True)
    return out


def repair_restore(root):
    live, txn = root / "runtime", root / ".restore"
    if not txn.exists():
        return
    if not (txn / "committed").exists():
        for name, existed in reversed(read_json(txn / "plan.json", [])):
            current, old = safe(live, name), safe(txn / "old", name)
            if old.exists() or not existed:
                if current.is_dir():
                    shutil.rmtree(current)
                elif current.exists():
                    current.unlink()
            if old.exists():
                os.replace(old, current)
    else:
        (root / ".unclean").unlink(missing_ok=True)
    shutil.rmtree(txn)


def restore(root, archive):
    live, txn = root / "runtime", root / ".restore"
    repair_restore(root)
    txn.mkdir()
    try:
        stage = txn / "new"
        stage.mkdir()
        import json
        with zipfile.ZipFile(archive) as z:
            manifest = json.loads(z.read("checkpoint.json"))
            if manifest["instance"] != read_json(root / "instance.json")["id"]:
                raise ValueError("Резервная копия от другого экземпляра")
            expected = manifest["sha256"]
            files = set()
            for member in z.infolist():
                if member.filename == "checkpoint.json":
                    continue
                if not member.filename.startswith("data/") or stat.S_ISLNK(member.external_attr >> 16):
                    raise ValueError("Недопустимый файл в резервной копии")
                name = member.filename[5:]
                dst = safe(stage, name)
                if name not in expected or name in files or name.split("/")[0] in SKIP:
                    raise ValueError(f"Некорректная запись {name}")
                dst.parent.mkdir(parents=True, exist_ok=True)
                with z.open(member) as src, dst.open("xb") as out:
                    shutil.copyfileobj(src, out, 1024 * 1024)
                if sha(dst) != expected[name]:
                    raise ValueError(f"Неверная сумма {name}")
                files.add(name)
            if files != set(expected) or not any(p.name == "level.dat" for p in stage.glob("*/level.dat")):
                raise ValueError("Неполная резервная копия")
        names = sorted(persistent(live) | persistent(stage))
        (txn / "old").mkdir()
        write_json(txn / "plan.json", [(n, safe(live, n).exists()) for n in names])
        for n in names:
            current, incoming = safe(live, n), safe(stage, n)
            if current.exists():
                os.replace(current, txn / "old" / n)
            if incoming.exists():
                os.replace(incoming, current)
        atomic(txn / "committed", b"1")
    finally:
        repair_restore(root)
