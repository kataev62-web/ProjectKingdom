"""Build, install and audit Project Kingdom RU (Python 3.10+, standard library)."""
import argparse
import io
import json
import re
import sys
import tempfile
from pathlib import Path
from zipfile import ZipFile, ZipInfo, ZIP_DEFLATED

ROOT = Path(__file__).resolve().parent
PACK = ROOT / "Project Kingdom RU"
# The pack is the authoritative Russian source: it covers every key of the mod and
# adds the translations that the mod itself does not ship.
MOD_LANG = ROOT.parent / "src" / "main" / "resources" / "assets" / "kingdomnpc" / "lang"
NAME = "Project_Kingdom_RU.zip"
LANG = re.compile(r"^assets/([^/]+)/lang/(en_us|ru_ru)\.json$")
FMT = re.compile(r"%(?:([1-9]\d*)\$)?([sdif])|%%|%n")
BOOK = re.compile(r"(^|/)(patchouli_books|dialogues?|conversations?|quests?|manual|books?)(/|$)", re.I)
FIXED_TIME = (1980, 1, 1, 0, 0, 0)
CYRILLIC = re.compile(r"[\u0400-\u04FF]")
LATIN_WORD = re.compile(r"[A-Za-z][A-Za-z'\u2019-]{2,}")
MARKUP = re.compile(r"<[^>]{1,32}>")
# Brand names, mod names, key names and units that stay in Latin by design.
BRAND_WORDS = frozenset("""
minecraft create townstead siegeworks axiomata terrafirmacraft firmalife mca ftb bountiful mons meg serene
seasons ecliptic chefs delight project kingdom distant horizons xaero recruits patchouli ancient warfare
macuahuitl wthit wailax blockbench astikorcarts legendary survival overhaul minecolonies waila extra
eerussianguy pxsamosa pxlsamosa facu jar rgb mb npc npcs ctrl shift enter tab esc hud opengl uuid java killtps
xsize zsize blaze3d domum ornamentum comes alive ponder shippy ships scan structurize calls totalms
uspercall season zzz do not translate blaze
""".split())


def load(raw):
    def unique(pairs):
        out = {}
        for key, value in pairs:
            if key in out:
                raise ValueError("duplicate JSON key: " + key)
            out[key] = value
        return out
    value = json.loads(raw.decode("utf-8-sig"), object_pairs_hook=unique)
    if not isinstance(value, dict) or any(not isinstance(v, str) for v in value.values()):
        raise ValueError("language JSON must be a string map")
    return value


def signature(value):
    position = 0
    result = []
    for match in FMT.finditer(value):
        if match.group(2) is None:
            continue
        if match.group(1):
            index = int(match.group(1))
        else:
            position += 1
            index = position
        result.append((index, match.group(2)))
    return sorted(result)


def untranslated_english(value):
    """True when a value still reads as English text instead of a translation.

    Brand names, key names, units and service markers stay in Latin by design,
    so only words outside that list are treated as a missing translation.
    """
    if CYRILLIC.search(value):
        return False
    probe = MARKUP.sub(" ", value)
    words = {w.lower().strip("-'").replace("'", "").replace("\u2019", "")
             for w in LATIN_WORD.findall(probe)}
    return bool(words - BRAND_WORDS)


def build(destination):
    """Write the resource pack as a deterministic archive.

    Every entry uses a fixed timestamp, so the same sources always produce the
    same bytes and the checksum of a distributed pack can be compared directly
    with the copy in the launcher and in the game directory.
    """
    destination = Path(destination)
    destination.parent.mkdir(parents=True, exist_ok=True)
    if json.loads((PACK / "pack.mcmeta").read_text(encoding="utf-8"))["pack"]["pack_format"] != 15:
        raise ValueError("expected resource-pack format 15")
    for p in PACK.glob("assets/*/lang/*.json"):
        load(p.read_bytes())
    with tempfile.NamedTemporaryFile(dir=destination.parent, delete=False) as f:
        temporary = Path(f.name)
    try:
        with ZipFile(temporary, "w", ZIP_DEFLATED) as z:
            for p in sorted(PACK.rglob("*")):
                if not p.is_file():
                    continue
                rel = p.relative_to(PACK).as_posix()
                info = ZipInfo(rel, date_time=FIXED_TIME)
                info.compress_type = ZIP_DEFLATED
                info.external_attr = 0o644 << 16
                z.writestr(info, p.read_bytes())
        temporary.replace(destination)
    finally:
        temporary.unlink(missing_ok=True)
    return destination


def atomic(path, contents):
    path.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.NamedTemporaryFile(dir=path.parent, delete=False) as f:
        tmp = Path(f.name)
        f.write(contents)
    try:
        tmp.replace(path)
    finally:
        tmp.unlink(missing_ok=True)


def install(game_dir, archive):
    game = Path(game_dir).expanduser()
    archive = Path(archive)
    with ZipFile(archive) as z:
        if z.testzip() is not None or json.loads(z.read("pack.mcmeta"))["pack"]["pack_format"] != 15:
            raise ValueError("invalid localization pack")
        for member in z.namelist():
            if LANG.fullmatch(member):
                load(z.read(member))
    options = game / "options.txt"
    original = options.read_bytes() if options.exists() else b""
    lines = original.decode("utf-8").splitlines()
    def read_list(key):
        matches = [l.split(":", 1)[1] for l in lines if l.startswith(key + ":")]
        if not matches:
            return []
        value = json.loads(matches[-1])
        if not isinstance(value, list) or any(not isinstance(v, str) for v in value):
            raise ValueError("invalid options.txt list: " + key)
        return value
    active = read_list("resourcePacks")
    incompatible = read_list("incompatibleResourcePacks")
    entry = "file/" + NAME
    active = [x for x in active if x not in (entry, NAME)] + [entry]
    incompatible = [x for x in incompatible if x not in (entry, NAME)]
    keys = ("lang:", "resourcePacks:", "incompatibleResourcePacks:")
    updated = [l for l in lines if not l.startswith(keys)]
    updated += ["lang:ru_ru", "resourcePacks:" + json.dumps(active, ensure_ascii=False),
                "incompatibleResourcePacks:" + json.dumps(incompatible, ensure_ascii=False)]
    new = ("\n".join(updated) + "\n").encode("utf-8")
    backup = game / "options.txt.before-project-kingdom-ru"
    if original and not backup.exists():
        atomic(backup, original)
    atomic(game / "resourcepacks" / NAME, archive.read_bytes())
    if new != original:
        atomic(options, new)


def launcher_install(game_dir):
    # PyInstaller --add-data assets;assets, or regular Python source.
    root = Path(getattr(sys, "_MEIPASS", Path(__file__).resolve().parent))
    install(game_dir, root / "assets" / NAME)


def audit(mods):
    lang = {}
    errors, inventory, books, conflicts = [], [], [], []
    def scan(z, label, depth=0):
        inventory.append(label)
        for member in sorted(z.namelist()):
            match = LANG.fullmatch(member)
            if match:
                ns, locale = match.groups()
                try:
                    target = lang.setdefault((ns, locale), {})
                    for key, value in load(z.read(member)).items():
                        if key in target and target[key] != value:
                            conflicts.append([ns, locale, key, label])
                        target[key] = value
                except Exception as exc:
                    errors.append([label, member, str(exc)])
            if BOOK.search(member) and member.endswith((".json", ".txt", ".md")):
                books.append([label, member])
            if member.startswith("META-INF/jarjar/") and member.endswith(".jar"):
                if depth >= 4:
                    errors.append([label, member, "nested depth limit"])
                    continue
                try:
                    with ZipFile(io.BytesIO(z.read(member))) as nested:
                        scan(nested, label + "!" + member, depth + 1)
                except Exception as exc:
                    errors.append([label, member, str(exc)])
    jars = sorted(Path(mods).glob("*.jar"))
    if not jars:
        raise ValueError("no JAR files in mods directory")
    for jar in jars:
        try:
            with ZipFile(jar) as z:
                scan(z, jar.name)
        except Exception as exc:
            errors.append([jar.name, "", str(exc)])
    overlays = {p.parent.parent.name: load(p.read_bytes()) for p in PACK.glob("assets/*/lang/ru_ru.json")}
    # The pack is the authoritative translation, but the sources of the mod itself
    # must never lose a key: add whatever the pack does not have.
    if (MOD_LANG / "ru_ru.json").is_file():
        mod_ru = load((MOD_LANG / "ru_ru.json").read_bytes())
        overlays.setdefault("kingdomnpc", {}).update(
            {k: v for k, v in mod_ru.items() if k not in overlays.get("kingdomnpc", {})})
    result = {}
    for ns in sorted({ns for ns, _ in lang} | set(overlays)):
        en = lang.get((ns, "en_us"), {})
        ru = lang.get((ns, "ru_ru"), {})
        overlay = overlays.get(ns, {})
        effective = {**ru, **overlay}
        # A key whose English text is empty has nothing to translate.
        missing = sorted(k for k in en if en[k].strip() and not effective.get(k, "").strip())
        mismatch = sorted(k for k in en.keys() & effective.keys()
                          if signature(en[k]) != signature(effective[k]))
        unchanged = sorted(k for k in en.keys() & effective.keys() if en[k] == effective[k])
        candidates = sorted(k for k, v in effective.items()
                            if not k.startswith("_") and untranslated_english(v))
        result[ns] = {
            "english_keys": len(en), "builtin_russian_keys": len(ru),
            "pack_keys": len(overlay), "missing": missing,
            "placeholder_mismatch": mismatch, "identical_to_english_review": unchanged,
            "untranslated_english_review": candidates,
            "pack_keys_without_english_reference": sorted(overlay.keys() - en.keys()),
            "no_english_reference": not bool(en),
            "usable_key_coverage": (round(100 * (len(en)-len(set(missing+mismatch)))/len(en), 2) if en else None),
        }
    return {"jars": inventory, "namespaces": result, "resource_candidates_for_manual_review": books,
            "conflicts": conflicts, "errors": errors,
            "limitations": "Key coverage only; identical strings, books, hardcoded Java text, mod metadata and actual GUI widths require human review."}


def main():
    parser = argparse.ArgumentParser()
    sub = parser.add_subparsers(dest="command", required=True)
    b = sub.add_parser("build")
    b.add_argument("--output", type=Path, default=ROOT / NAME)
    i = sub.add_parser("install")
    i.add_argument("--game-dir", required=True, type=Path)
    a = sub.add_parser("audit")
    a.add_argument("--mods", required=True, type=Path)
    a.add_argument("--output", required=True, type=Path)
    args = parser.parse_args()
    if args.command == "build":
        print(build(args.output))
    elif args.command == "install":
        with tempfile.TemporaryDirectory() as directory:
            archive = build(Path(directory) / NAME)
            install(args.game_dir, archive)
    else:
        report = audit(args.mods)
        atomic(args.output, (json.dumps(report, ensure_ascii=False, indent=2) + "\n").encode("utf-8"))
        print(args.output)
        candidates = {ns: v["untranslated_english_review"] for ns, v in report["namespaces"].items()
                      if v["untranslated_english_review"]}
        print("namespaces:", len(report["namespaces"]),
              "| conflicts:", len(report["conflicts"]),
              "| errors:", len(report["errors"]),
              "| untranslated candidates:", sum(len(v) for v in candidates.values()))
        for ns, keys in candidates.items():
            for key in keys:
                print("   untranslated", ns + ":" + key)
        if report["errors"] or candidates or any(
            v["missing"] or v["placeholder_mismatch"]
            for v in report["namespaces"].values()
        ):
            return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
