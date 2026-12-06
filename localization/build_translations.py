"""Regenerate the Project Kingdom RU resource pack from the translation memory.

The pack is built from two sources:
  * translation_memory.json - every English string of the build with its Russian value;
  * the installed mods        - the authoritative list of keys and the English text.

Sub-commands:
  merge   rebuild assets/<ns>/lang/ru_ru.json for every namespace of the installed build
  verify  report the coverage of the pack against the installed build
  list    show the namespaces of the installed build and their key counts

Usage:
  python localization/build_translations.py merge  --mods D:/ProjectKingdom/game/mods
  python localization/build_translations.py verify --mods D:/ProjectKingdom/game/mods
"""
import argparse
import io
import json
import re
import sys
from collections import defaultdict
from pathlib import Path
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parent
PACK = ROOT / "Project Kingdom RU"
MEMORY = ROOT / "translation_memory.json"
# Vanilla keys that Mojang left untranslated in ru_ru; a resource pack may extend
# the language file of the vanilla namespace.
VANILLA = ROOT / "vanilla_ru_ru.json"
LANG = re.compile(r"^assets/([^/]+)/lang/(en_us|ru_ru)\.json$")
FMT = re.compile(r"%(?:([1-9]\d*)\$)?([sdif])|%%|%n")
CYRILLIC = re.compile(r"[\u0400-\u04FF]")
MAX_NESTED = 4


def signature(value):
    """Placeholder signature: positions and types of the printf arguments."""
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


def only_symbols(value):
    """True for strings that carry no words: placeholders, digits and signs."""
    stripped = re.sub(r"%(?:\d+\$)?[sdif]|%%|%n|\{0\}", "", value)
    return not re.sub(r"[\s§<>#\d.,:;/°×\-–—()\[\]{}*!?'\"§]", "", stripped)


def translated(value):
    """True when the value is written in Cyrillic or carries no Latin letters.

    A Russian language file of a mod can still contain untranslated English
    (some mods ship their own incomplete translation).  Such a value must not
    be taken as a translation of the key.
    """
    return bool(CYRILLIC.search(value)) or not re.search(r"[A-Za-z]", value)


def scan(mods_dir):
    """Collect every language file of the build, nested JARs included.

    Returns {namespace: {"en": {key: value}, "ru": {key: value}}} with the English
    value taken from the JAR that contributes the most keys of the namespace, and the
    markup variant preferred when the same key differs between JARs.
    """
    variants = defaultdict(lambda: defaultdict(lambda: defaultdict(dict)))

    def walk(archive, depth=0):
        for member in sorted(archive.namelist()):
            match = LANG.fullmatch(member)
            if match:
                namespace, locale = match.groups()
                try:
                    payload = json.loads(archive.read(member).decode("utf-8-sig"))
                except Exception:
                    continue
                for key, value in payload.items():
                    variants[namespace][locale][key][member] = value
            if member.startswith("META-INF/jarjar/") and member.endswith(".jar"):
                if depth >= MAX_NESTED:
                    continue
                try:
                    with ZipFile(io.BytesIO(archive.read(member))) as nested:
                        walk(nested, depth + 1)
                except Exception:
                    continue

    for jar in sorted(Path(mods_dir).glob("*.jar")):
        try:
            with ZipFile(jar) as archive:
                walk(archive)
        except Exception as exc:
            print("skip", jar.name, exc, file=sys.stderr)

    result = {}
    for namespace, locales in variants.items():
        entry = {}
        for locale in ("en_us", "ru_ru"):
            keys = locales.get(locale, {})
            weight = defaultdict(int)
            for values in keys.values():
                for source in values:
                    weight[source] += 1
            resolved = {}
            for key, values in keys.items():
                if len(values) == 1:
                    resolved[key] = next(iter(values.values()))
                    continue
                marked = [v for v in values.values() if re.search(r"<[^>]{1,24}>", v)]
                if marked:
                    resolved[key] = sorted(marked, key=len)[0]
                else:
                    resolved[key] = sorted(values.items(),
                                           key=lambda kv: (-weight[kv[0]], kv[0]))[0][1]
            entry[locale] = resolved
        result[namespace] = entry
    return result


def load_memory(path):
    payload = json.loads(Path(path).read_text(encoding="utf-8"))
    return {k: v for k, v in payload.items() if isinstance(v, str) and v.strip()}


def load_vanilla(path):
    if not Path(path).is_file():
        return {}
    payload = json.loads(Path(path).read_text(encoding="utf-8"))
    return {k: v for k, v in payload.items() if isinstance(v, str) and v.strip()}


def merge(mods_dir, memory_path):
    memory = load_memory(memory_path)
    vanilla = load_vanilla(VANILLA)
    build = scan(mods_dir)
    report = {"namespaces": {}, "missing": [], "mismatch": [], "identical": [], "untranslated": []}
    for namespace in sorted(set(build) | ({"minecraft"} if vanilla else set())):
        english = build.get(namespace, {}).get("en_us", {})
        russian = build.get(namespace, {}).get("ru_ru", {})
        final = {}
        for key, value in english.items():
            current = russian.get(key, "")
            # The Russian value of the mod itself is authoritative when it is really
            # translated and agrees with the English text about the placeholders.
            if (current.strip() and current != value and translated(current)
                    and signature(value) == signature(current)):
                final[key] = current
                continue
            replacement = memory.get(value)
            if replacement:
                if signature(value) != signature(replacement):
                    report["mismatch"].append(f"{namespace}:{key}")
                final[key] = replacement
                continue
            if current.strip():
                final[key] = current
                if not translated(current):
                    report["untranslated"].append(f"{namespace}:{key}")
            elif only_symbols(value) or not value.strip():
                final[key] = value
            else:
                report["missing"].append(f"{namespace}:{key}")
        for key, value in russian.items():
            # Keys that exist only in the Russian file of the mod: an untranslated
            # English text is replaced by the memory when it is known there.
            if key in final:
                continue
            replacement = memory.get(value)
            if replacement and not translated(value):
                if signature(value) != signature(replacement):
                    report["mismatch"].append(f"{namespace}:{key}")
                final[key] = replacement
                continue
            final[key] = value
            if not translated(value):
                report["untranslated"].append(f"{namespace}:{key}")
        if namespace == "minecraft":
            # The pack extends the vanilla language file: the keys Mojang left
            # untranslated in ru_ru are added here.
            final.update(vanilla)
        target = PACK / "assets" / namespace / "lang"
        target.mkdir(parents=True, exist_ok=True)
        ordered = {k: final[k] for k in sorted(final)}
        (target / "ru_ru.json").write_text(
            json.dumps(ordered, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        report["namespaces"][namespace] = len(ordered)
    print("namespaces written:", len(report["namespaces"]))
    print("missing:", len(report["missing"]), "placeholder mismatch:", len(report["mismatch"]),
          "untranslated left as is:", len(report["untranslated"]))
    for item in report["missing"][:20]:
        print("   missing", item)
    for item in report["mismatch"][:20]:
        print("   mismatch", item)
    for item in report["untranslated"][:20]:
        print("   untranslated", item)
    return 0 if not report["missing"] and not report["mismatch"] else 1


def verify(mods_dir):
    build = scan(mods_dir)
    total = covered = empty = 0
    gaps = {}
    for namespace, entry in sorted(build.items()):
        english = entry["en_us"]
        russian = entry["ru_ru"]
        pack_file = PACK / "assets" / namespace / "lang" / "ru_ru.json"
        pack = {}
        if pack_file.is_file():
            pack = json.loads(pack_file.read_text(encoding="utf-8"))
        effective = {**russian, **pack}
        missing = [k for k, v in english.items() if v.strip() and not effective.get(k, "").strip()]
        empty += sum(1 for v in english.values() if not v.strip())
        total += len(english)
        covered += len(english) - len(missing) - sum(1 for v in english.values() if not v.strip())
        if missing:
            gaps[namespace] = missing
    print(f"english keys: {total}, translatable: {total - empty}, covered: {covered} "
          f"({100.0 * covered / (total - empty):.2f}%), empty english: {empty}"
          if total - empty else "no keys")
    for namespace, missing in gaps.items():
        print(f"  {namespace}: {len(missing)}")
    return 0


def listing(mods_dir):
    build = scan(mods_dir)
    for namespace, entry in sorted(build.items()):
        print(f"{namespace:28} en={len(entry['en_us']):6} ru={len(entry['ru_ru']):6}")
    return 0


def main():
    parser = argparse.ArgumentParser()
    sub = parser.add_subparsers(dest="command", required=True)
    for name in ("merge", "verify", "list"):
        p = sub.add_parser(name)
        p.add_argument("--mods", required=True, type=Path)
        if name == "merge":
            p.add_argument("--memory", default=MEMORY, type=Path)
    args = parser.parse_args()
    if args.command == "merge":
        return merge(args.mods, args.memory)
    if args.command == "verify":
        return verify(args.mods)
    return listing(args.mods)


if __name__ == "__main__":
    raise SystemExit(main())
