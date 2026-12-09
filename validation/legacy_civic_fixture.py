#!/usr/bin/env python3
"""Fixture of the legacy kingdom data for the local acceptance of the migration.

The script writes the ``kingdom_civics_v1`` saved data of a world exactly the
way the server writes it: gzip compressed NBT with a root compound. The
fixture contains one kingdom, one city, the membership and a few plots, so
the migration of the state and territory layer can be checked on a real
Forge server without a player.

Usage:
    python3 validation/legacy_civic_fixture.py write <world-dir>
    python3 validation/legacy_civic_fixture.py show  <world-dir>
    python3 validation/legacy_civic_fixture.py reset <world-dir>
"""
import gzip
import struct
import sys
import uuid
from pathlib import Path

TAG_END = 0
TAG_BYTE = 1
TAG_INT = 3
TAG_LONG = 4
TAG_STRING = 8
TAG_LIST = 9
TAG_COMPOUND = 10
TAG_INT_ARRAY = 11

KEY = "kingdom_civics_v1"

KINGDOM_ID = uuid.UUID("11111111-1111-4111-8111-111111111111")
CITY_ID = uuid.UUID("22222222-2222-4222-8222-222222222222")
MAYOR_ID = uuid.UUID("33333333-3333-4333-8333-333333333333")
TENANT_ID = uuid.UUID("44444444-4444-4444-8444-444444444444")

PLOTS = [(0, 0), (1, 0), (0, 1), (1, 1), (2, 0)]


# --- NBT writing ---------------------------------------------------------

def _string_payload(text: str) -> bytes:
    raw = text.encode("utf-8")
    return struct.pack(">H", len(raw)) + raw


def _named(tag_type: int, name: str, payload: bytes) -> bytes:
    return struct.pack(">B", tag_type) + _string_payload(name) + payload


def _compound_payload(fields: dict) -> bytes:
    out = b"".join(_named(tag_type, name, payload) for name, (tag_type, payload) in fields.items())
    return out + struct.pack(">B", TAG_END)


def _list_payload(items) -> bytes:
    # NBT lists keep the element type in front of the length.
    element_type = TAG_COMPOUND if items else TAG_END
    return struct.pack(">Bi", element_type, len(items)) + b"".join(items)


def _int_array_payload(values) -> bytes:
    return struct.pack(">i", len(values)) + b"".join(struct.pack(">i", v) for v in values)


def _uuid_ints(value: uuid.UUID):
    raw = value.bytes
    return [struct.unpack(">i", raw[i:i + 4])[0] for i in (0, 4, 8, 12)]


def _uuid_field(name: str, value: uuid.UUID):
    return name, (TAG_INT_ARRAY, _int_array_payload(_uuid_ints(value)))


def _string_field(name: str, value: str):
    return name, (TAG_STRING, _string_payload(value))


def _int_field(name: str, value: int):
    return name, (TAG_INT, struct.pack(">i", value))


def _long_field(name: str, value: int):
    return name, (TAG_LONG, struct.pack(">q", value))


def _bool_field(name: str, value: bool):
    return name, (TAG_BYTE, struct.pack(">b", 1 if value else 0))


def _list_field(name: str, payloads):
    return name, (TAG_LIST, _list_payload(payloads))


def _compound_field(name: str, fields: dict):
    return name, (TAG_COMPOUND, _compound_payload(fields))


# --- fixture -------------------------------------------------------------

def _town_payload() -> bytes:
    fields = dict([
        _uuid_field("Id", CITY_ID),
        _string_field("Name", "Столица"),
        _uuid_field("Mayor", MAYOR_ID),
        _uuid_field("Nation", KINGDOM_ID),
        _long_field("Treasury", 500),
    ])
    return _compound_payload(fields)


def _nation_payload() -> bytes:
    fields = dict([
        _uuid_field("Id", KINGDOM_ID),
        _string_field("Name", "ТестКоролевство"),
        _uuid_field("Ruler", MAYOR_ID),
        _long_field("Treasury", 1200),
    ])
    return _compound_payload(fields)


def _member_payload() -> bytes:
    return _compound_payload(dict([_uuid_field("Player", MAYOR_ID), _uuid_field("Town", CITY_ID)]))


def _plot_payload(chunk_x: int, chunk_z: int) -> bytes:
    fields = dict([
        _string_field("Dimension", "minecraft:overworld"),
        _int_field("X", chunk_x),
        _int_field("Z", chunk_z),
        _uuid_field("Town", CITY_ID),
        _uuid_field("Tenant", TENANT_ID),
        _string_field("Zone", "FARM"),
        _bool_field("PublicUse", False),
    ])
    return _compound_payload(fields)


def _root() -> bytes:
    fields = dict([
        _list_field("Towns", [_town_payload()]),
        _list_field("Nations", [_nation_payload()]),
        _list_field("Members", [_member_payload()]),
        _list_field("Plots", [_plot_payload(x, z) for x, z in PLOTS]),
    ])
    return struct.pack(">B", TAG_COMPOUND) + _string_payload("") + _compound_payload(fields)


# --- reading -------------------------------------------------------------

def _read_nbt(data: bytes):
    """Minimal reader that returns the root compound as a plain dict."""
    def read_string(buf, offset):
        (length,) = struct.unpack_from(">H", buf, offset)
        offset += 2
        return buf[offset:offset + length].decode("utf-8"), offset + length

    def read_payload(buf, offset, tag_type):
        if tag_type == TAG_STRING:
            return read_string(buf, offset)
        if tag_type == TAG_INT:
            (value,) = struct.unpack_from(">i", buf, offset)
            return value, offset + 4
        if tag_type == TAG_LONG:
            (value,) = struct.unpack_from(">q", buf, offset)
            return value, offset + 8
        if tag_type == TAG_BYTE:
            (value,) = struct.unpack_from(">b", buf, offset)
            return value, offset + 1
        if tag_type == TAG_INT_ARRAY:
            (count,) = struct.unpack_from(">i", buf, offset)
            offset += 4
            values = list(struct.unpack_from(">" + "i" * count, buf, offset))
            return values, offset + 4 * count
        if tag_type == TAG_LIST:
            item_type = buf[offset]
            offset += 1
            (count,) = struct.unpack_from(">i", buf, offset)
            offset += 4
            items = []
            for _ in range(count):
                value, offset = read_payload(buf, offset, item_type)
                items.append(value)
            return items, offset
        if tag_type == TAG_COMPOUND:
            result = {}
            while True:
                (child_type,) = struct.unpack_from(">B", buf, offset)
                offset += 1
                if child_type == TAG_END:
                    return result, offset
                name, offset = read_string(buf, offset)
                value, offset = read_payload(buf, offset, child_type)
                result[name] = value
        raise ValueError("unsupported tag type %d" % tag_type)

    offset = 0
    (tag_type,) = struct.unpack_from(">B", data, offset)
    offset += 1
    if tag_type != TAG_COMPOUND:
        raise ValueError("root is not a compound")
    _, offset = read_string(data, offset)
    root, _ = read_payload(data, offset, TAG_COMPOUND)
    return root


def read_civics(world_dir: Path):
    path = world_dir / "data" / (KEY + ".dat")
    if not path.exists():
        return None
    raw = path.read_bytes()
    try:
        raw = gzip.decompress(raw)
    except OSError:
        pass
    return _read_nbt(raw)


def _uuid_text(values) -> str:
    return str(uuid.UUID(int=((values[0] & 0xFFFFFFFF) << 96) | ((values[1] & 0xFFFFFFFF) << 64)
                           | ((values[2] & 0xFFFFFFFF) << 32) | (values[3] & 0xFFFFFFFF)))


def show(world_dir: Path) -> int:
    root = read_civics(world_dir)
    if root is None:
        print("no %s.dat" % KEY)
        return 1
    for nation in root.get("Nations", []):
        print("королевство %s ruler=%s treasury=%s" % (
            nation.get("Name"), _uuid_text(nation.get("Id")), nation.get("Treasury")))
    for town in root.get("Towns", []):
        print("город %s id=%s mayor=%s nation=%s" % (
            town.get("Name"), _uuid_text(town.get("Id")), _uuid_text(town.get("Mayor")),
            _uuid_text(town.get("Nation")) if "Nation" in town else "-"))
    print("участков: %d, жителей: %d" % (len(root.get("Plots", [])), len(root.get("Members", []))))
    return 0


def main(argv) -> int:
    if len(argv) < 3:
        print(__doc__)
        return 2
    action, world_dir = argv[1], Path(argv[2])
    if action == "write":
        path = world_dir / "data" / (KEY + ".dat")
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(gzip.compress(_root(), mtime=0))
        print("legacy %s written: %s" % (KEY, path))
        return 0
    if action == "show":
        return show(world_dir)
    if action == "reset":
        path = world_dir / "data" / (KEY + ".dat")
        if path.exists():
            path.unlink()
            print("legacy %s removed" % KEY)
        return 0
    print(__doc__)
    return 2


if __name__ == "__main__":
    sys.exit(main(sys.argv))
