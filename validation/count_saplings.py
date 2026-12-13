"""Counts the saplings of a forest area in the live world of the server.

The answer of the server to a condition of `execute if` does not reach RCON,
so a scoreboard carries the result: the marker is 1, a matching cell sets it
to 0. The whole area is read over one connection, so the scan of a plot is
fast even when it is made every few seconds.

Usage: py -3 count_saplings.py <host> <port> <password> <block> <minX> <maxX> <y> <minZ> <maxZ>
"""
import socket
import struct
import sys

TYPE_LOGIN = 3
TYPE_COMMAND = 2
OBJECTIVE = 'task31sapling'


def _packet(request_id, packet_type, body):
    payload = body.encode('utf-8') + b'\x00\x00'
    return struct.pack('<iii', 4 + 4 + len(payload), request_id, packet_type) + payload


def _read(sock):
    raw = b''
    while len(raw) < 4:
        chunk = sock.recv(4 - len(raw))
        if not chunk:
            return ''
        raw += chunk
    length = struct.unpack('<i', raw)[0]
    data = b''
    while len(data) < length:
        chunk = sock.recv(length - len(data))
        if not chunk:
            break
        data += chunk
    return data[8:].decode('utf-8', 'replace').strip('\x00')


class Client:
    def __init__(self, host, port, password):
        self.sock = socket.create_connection((host, port), 30)
        self.sock.sendall(_packet(1, TYPE_LOGIN, password))
        if 'Bad' in (_read(self.sock) or ''):
            raise RuntimeError('RCON LOGIN FAILED')
        self.id = 2

    def run(self, command):
        self.id += 1
        self.sock.sendall(_packet(self.id, TYPE_COMMAND, command))
        return _read(self.sock) or ''

    def close(self):
        try:
            self.sock.close()
        except OSError:
            pass


def main(argv):
    host = argv[1] if len(argv) > 1 else '127.0.0.1'
    port = int(argv[2]) if len(argv) > 2 else 25575
    password = argv[3] if len(argv) > 3 else ''
    block = argv[4] if len(argv) > 4 else ''
    min_x, max_x, y, min_z, max_z = (int(v) for v in argv[5:10])
    client = Client(host, port, password)
    try:
        client.run('scoreboard objectives add %s dummy' % OBJECTIVE)
        found = []
        for x in range(min_x + 1, max_x):
            for z in range(min_z + 1, max_z):
                client.run('scoreboard players set #probe %s 1' % OBJECTIVE)
                client.run('execute if block %d %d %d %s run scoreboard players set #probe %s 0'
                           % (x, y, z, block, OBJECTIVE))
                answer = client.run('scoreboard players get #probe %s' % OBJECTIVE)
                if 'has 0' in answer:
                    found.append((x, y, z))
    finally:
        client.close()
    for x, yy, z in found:
        print('SAPLING %d %d %d' % (x, yy, z))
    print('COUNT %d' % len(found))


if __name__ == '__main__':
    main(sys.argv)
