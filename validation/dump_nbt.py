"""Minimal NBT (.dat, gzip) dumper for diagnostics."""
import gzip
import struct
import sys

TAG_END = 0
TAG_BYTE = 1
TAG_SHORT = 2
TAG_INT = 3
TAG_LONG = 4
TAG_FLOAT = 5
TAG_DOUBLE = 6
TAG_BYTE_ARRAY = 7
TAG_STRING = 8
TAG_LIST = 9
TAG_COMPOUND = 10
TAG_INT_ARRAY = 11
TAG_LONG_ARRAY = 12


class Reader:
    def __init__(self, data):
        self.data = data
        self.pos = 0

    def u1(self):
        v = self.data[self.pos]
        self.pos += 1
        return v

    def i1(self):
        v = struct.unpack_from('>b', self.data, self.pos)[0]
        self.pos += 1
        return v

    def i2(self):
        v = struct.unpack_from('>h', self.data, self.pos)[0]
        self.pos += 2
        return v

    def u2(self):
        v = struct.unpack_from('>H', self.data, self.pos)[0]
        self.pos += 2
        return v

    def i4(self):
        v = struct.unpack_from('>i', self.data, self.pos)[0]
        self.pos += 4
        return v

    def i8(self):
        v = struct.unpack_from('>q', self.data, self.pos)[0]
        self.pos += 8
        return v

    def f4(self):
        v = struct.unpack_from('>f', self.data, self.pos)[0]
        self.pos += 4
        return v

    def f8(self):
        v = struct.unpack_from('>d', self.data, self.pos)[0]
        self.pos += 8
        return v

    def string(self):
        n = self.u2()
        s = self.data[self.pos:self.pos + n].decode('utf-8', 'replace')
        self.pos += n
        return s


def read_payload(r, tag):
    if tag == TAG_BYTE:
        return r.i1()
    if tag == TAG_SHORT:
        return r.i2()
    if tag == TAG_INT:
        return r.i4()
    if tag == TAG_LONG:
        return r.i8()
    if tag == TAG_FLOAT:
        return r.f4()
    if tag == TAG_DOUBLE:
        return r.f8()
    if tag == TAG_BYTE_ARRAY:
        n = r.i4()
        v = r.data[r.pos:r.pos + n]
        r.pos += n
        return v
    if tag == TAG_STRING:
        return r.string()
    if tag == TAG_LIST:
        item = r.u1()
        n = r.i4()
        return [read_payload(r, item) for _ in range(n)]
    if tag == TAG_COMPOUND:
        out = {}
        while True:
            t = r.u1()
            if t == TAG_END:
                return out
            name = r.string()
            out[name] = read_payload(r, t)
    if tag == TAG_INT_ARRAY:
        n = r.i4()
        v = list(struct.unpack_from('>%di' % n, r.data, r.pos))
        r.pos += 4 * n
        return v
    if tag == TAG_LONG_ARRAY:
        n = r.i4()
        v = list(struct.unpack_from('>%dq' % n, r.data, r.pos))
        r.pos += 8 * n
        return v
    raise ValueError('unknown tag %d' % tag)


def load(path):
    with open(path, 'rb') as fh:
        raw = fh.read()
    if raw[:2] == b'\x1f\x8b':
        raw = gzip.decompress(raw)
    r = Reader(raw)
    tag = r.u1()
    if tag != TAG_COMPOUND:
        raise ValueError('root tag %d' % tag)
    r.string()
    return read_payload(r, TAG_COMPOUND)


def dump(value, indent=0, key=None):
    pad = '  ' * indent
    if isinstance(value, dict):
        if key is not None:
            print('%s%s:' % (pad, key))
            indent += 1
            pad = '  ' * indent
        for k, v in value.items():
            dump(v, indent, k)
    elif isinstance(value, list):
        if not value:
            print('%s%s: []' % (pad, key))
            return
        print('%s%s: [%d]' % (pad, key, len(value)))
        for item in value:
            if isinstance(item, (dict, list)):
                dump(item, indent + 1)
            else:
                print('%s  - %r' % (pad, item))
    else:
        print('%s%s: %r' % (pad, key, value))


if __name__ == '__main__':
    data = load(sys.argv[1])
    dump(data)
