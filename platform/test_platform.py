"""Regression tests for release repair, personal settings, checkpoints and real account storage."""
import hashlib
import json
import os
from pathlib import Path
import shutil
import sys
import tempfile
import unittest
from unittest.mock import patch
import zipfile
import backups
import pkfiles
import profiles
sys.path.insert(0, str(Path(__file__).resolve().parent / "launcher"))
from kingdom_auth_service import AuthStore
from kingdom_auth_client import KingdomAuthClient


class PlatformTest(unittest.TestCase):
    def setUp(self):
        d = tempfile.TemporaryDirectory()
        self.addCleanup(d.cleanup)
        self.base = Path(d.name)
        self.src, self.game = self.base / "inputs", self.base / "game"
        self.src.mkdir()
        self.game.mkdir()

    def mod(self, name, mod_id):
        p = self.src / name
        with zipfile.ZipFile(p, "w") as z:
            z.writestr("META-INF/mods.toml", '[[mods]]\nmodId="' + mod_id + '"\n')
        return ("mods/" + name, dict(name=name, sha256=pkfiles.sha(p)))

    def test_verified_repair_and_mod_migration(self):
        first = self.mod("old.jar", "smallships")
        current = self.mod("new.jar", "smallships")
        shippy = self.mod("legacy.jar", "shippy_ships")
        other = self.mod("personal.jar", "private_mod")
        for rel, row in (first, shippy, other):
            (self.game / "mods").mkdir(exist_ok=True)
            shutil.copyfile(self.src / row["name"], self.game / rel)
        for _ in range(2):
            pkfiles.synchronize(self.game, [current], [self.src], migrate_mods=True)
            self.assertEqual(pkfiles.sha(self.game / current[0]), current[1]["sha256"])
            self.assertTrue((self.game / other[0]).exists())
            self.assertFalse((self.game / first[0]).exists())
            self.assertFalse((self.game / shippy[0]).exists())
            (self.game / current[0]).write_bytes(b"damaged")

    def test_partial_release_rolls_back(self):
        a = self.mod("a.jar", "a")
        b = self.mod("b.jar", "b")
        pkfiles.synchronize(self.game, [a], [self.src])
        replace = os.replace
        def fail(src, target):
            if Path(target) == self.game / b[0]:
                raise OSError("disk full")
            return replace(src, target)
        with patch("pkfiles.os.replace", side_effect=fail), self.assertRaises(OSError):
            pkfiles.synchronize(self.game, [b], [self.src])
        self.assertTrue((self.game / a[0]).is_file())
        self.assertFalse((self.game / b[0]).exists())
        self.assertEqual(set(pkfiles.read_json(self.game / ".kingdom/installed.json")), {a[0]})

    def test_conflicting_mods_and_bad_source_leave_state(self):
        a, b = self.mod("a.jar", "a"), self.mod("b.jar", "a")
        with self.assertRaises(ValueError):
            pkfiles.synchronize(self.game, [a,b], [self.src], migrate_mods=True)
        (self.src / "a.jar").write_bytes(b"x")
        with self.assertRaises(ValueError):
            pkfiles.synchronize(self.game, [a], [self.src])
        self.assertFalse((self.game / a[0]).exists())

    def test_settings_survive_repair_and_preset(self):
        (self.game / "options.txt").write_text("key_jump:key.keyboard.space\n")
        for profile, (_, chunks, lod) in profiles.PROFILES.items():
            profiles.apply(self.game, profile)
            self.assertIn(f"renderDistance:{chunks}", (self.game / "options.txt").read_text())
            self.assertIn(f"lodChunkRenderDistanceRadius = {lod}", (self.game / "config/DistantHorizons.toml").read_text())
        (self.game / "options.txt").write_text("renderDistance:12\nkey_jump:custom")
        profiles.apply(self.game, "Мощный")
        self.assertEqual((self.game / "options.txt").read_text(), "renderDistance:12\nkey_jump:custom")

    def checkpoint(self):
        pkfiles.write_json(self.game / "instance.json", {"id": "fixture"})
        live = self.game / "runtime"
        for name in ("world/level.dat","world/data/kingdom_engine_plan_journal_v1.dat","kingdom-engine-data/snapshot.json","kingdom-accounts.sqlite3"):
            pkfiles.atomic(live / name, b"together")
        return live, backups.create(self.game)

    def test_restore_world_engine_and_extra_files(self):
        live, archive = self.checkpoint()
        for file in live.rglob("*"):
            if file.is_file():
                file.write_bytes(b"later")
        (live / "post-checkpoint").touch()
        (self.game / ".unclean").touch()
        backups.restore(self.game, archive)
        self.assertFalse((self.game / ".unclean").exists())
        self.assertFalse((live / "post-checkpoint").exists())
        self.assertTrue(all(p.read_bytes() == b"together" for p in live.rglob("*") if p.is_file()))

    def test_wrong_instance_and_unsafe_zip_preserve_world(self):
        live, archive = self.checkpoint()
        pkfiles.write_json(self.game / "instance.json", {"id":"other"})
        with self.assertRaises(ValueError):
            backups.restore(self.game, archive)
        pkfiles.write_json(self.game / "instance.json", {"id":"fixture"})
        with zipfile.ZipFile(archive, "a") as z:
            z.writestr("data/../x", b"x")
        with self.assertRaises(ValueError):
            backups.restore(self.game, archive)
        self.assertEqual((live / "world/level.dat").read_bytes(), b"together")

    def test_accounts_survive_restart_and_transport(self):
        db = self.base / "accounts.db"
        store = AuthStore(db)
        store.register("Tester", "correct-pass-12345")
        result = AuthStore(db).login("Tester", "correct-pass-12345")
        self.assertTrue(result)
        with self.assertRaises(ValueError):
            KingdomAuthClient("http://example.com")
        self.assertTrue(KingdomAuthClient("https://example.com"))


if __name__ == "__main__":
    unittest.main()
