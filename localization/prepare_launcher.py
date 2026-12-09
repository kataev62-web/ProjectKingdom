"""Apply the Project Kingdom RU localization hook to a launcher source tree.

The launcher is patched in source, never in a running game.  Compatibility is
checked structurally (the launch function and a single unambiguous anchor must
exist) instead of by an exact Forge version, because the launcher may ship a
different Forge build than the one the client actually runs.  The original
engine.py is kept as a backup and the patch is idempotent.
"""
import argparse
import re
import shutil
from pathlib import Path
from install_ru import NAME, build

ANCHOR_TEXT = "    set_fullscreen(game_dir, bool(fullscreen))"
HOOK_TEXT = "    from install_ru import launcher_install\n    launcher_install(game_dir)"
FORGE = re.compile(r"^FORGE_VERSION\s*=\s*'([^']+)'", re.M)


def read_source(path: Path) -> tuple[str, str]:
    """Return the decoded source and its newline sequence, byte exact."""
    raw = path.read_bytes()
    text = raw.decode("utf-8")
    return text, "\r\n" if "\r\n" in text else "\n"


def launcher_forge_version(engine: Path) -> str:
    text, _ = read_source(engine)
    match = FORGE.search(text)
    return match.group(1) if match else "unknown"


def patch_engine(engine: Path) -> bool:
    """Insert the localization hook into engine.py.  True when the file changed."""
    text, newline = read_source(engine)
    hook = HOOK_TEXT.replace("\n", newline)
    if hook in text:
        return False
    if "def get_launch_command(" not in text:
        raise SystemExit("Launcher source has no get_launch_command(); no changes made")
    anchor = ANCHOR_TEXT + newline
    if text.count(anchor) != 1:
        raise SystemExit("Launch hook anchor is not unique; no changes made")
    backup = engine.with_name(engine.name + ".before-project-kingdom-ru")
    if not backup.exists():
        shutil.copyfile(engine, backup)
    engine.write_bytes(text.replace(anchor, anchor + hook + newline).encode("utf-8"))
    return True


def patch_build_script(script: Path) -> bool:
    """Make a frozen launcher build bundle the localization module."""
    if not script.is_file():
        return False
    text, newline = read_source(script)
    if "--hidden-import install_ru" in text:
        return False
    marker = "--hidden-import minecraft_launcher_lib"
    if marker not in text:
        return False
    script.write_bytes(text.replace(marker, marker + " --hidden-import install_ru").encode("utf-8"))
    return True


def prepare(launcher_dir: Path) -> dict:
    root = Path(launcher_dir)
    engine = root / "engine.py"
    if not engine.is_file():
        raise SystemExit("engine.py not found in " + str(root))
    version = launcher_forge_version(engine)
    shutil.copyfile(Path(__file__).with_name("install_ru.py"), root / "install_ru.py")
    archive = build(root / "assets" / NAME)
    changed = patch_engine(engine)
    script = patch_build_script(root / "build_exe_windows.bat")
    return {"forge": version, "pack": str(archive), "engine_changed": changed,
            "build_script_changed": script}


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--launcher-dir", required=True, type=Path)
    args = parser.parse_args()
    result = prepare(args.launcher_dir)
    print("Launcher Forge version: " + result["forge"])
    print("RU pack: " + result["pack"])
    print("engine.py hook: " + ("added" if result["engine_changed"] else "already present"))
    if result["build_script_changed"]:
        print("build_exe_windows.bat: hidden import for install_ru added")
    print("The pack is installed on every launch; restart the launcher to apply it.")


if __name__ == "__main__":
    main()
