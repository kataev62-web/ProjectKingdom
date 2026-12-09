"""Verified release installation shared by server, graphical launcher and packaging."""
import contextlib
import hashlib
import json
import os
from pathlib import Path, PurePosixPath
import re
import shutil
import stat
import tempfile
import tomllib
import urllib.request
import zipfile


HERE = Path(__file__).resolve().parent
FORGE = "1.20.1-47.4.10"
SHIP_IDS = {"shippyships", "shippy_ships", "shippy"}


def sha(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def read_json(path, default=None):
    return json.loads(path.read_text(encoding="utf-8")) if path.exists() else default


def atomic(path, data):
    path.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.NamedTemporaryFile(dir=path.parent, delete=False) as f:
        temp = Path(f.name)
        try:
            f.write(data)
            f.flush()
            os.fsync(f.fileno())
        except BaseException:
            temp.unlink(missing_ok=True)
            raise
    try:
        os.replace(temp, path)
    finally:
        temp.unlink(missing_ok=True)


def write_json(path, obj):
    atomic(path, (json.dumps(obj, ensure_ascii=False, indent=2) + "\n").encode())


def safe(root, name):
    parts = PurePosixPath(name)
    if not name or str(parts) != name or parts.is_absolute() or ".." in parts.parts or "\\" in name or ":" in name or name == ".":
        raise ValueError(f"Недопустимый путь {name!r}")
    current = root
    for part in parts.parts:
        current = current / part
        if current.is_symlink():
            raise ValueError(f"Символическая ссылка {current}")
    return current


@contextlib.contextmanager
def exclusive(path):
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("a+b") as handle:
        try:
            if os.name == "nt":
                import msvcrt
                if not path.stat().st_size:
                    handle.write(b"0")
                    handle.flush()
                handle.seek(0)
                msvcrt.locking(handle.fileno(), msvcrt.LK_NBLCK, 1)
            else:
                import fcntl
                fcntl.flock(handle, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except OSError as e:
            raise RuntimeError(f"Экземпляр занят ({path.name}).") from e
        yield


def get_file(row, destination, sources):
    digest = row["sha256"]
    if not re.fullmatch(r"[0-9a-f]{64}", digest):
        raise ValueError("В манифесте отсутствует SHA-256")
    name = row["name"]
    if Path(name).name != name or "/" in name or "\\" in name:
        raise ValueError("Недопустимое имя файла")
    destination.parent.mkdir(parents=True, exist_ok=True)
    for source in sources:
        local = safe(source, name)
        if local.is_file() and sha(local) == digest:
            shutil.copyfile(local, destination)
            break
    else:
        url = row.get("url", "")
        if not url.startswith("https://"):
            raise ValueError(f"Для релиза нужен проверенный файл {name} ({digest})")
        request = urllib.request.Request(url, headers={"User-Agent": "ProjectKingdom/24"})
        with urllib.request.urlopen(request, timeout=90) as response, destination.open("wb") as out:
            if not response.geturl().startswith("https://"):
                raise ValueError("Загрузка требует HTTPS")
            shutil.copyfileobj(response, out, 1024 * 1024)
    if sha(destination) != digest:
        raise ValueError(f"Повреждён файл {name}")


def mod_ids(jar):
    with zipfile.ZipFile(jar) as archive:
        try:
            meta = tomllib.loads(archive.read("META-INF/mods.toml").decode("utf-8-sig"))
        except KeyError:
            return set()
    return {mod["modId"] for mod in meta.get("mods", [])}


def managed(path):
    return (path.startswith("mods/") and path.endswith(".jar")
            or path.startswith("config/")
            or path.startswith("resourcepacks/")
            or path == "bin/kingdom-engine")


def recover(root):
    tx = safe(root, ".kingdom/transaction")
    plan = read_json(tx / "changes.json", [])
    if tx.exists() and not (tx / "committed").exists():
        for path, previously in reversed(plan):
            target = safe(root, path)
            old = safe(tx / "old", path)
            if old.exists():
                target.parent.mkdir(parents=True, exist_ok=True)
                os.replace(old, target)
            elif not previously:
                target.unlink(missing_ok=True)
    if tx.exists():
        shutil.rmtree(tx)


def synchronize(root, entries, sources, *, migrate_mods=False):
    """Stage all bytes, journal replacements, commit the ownership record last."""
    root = Path(root).resolve()
    root.mkdir(parents=True, exist_ok=True)
    state = safe(root, ".kingdom/installed.json")
    with exclusive(safe(root, ".kingdom/install.lock")):
        recover(root)
        known = read_json(state, {})
        if not isinstance(known, dict) or any(not managed(path) for path in known):
            raise ValueError("Повреждён список файлов установки")
        tx = safe(root, ".kingdom/transaction")
        tx.mkdir()
        try:
            wanted = {}
            changes = []
            staged_ids = set()
            for rel, row in entries:
                target = safe(root, rel)
                if rel in wanted or not managed(rel):
                    raise ValueError(f"Повторяющийся или служебный путь {rel}")
                wanted[rel] = row["sha256"]
                current = target
                if not target.is_file() or sha(target) != row["sha256"]:
                    current = safe(tx / "new", rel)
                    get_file(row, current, sources)
                    changes.append(rel)
                if migrate_mods and rel.startswith("mods/") and rel.endswith(".jar"):
                    ids = mod_ids(current)
                    if ids & (SHIP_IDS | staged_ids):
                        raise ValueError(f"Конфликт модов {ids & (SHIP_IDS | staged_ids)}")
                    staged_ids.update(ids)
            remove = set(known) - wanted.keys()
            if migrate_mods:
                for jar in (root / "mods").glob("*.jar"):
                    rel = "mods/" + jar.name
                    if rel not in wanted and mod_ids(safe(root, rel)) & (staged_ids | SHIP_IDS):
                        remove.add(rel)
            changes += sorted(remove)
            manifest = ".kingdom/installed.json"
            write_json(safe(tx / "new", manifest), wanted)
            changes.append(manifest)
            plan = [(rel, safe(root, rel).exists()) for rel in changes]
            write_json(tx / "changes.json", plan)
            for rel, existed in plan:
                target = safe(root, rel)
                if existed:
                    backup = safe(tx / "old", rel)
                    backup.parent.mkdir(parents=True, exist_ok=True)
                    os.replace(target, backup)
                incoming = safe(tx / "new", rel)
                if incoming.exists():
                    target.parent.mkdir(parents=True, exist_ok=True)
                    os.replace(incoming, target)
            atomic(tx / "committed", b"1")
        finally:
            recover(root)


def release(bundle):
    lock = read_json(bundle / "release.json")
    if not lock or lock.get("forge") != FORGE:
        raise ValueError("Нужен полный выпуск Project Kingdom для Forge " + FORGE)
    return lock


def entries(lock, side):
    return [(row["path"], row) for row in lock["files"] if row["side"] in ("both", side)]


def sources(bundle, root):
    return [bundle / "files", root / "mods", root / ".kingdom" / "cache"]
