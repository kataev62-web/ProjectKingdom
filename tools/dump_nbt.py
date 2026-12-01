import gzip, struct, sys

TAG_END, TAG_BYTE, TAG_SHORT, TAG_INT, TAG_LONG, TAG_FLOAT, TAG_DOUBLE = 0, 1, 2, 3, 4, 5, 6
TAG_BYTE_ARRAY, TAG_STRING, TAG_LIST, TAG_COMPOUND, TAG_INT_ARRAY, TAG_LONG_ARRAY = 7, 8, 9, 10, 11, 12

class Reader:
    def __init__(self, data):
        self.data = data
        self.pos = 0
    def read(self, count):
        chunk = self.data[self.pos:self.pos + count]
        self.pos += count
        return chunk
    def u1(self): return self.read(1)[0]
    def i1(self): return struct.unpack('>b', self.read(1))[0]
    def i2(self): return struct.unpack('>h', self.read(2))[0]
    def u2(self): return struct.unpack('>H', self.read(2))[0]
    def i4(self): return struct.unpack('>i', self.read(4))[0]
    def i8(self): return struct.unpack('>q', self.read(8))[0]
    def f4(self): return struct.unpack('>f', self.read(4))[0]
    def f8(self): return struct.unpack('>d', self.read(8))[0]
    def string(self): return self.read(self.u2()).decode('utf-8', 'replace')

def read_payload(reader, tag):
    if tag == TAG_BYTE: return reader.i1()
    if tag == TAG_SHORT: return reader.i2()
    if tag == TAG_INT: return reader.i4()
    if tag == TAG_LONG: return reader.i8()
    if tag == TAG_FLOAT: return reader.f4()
    if tag == TAG_DOUBLE: return reader.f8()
    if tag == TAG_BYTE_ARRAY:
        size = reader.i4(); return list(reader.read(size))
    if tag == TAG_STRING: return reader.string()
    if tag == TAG_LIST:
        item = reader.u1(); size = reader.i4()
        return [read_payload(reader, item) for _ in range(max(0, size))]
    if tag == TAG_COMPOUND: return read_compound(reader)
    if tag == TAG_INT_ARRAY:
        size = reader.i4(); return list(struct.unpack('>%di' % size, reader.read(size * 4)))
    if tag == TAG_LONG_ARRAY:
        size = reader.i4(); return list(struct.unpack('>%dq' % size, reader.read(size * 8)))
    raise ValueError('unknown tag %d' % tag)

def read_compound(reader):
    result = {}
    while True:
        tag = reader.u1()
        if tag == TAG_END: return result
        name = reader.string()
        result[name] = read_payload(reader, tag)

def dump(value, indent=0):
    pad = '  ' * indent
    if isinstance(value, dict):
        for key, item in value.items():
            if isinstance(item, (dict, list)):
                print('%s%s:' % (pad, key))
                dump(item, indent + 1)
            else:
                print('%s%s = %s' % (pad, key, item))
    elif isinstance(value, list):
        for index, item in enumerate(value):
            if isinstance(item, (dict, list)):
                print('%s[%d]:' % (pad, index))
                dump(item, indent + 1)
            else:
                print('%s[%d] = %s' % (pad, index, item))

for target in sys.argv[1:]:
    with gzip.open(target, 'rb') as fh:
        raw = fh.read()
    reader = Reader(raw)
    reader.u1()
    reader.string()
    print('== %s ==' % target)
    dump(read_compound(reader))
