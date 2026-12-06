import tempfile
import unittest
from pathlib import Path
from prepare_launcher import launcher_forge_version, patch_build_script, patch_engine, prepare

ENGINE_TEMPLATE = """\"\"\"Launcher engine.\"\"\"
from __future__ import annotations

GAME_VERSION = '1.20.1'
FORGE_VERSION = '{forge}'


def get_launch_command(game_dir, auth, ram_gb, resolution, fullscreen):
    set_fullscreen(game_dir, bool(fullscreen))
    return ['java']


def set_fullscreen(game_dir, enabled):
    return None
"""

BUILD_SCRIPT = """@echo off
py -3 -m PyInstaller --noconfirm --onefile --windowed --name ProjectKingdomLauncher --add-data "assets;assets" --hidden-import minecraft_launcher_lib launcher.py
"""


class PrepareLauncherTest(unittest.TestCase):
    def launcher(self, root: Path, forge: str = '47.3.0', newline: str = '\n') -> Path:
        engine = root / 'engine.py'
        engine.write_bytes(ENGINE_TEMPLATE.format(forge=forge).replace('\n', newline).encode('utf-8'))
        return engine

    def test_hook_inserted_and_idempotent(self):
        with tempfile.TemporaryDirectory() as folder:
            engine = self.launcher(Path(folder))
            self.assertTrue(patch_engine(engine))
            text = engine.read_bytes().decode('utf-8')
            self.assertIn('from install_ru import launcher_install', text)
            self.assertIn('launcher_install(game_dir)', text)
            self.assertIn('    launcher_install(game_dir)\n', text.replace('\r\n', '\n'))
            compile(text, 'engine.py', 'exec')
            self.assertFalse(patch_engine(engine))
            self.assertEqual(text, engine.read_bytes().decode('utf-8'))
            self.assertTrue((engine.with_name('engine.py.before-project-kingdom-ru')).is_file())

    def test_line_endings_preserved(self):
        for newline in ('\n', '\r\n'):
            with tempfile.TemporaryDirectory() as folder:
                engine = self.launcher(Path(folder), newline=newline)
                patch_engine(engine)
                raw = engine.read_bytes()
                self.assertNotIn(b'\r\n' if newline == '\n' else b'\n\n', raw)
                self.assertIn(b'launcher_install(game_dir)', raw)

    def test_unsafe_source_is_rejected(self):
        with tempfile.TemporaryDirectory() as folder:
            engine = self.launcher(Path(folder))
            engine.write_bytes(engine.read_bytes().replace(
                b'    set_fullscreen(game_dir, bool(fullscreen))\n', b''))
            with self.assertRaises(SystemExit):
                patch_engine(engine)

    def test_forge_version_detected(self):
        with tempfile.TemporaryDirectory() as folder:
            engine = self.launcher(Path(folder), forge='47.4.10')
            self.assertEqual(launcher_forge_version(engine), '47.4.10')

    def test_build_script_hidden_import(self):
        with tempfile.TemporaryDirectory() as folder:
            script = Path(folder) / 'build_exe_windows.bat'
            script.write_bytes(BUILD_SCRIPT.encode('utf-8'))
            self.assertTrue(patch_build_script(script))
            self.assertIn('--hidden-import install_ru', script.read_text(encoding='utf-8'))
            self.assertFalse(patch_build_script(script))

    def test_prepare_end_to_end(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            self.launcher(root)
            (root / 'build_exe_windows.bat').write_bytes(BUILD_SCRIPT.encode('utf-8'))
            result = prepare(root)
            self.assertTrue(result['engine_changed'])
            self.assertTrue((root / 'install_ru.py').is_file())
            self.assertTrue(Path(result['pack']).is_file())
            self.assertIn('from install_ru import launcher_install',
                          (root / 'engine.py').read_text(encoding='utf-8'))


if __name__ == '__main__':
    unittest.main()
