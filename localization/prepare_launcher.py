"""Apply the localization hook to launcher 1.1.1 source, not to a running game."""
import argparse
from pathlib import Path
from shutil import copyfile
from install_ru import NAME, build

def main():
    p = argparse.ArgumentParser()
    p.add_argument("--launcher-dir", required=True, type=Path)
    root = p.parse_args().launcher_dir
    engine = root / "engine.py"
    code = engine.read_text(encoding="utf-8")
    anchor = "    set_fullscreen(game_dir, bool(fullscreen))\n"
    hook = "    from install_ru import launcher_install\n    launcher_install(game_dir)\n"
    if "FORGE_VERSION = '47.4.10'" not in code:
        raise SystemExit("Unsupported launcher source version")
    if hook not in code and code.count(anchor) != 1:
        raise SystemExit("Launch hook not unique; no changes made")
    copyfile(Path(__file__).with_name("install_ru.py"), root / "install_ru.py")
    build(root / "assets" / NAME)
    if hook not in code:
        engine.write_text(code.replace(anchor, anchor + hook), encoding="utf-8")
    print("RU pack prepared; rebuild using build_exe_windows.bat")
if __name__ == "__main__":
    main()
