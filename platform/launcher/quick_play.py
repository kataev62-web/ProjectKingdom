"""Install and repair the pinned client, then hand server-managed updates to AutoModpack."""
from __future__ import annotations

from pathlib import Path
import engine


import sys
BUNDLE = Path(sys.executable).resolve().parent if getattr(sys, "frozen", False) else Path(__file__).resolve().parents[1]
sys.path.insert(0, str(BUNDLE))
from pkfiles import entries, release, sources, synchronize, write_json, read_json, get_file, sha, exclusive
import profiles


def prepare(game_dir, notify, *, profile="Средний", repair=False):
    game = Path(game_dir).expanduser()
    lock = release(BUNDLE)
    engine.java17_path()
    notify("stage", "Проверяем Minecraft и Forge 47.4.10")
    if repair or not engine.vanilla_present(game):
        engine.install_vanilla(game, notify)
    if repair or not engine.forge_installed_id(game):
        engine.install_forge(game, notify)
    notify("stage", "Проверяем SHA-256 и восстанавливаем файлы сборки")
    cfg = game / "automodpack/automodpack-client.json"
    native = read_json(cfg, {})
    if native.get("selectedModpack") and native.get("installedModpacks"):
        # The server owns the selected pack, including updates newer than this launcher.
        import os
        import tempfile
        boot = next(r for _, r in entries(lock, "client") if r["name"].startswith("automodpack-"))
        target = game / "mods" / boot["name"]
        siblings = list((game / "mods").glob("automodpack-*.jar"))
        if (target.exists() and sha(target) != boot["sha256"]) or not siblings:
            with exclusive(game / ".kingdom/install.lock"), tempfile.TemporaryDirectory(dir=game) as t:
                tmp = Path(t) / boot["name"]
                get_file(boot, tmp, sources(BUNDLE, game))
                target.parent.mkdir(exist_ok=True)
                os.replace(tmp, target)
    else:
        synchronize(game, entries(lock, "client"), sources(BUNDLE, game), migrate_mods=True)
    language = game / ".kingdom/language-installed.json"
    if not language.exists():
        import install_ru
        install_ru.install(game, game / "resourcepacks" / install_ru.NAME)
        write_json(language, True)
    profiles.apply(game, profile)
    return {"game_dir": str(game), "source": "release", "forge": engine.forge_installed_id(game)}
