import json
import tempfile
import unittest
from pathlib import Path
from zipfile import ZipFile
from install_ru import NAME, audit, build, install, signature, load

class LocalizationTest(unittest.TestCase):
    def test_format(self):
        self.assertEqual(signature("%s %d"), signature("%2$d %1$s"))
        self.assertNotEqual(signature("%s"), signature("%d"))
        self.assertEqual(signature("%% %n"), [])
        with self.assertRaises(ValueError):
            load(b'{"a":"x","a":"y"}')

    def test_pack_and_install(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            archive = build(root / NAME)
            with ZipFile(archive) as z:
                self.assertEqual(json.loads(z.read("pack.mcmeta"))["pack"]["pack_format"], 15)
                self.assertIn("assets/ancientwarfare/lang/ru_ru.json", z.namelist())
            game = root / "game"
            game.mkdir()
            options = game / "options.txt"
            original = 'fullscreen:false\nlang:en_us\nresourcePacks:["vanilla","file/other.zip"]\n'
            options.write_text(original, encoding="utf-8")
            install(game, archive)
            first = options.read_bytes()
            install(game, archive)
            self.assertEqual(first, options.read_bytes())
            self.assertIn('lang:ru_ru', first.decode())
            self.assertIn('file/other.zip', first.decode())
            self.assertEqual(first.decode().count("file/" + NAME), 1)
            self.assertEqual((game / "options.txt.before-project-kingdom-ru").read_text(), original)

    def test_pack_build_is_deterministic(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            first = build(root / "one" / NAME).read_bytes()
            second = build(root / "two" / NAME).read_bytes()
            self.assertEqual(first, second)
            with ZipFile(root / "one" / NAME) as z:
                self.assertTrue(all(i.date_time == (1980, 1, 1, 0, 0, 0) for i in z.infolist()))

    def test_audit_missing(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            with ZipFile(root / "example.jar", "w") as z:
                z.writestr("assets/example/lang/en_us.json", '{"a":"Hi %s","b":"Missing"}')
                z.writestr("assets/example/lang/ru_ru.json", '{"a":"Привет %d"}')
            report = audit(root)["namespaces"]["example"]
            self.assertEqual(report["missing"], ["b"])
            self.assertEqual(report["placeholder_mismatch"], ["a"])
            self.assertEqual(report["usable_key_coverage"], 0)
if __name__ == "__main__":
    unittest.main()
