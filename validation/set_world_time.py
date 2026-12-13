"""Sets the hour of a world copy before the server starts.

The vanilla time command is shadowed by the calendar of TFC, so the hour of
the world is written into level.dat instead. The day of the world is kept.
"""
import gzip
import struct
import sys

path = sys.argv[1]
time = int(sys.argv[2])

data = open(path, "rb").read()
raw = gzip.decompress(data) if data[:2] == b"\x1f\x8b" else data
marker = b"\x04\x00\x07DayTime"
idx = raw.find(marker)
if idx < 0:
    print("DayTime not found")
    sys.exit(1)
value_at = idx + len(marker)
old = struct.unpack_from(">q", raw, value_at)[0]
new = (old // 24000) * 24000 + (time % 24000)
raw = raw[:value_at] + struct.pack(">q", new) + raw[value_at + 8:]
open(path, "wb").write(gzip.compress(raw))
print("DayTime", old, "->", new, "(day", old // 24000, "time", time, ")")
