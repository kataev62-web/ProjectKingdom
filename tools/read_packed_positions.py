import gzip, struct, sys

path = sys.argv[1]
with gzip.open(path, 'rb') as fh:
    data = fh.read()

def unpack_position(value):
    x = value >> 38
    z = (value << 26) >> 38
    y = value & 0xFFFFFF
    if y >= 1 << 23:
        y -= 1 << 24
    return x, y, z

# Long tags carry their payload with a two byte type prefix.
found = []
index = 0
while True:
    index = data.find(b'\x03', index)
    if index < 0 or index + 10 >= len(data):
        break
    value = struct.unpack('>q', data[index + 1:index + 9])[0]
    if value == 0:
        index += 1
        continue
    x, y, z = unpack_position(value)
    if -4096 <= x <= 4096 and -4096 <= z <= 4096 and -512 <= y <= 1024:
        found.append((x, y, z, value))
    index += 1

seen = []
for item in found:
    if item[:3] not in [f[:3] for f in seen]:
        seen.append(item)
for item in seen[:40]:
    print("packed position:", item[0], item[1], item[2])
if not seen:
    print("no packed positions found, size", len(data))
