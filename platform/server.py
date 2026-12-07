"""Project Kingdom dedicated server supervisor for Linux and Java 17."""
import argparse
import contextlib
import os
from pathlib import Path
import shutil
import signal
import socket
import subprocess
import sys
import tempfile
import threading
import time
import uuid
import zipfile
import backups
from pkfiles import HERE, FORGE, atomic, entries, exclusive, get_file, read_json, release, safe, sources, synchronize, write_json

DEFAULTS = {
    "test": dict(bind="127.0.0.1", port=25575, engine_port=50052, auth_port=8767,
                 heap=4, view=6, simulation=4, backup_hours=4),
    "production": dict(bind="", port=15072, engine_port=50051, auth_port=8766,
                       heap=6, view=9, simulation=6, backup_hours=6)
}


def java17():
    exe = os.environ.get("KINGDOM_JAVA_EXE") or shutil.which("java")
    if not exe:
        raise ValueError("Укажите Java 17 в KINGDOM_JAVA_EXE")
    result = subprocess.run([exe, "-version"], capture_output=True, text=True)
    if result.returncode or 'version "17' not in result.stderr + result.stdout:
        raise ValueError("Для Forge требуется Java 17")
    return exe


def no_replace(path, data):
    if not path.exists():
        atomic(path, data.encode())


def install(root, env):
    live = root / "runtime"
    live.mkdir(exist_ok=True, parents=True)
    settings = root / "instance.json"
    cfg = read_json(settings)
    if cfg and cfg["environment"] != env:
        raise ValueError("Для тестового и основного профилей нужны разные каталоги")
    if not cfg:
        cfg = dict(DEFAULTS[env], environment=env, id=str(uuid.uuid4()))
        write_json(settings, cfg)
    backups.repair_restore(root)
    pack = release(HERE)
    atomic(root / ".updating", b"install")
    inputs = sources(HERE, live)
    installer = pack["installer"]
    cache = live / ".kingdom/cache"
    cache.mkdir(parents=True, exist_ok=True)
    args_file = live / f"libraries/net/minecraftforge/forge/{FORGE}/unix_args.txt"
    patched = args_file.parent / f"forge-{FORGE}-server.jar"
    if not args_file.is_file() or not patched.is_file():
        local = cache / installer["name"]
        with tempfile.TemporaryDirectory(dir=cache) as t:
            temp = Path(t) / local.name
            get_file(installer, temp, inputs)
            os.replace(temp, local)
        subprocess.run([java17(), "-jar", str(local), "--installServer"], cwd=live, check=True)
        if not args_file.is_file() or not patched.is_file():
            raise RuntimeError("Установщик Forge не создал unix_args.txt")
    synchronize(live, entries(pack, "server"), inputs, migrate_mods=True)
    (live / "bin/kingdom-engine").chmod(0o755)
    public = live / "automodpack/host-modpack/main"
    staging = root / ".publish-new"
    previous = root / ".publish-old"
    public.parent.mkdir(parents=True, exist_ok=True)
    if previous.exists() and not public.exists():
        os.replace(previous, public)
    shutil.rmtree(previous, ignore_errors=True)
    shutil.rmtree(staging, ignore_errors=True)
    staging.mkdir()
    for name, row in entries(pack, "client"):
        if row["name"].startswith("automodpack-"):
            continue  # Loader bootstrap must already be installed.
        get_file(row, safe(staging, name), inputs + [live / "resourcepacks", public / "mods"])
    if public.exists():
        os.replace(public, previous)
    os.replace(staging, public)
    shutil.rmtree(previous, ignore_errors=True)
    write_json(live / "automodpack/automodpack-server.json",
               dict(DO_NOT_CHANGE_IT=2, modpackName="Project Kingdom", modpackHost=True,
                    generateModpackOnStart=True, syncedFiles=["/config/tfc-common.toml", "/config/create-common.toml"],
                    allowEditsInFiles=["/options.txt", "/config/DistantHorizons.toml"],
                    autoExcludeServerSideMods=True, requireAutoModpackOnClient=True, selfUpdater=False))
    no_replace(live / "server.properties", f"server-ip={cfg['bind']}\nserver-port={cfg['port']}\nonline-mode=true\n"
               f"view-distance={cfg['view']}\nsimulation-distance={cfg['simulation']}\nsync-chunk-writes=true\n"
               f"level-name=world\n" + ("level-type=minecraft:flat\ngenerate-structures=false\n" if env == "test" else ""))
    no_replace(live / "eula.txt", "eula=false\n")
    no_replace(live / "config/engine.toml",
               f'[server]\nhost="127.0.0.1"\nport={cfg["engine_port"]}\nworkers=2\nautosave_ticks=1200\n'
               '[engine]\ndata_dir="kingdom-engine-data"\nephemeral=false\nplan_ttl_ticks=1000\nseed=6840652361967308801\n')
    no_replace(live / "config/kingdom-engine.properties",
               f"engine.enabled=true\nengine.host=127.0.0.1\nengine.port={cfg['engine_port']}\n")
    (root / ".updating").unlink()
    print("Сервер установлен", root, flush=True)


def stop_child(p, minecraft=False):
    if p is None:
        return True
    if p.poll() is None:
        try:
            if minecraft:
                p.stdin.write(b"save-all flush\nstop\n")
                p.stdin.flush()
            else:
                p.terminate()
            p.wait(timeout=180 if minecraft else 20)
        except (BrokenPipeError, subprocess.TimeoutExpired):
            if p.poll() is None:
                p.kill()
                p.wait()
            return False
    return p.returncode == 0


def serve(root):
    live = root / "runtime"
    cfg = read_json(root / "instance.json")
    if not cfg:
        raise ValueError("Сначала установите сервер")
    backups.repair_restore(root)
    if (root / ".updating").exists():
        raise ValueError("Обновление прервано. Повторите установку или обновление.")
    marker = root / ".unclean"
    if marker.exists():
        raise RuntimeError("Предыдущая остановка не подтверждена. Восстановите совместную копию мира и движка.")
    if "eula=true" not in (live / "eula.txt").read_text().splitlines():
        raise ValueError("Для запуска примите EULA Minecraft в runtime/eula.txt")
    if cfg["environment"] == "production" and not any(live.glob("*/level.dat")):
        raise ValueError("Для основного профиля нужен подготовленный мир")
    exe = java17()
    stop_event = threading.Event()
    for sig in (signal.SIGTERM, signal.SIGINT):
        signal.signal(sig, lambda *_: stop_event.set())
    requests = root / "commands"
    requests.mkdir(exist_ok=True)
    for stale in requests.glob("*.request"):
        os.replace(stale, stale.with_suffix(".stale"))
    while not stop_event.is_set():
        atomic(marker, b"running")
        logs = root / "logs"
        logs.mkdir(exist_ok=True)
        eng = auth = game = None
        deadline = time.monotonic() + max(0.01, cfg["backup_hours"]) * 3600
        checkpoint = False
        request = None
        with contextlib.ExitStack() as stack:
            def start(name, command, **kwargs):
                log = stack.enter_context((logs / (name + ".log")).open("ab", buffering=0))
                return subprocess.Popen(command, cwd=live, stdout=log, stderr=subprocess.STDOUT, **kwargs)
            try:
                eng = start("engine", [str(live / "bin/kingdom-engine"), "--config", "config/engine.toml"])
                auth = start("auth", [sys.executable, str(HERE / "launcher/kingdom_auth_service.py"),
                                      "--port", str(cfg["auth_port"]), "--db", str(live / "kingdom-accounts.sqlite3")])
                game = start("minecraft", [exe, "-Xms1G", f"-Xmx{cfg['heap']}G", "-XX:+UseG1GC",
                            f"@libraries/net/minecraftforge/forge/{FORGE}/unix_args.txt", "nogui"], stdin=subprocess.PIPE)
                retry = time.monotonic() + 5
                delay = 5
                while game.poll() is None and not stop_event.wait(0.5):
                    waiting = sorted(requests.glob("*.request"))
                    if waiting:
                        request = waiting[0]
                        cmd = request.read_text().strip()
                        if cmd in ("tps", "engine-status"):
                            path = logs / "minecraft.log"
                            offset = path.stat().st_size
                            game.stdin.write(b"spark tps\n" if cmd == "tps" else b"engine info\n")
                            game.stdin.flush()
                            lines = []
                            for _ in range(30):
                                time.sleep(0.2)
                                with path.open("rb") as log:
                                    log.seek(offset)
                                    lines = log.read().decode(errors="replace").splitlines()
                                if any("CPU usage" in line or "Tick durations" in line or "Kingdom Engine:" in line for line in lines):
                                    break
                            atomic(request.with_suffix(".done"), "\n".join(lines).encode() or "Нет ответа сервера".encode())
                            request.unlink(missing_ok=True)
                            request = None
                            continue
                        if cmd == "stop":
                            stop_event.set()
                            break
                        if cmd == "backup":
                            checkpoint = True
                            break
                    if time.monotonic() >= deadline:
                        checkpoint = True
                        break
                    if eng.poll() is not None and time.monotonic() >= retry:
                        eng = start("engine", [str(live / "bin/kingdom-engine"), "--config", "config/engine.toml"])
                        retry = time.monotonic() + delay
                        delay = min(60, delay * 2)
                    if auth.poll() is not None:
                        raise RuntimeError("Сервис аккаунтов остановился, см. logs/auth.log")
                if game.poll() is not None and game.returncode:
                    raise RuntimeError("Forge завершился с ошибкой, см. logs/minecraft.log")
            finally:
                game_clean = stop_child(game, minecraft=True)
                engine_clean = stop_child(eng)
                if auth is not None and auth.poll() is None:
                    auth.terminate()
                    auth.wait(timeout=20)
                if game_clean and engine_clean and game is not None:
                    marker.unlink(missing_ok=True)
            if marker.exists():
                raise RuntimeError("Аварийная остановка. Состояние сохранено для восстановления.")
            result = str(backups.create(root)) if checkpoint else "Остановлен"
            if request:
                atomic(request.with_suffix(".done"), result.encode())
                request.unlink(missing_ok=True)
            print(result, flush=True)
            if not checkpoint:
                return


def command(root, action):
    # Waiting for an acknowledgement distinguishes request submission from completion.
    path = root / "commands" / (uuid.uuid4().hex + ".request")
    atomic(path, action.encode())
    for _ in range(900):
        if path.with_suffix(".done").is_file():
            print(path.with_suffix(".done").read_text())
            path.with_suffix(".done").unlink()
            return
        time.sleep(1)
    raise RuntimeError("Сервер не подтвердил операцию. Проверьте журнал.")


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("action", choices=("install", "update", "serve", "stop", "backup", "restore", "status", "tps", "engine-status"))
    p.add_argument("--root", type=Path, required=True)
    p.add_argument("--environment", choices=DEFAULTS)
    p.add_argument("--archive", type=Path)
    a = p.parse_args()
    root = a.root.resolve()
    if a.action != "install" and not (root / "instance.json").is_file():
        p.error("Экземпляр не установлен")
    lock = root / ".supervisor.lock"
    if a.action in ("stop", "backup", "status", "tps", "engine-status"):
        try:
            with exclusive(lock):
                if a.action == "backup":
                    if (root / ".unclean").exists():
                        raise ValueError("Нужна подтверждённая остановка")
                    print(backups.create(root))
                else:
                    print("Остановлен")
                return
        except RuntimeError:
            if a.action == "status":
                print("Супервизор запущен")
            else:
                command(root, a.action)
            return
    with exclusive(lock):
        if a.action in ("install", "update"):
            cfg = read_json(root / "instance.json", {})
            if (root / ".unclean").exists():
                raise ValueError("Сначала восстановите совместную копию")
            if a.action == "update" and any((root / "runtime").glob("*/level.dat")):
                print(backups.create(root))
            install(root, a.environment or cfg.get("environment", "test"))
        elif a.action == "serve":
            serve(root)
        elif a.action == "restore":
            if not a.archive:
                p.error("Укажите --archive")
            backups.restore(root, a.archive)


if __name__ == "__main__":
    try:
        main()
    except (OSError, ValueError, RuntimeError, KeyError, subprocess.SubprocessError, zipfile.BadZipFile) as exc:
        sys.exit("Ошибка Project Kingdom: " + str(exc))
