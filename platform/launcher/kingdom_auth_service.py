"""Kingdom development account service (LOCAL TEST ONLY).

Never expose this plain-HTTP server to the public internet. For deployment use
HTTPS, a hardened identity service, operational monitoring and a protected
server-to-server verifier. No Minecraft license bypass is provided here.
"""
from __future__ import annotations

import argparse
import base64
import hashlib
import hmac
import json
import os
import re
import secrets
import sqlite3
import time
import uuid
from contextlib import contextmanager
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from character_appearance import validate_appearance
from skin_codec import SkinValidationError, decode_skin_base64

USERNAME = re.compile(r'^[A-Za-z0-9_]{3,24}$')
CHARACTER = re.compile(r'^[A-Za-z0-9_]{3,16}$')
SESSION_SECONDS = 6 * 3600
TICKET_SECONDS = 90
HASH_ITERATIONS = 390000
MAX_REQUEST = 16 * 1024
MAX_SKIN_REQUEST = 384 * 1024


def password_hash(password: str) -> str:
    salt = secrets.token_bytes(24)
    digest = hashlib.pbkdf2_hmac('sha256', password.encode('utf-8'), salt, HASH_ITERATIONS)
    return f'pbkdf2_sha256${HASH_ITERATIONS}${salt.hex()}${digest.hex()}'


def verify_password(password: str, saved: str) -> bool:
    try:
        algorithm, count, salt, expected = saved.split('$')
        if algorithm != 'pbkdf2_sha256' or not (100000 <= int(count) <= 1000000):
            return False
        actual = hashlib.pbkdf2_hmac('sha256', password.encode('utf-8'), bytes.fromhex(salt), int(count))
        return hmac.compare_digest(actual, bytes.fromhex(expected))
    except (ValueError, TypeError):
        return False


def token_hash(token: str) -> str:
    return hashlib.sha256(token.encode('ascii')).hexdigest()


class AuthStore:
    def __init__(self, db_path: str | Path, bridge_secret: str = ''):
        self.db_path = str(db_path)
        self.bridge_secret = bridge_secret
        Path(self.db_path).parent.mkdir(parents=True, exist_ok=True)
        with self.connect() as db:
            db.executescript('''
              CREATE TABLE IF NOT EXISTS accounts(
                  id TEXT PRIMARY KEY, username TEXT UNIQUE NOT NULL COLLATE NOCASE,
                  password_hash TEXT NOT NULL, created_at INTEGER NOT NULL);
              CREATE TABLE IF NOT EXISTS characters(
                  account_id TEXT UNIQUE NOT NULL REFERENCES accounts(id),
                  character_id TEXT UNIQUE NOT NULL, dynasty_id TEXT UNIQUE NOT NULL,
                  name TEXT UNIQUE NOT NULL COLLATE NOCASE, created_at INTEGER NOT NULL,
                  appearance TEXT NOT NULL DEFAULT '{}');
              CREATE TABLE IF NOT EXISTS custom_skins(
                  account_id TEXT PRIMARY KEY REFERENCES characters(account_id) ON DELETE CASCADE,
                  png BLOB NOT NULL, sha256 TEXT NOT NULL,
                  width INTEGER NOT NULL, height INTEGER NOT NULL);
              CREATE TABLE IF NOT EXISTS sessions(
                  token_hash TEXT PRIMARY KEY, account_id TEXT NOT NULL REFERENCES accounts(id),
                  expires_at INTEGER NOT NULL);
              CREATE TABLE IF NOT EXISTS tickets(
                  token_hash TEXT PRIMARY KEY, account_id TEXT NOT NULL REFERENCES accounts(id),
                  expires_at INTEGER NOT NULL, consumed INTEGER NOT NULL DEFAULT 0);
            ''')
            # Compatible with databases created by Launcher 0.9.0.
            columns = {row[1] for row in db.execute('PRAGMA table_info(characters)')}
            if 'appearance' not in columns:
                db.execute("ALTER TABLE characters ADD COLUMN appearance TEXT NOT NULL DEFAULT '{}'")

    @contextmanager
    def connect(self):
        db = sqlite3.connect(self.db_path, timeout=8)
        try:
            db.row_factory = sqlite3.Row
            db.execute('PRAGMA foreign_keys=ON')
            db.execute('PRAGMA busy_timeout=8000')
            with db:
                yield db
        finally:
            db.close()

    def register(self, username: str, password: str):
        if not isinstance(username, str) or not isinstance(password, str) or not USERNAME.fullmatch(username) or not 10 <= len(password) <= 128:
            return 400, {'error': 'Имя: 3–24 латинских символа/цифры/_. Пароль: 10–128 символов.'}
        account_id = str(uuid.uuid4())
        hashed = password_hash(password)
        try:
            with self.connect() as db:
                db.execute('INSERT INTO accounts VALUES (?,?,?,?)', (account_id, username, hashed, int(time.time())))
        except sqlite3.IntegrityError:
            return 409, {'error': 'Имя аккаунта уже занято.'}
        return self._make_session(account_id)

    def login(self, username: str, password: str):
        if not isinstance(username, str) or not isinstance(password, str):
            return 400, {'error': 'Неверные поля запроса.'}
        with self.connect() as db:
            account = db.execute('SELECT id,password_hash FROM accounts WHERE username=?', (username,)).fetchone()
        if not account or not verify_password(password, account['password_hash']):
            return 401, {'error': 'Неверное имя или пароль.'}
        return self._make_session(account['id'])

    def _make_session(self, account_id: str):
        token = secrets.token_urlsafe(40)
        expires = int(time.time()) + SESSION_SECONDS
        with self.connect() as db:
            # Single active launcher session per account; invalidates the old session.
            db.execute('DELETE FROM sessions WHERE account_id=?', (account_id,))
            db.execute('INSERT INTO sessions VALUES (?,?,?)', (token_hash(token), account_id, expires))
        return 200, {'session_token': token, 'expires_at': expires, 'profile': self.profile_for(account_id)}

    def session_account(self, bearer: str) -> str | None:
        if not bearer or len(bearer) > 256 or not bearer.isascii():
            return None
        with self.connect() as db:
            record = db.execute('SELECT account_id FROM sessions WHERE token_hash=? AND expires_at>?',
                                (token_hash(bearer), int(time.time()))).fetchone()
            return record['account_id'] if record else None

    def profile_for(self, account_id: str) -> dict:
        with self.connect() as db:
            account = db.execute('SELECT id,username FROM accounts WHERE id=?', (account_id,)).fetchone()
            character = db.execute('SELECT character_id,dynasty_id,name,appearance FROM characters WHERE account_id=?',
                                   (account_id,)).fetchone()
            skin = db.execute('SELECT sha256,width,height FROM custom_skins WHERE account_id=?',
                              (account_id,)).fetchone()
        if not account:
            raise ValueError('Missing account')
        data = dict(character) if character else None
        if data:
            try:
                data['appearance'] = validate_appearance(json.loads(data['appearance']))
            except (ValueError, TypeError):
                data['appearance'] = validate_appearance(None)
            data['skin'] = dict(skin) if skin else None
        return {'account_id': account['id'], 'username': account['username'],
                'character': data}

    def create_character(self, account_id: str, name: str, appearance: dict | None = None, skin_base64: str | None = None):
        if not isinstance(name, str) or not CHARACTER.fullmatch(name):
            return 400, {'error': 'Имя персонажа: 3–16 латинских букв, цифр или _.'}
        try:
            appearance = validate_appearance(appearance)
        except ValueError as exc:
            return 400, {'error': str(exc)}
        try:
            skin = decode_skin_base64(skin_base64) if skin_base64 is not None else None
        except SkinValidationError as exc:
            return 400, {'error': str(exc)}
        try:
            with self.connect() as db:
                db.execute('''INSERT INTO characters(account_id,character_id,dynasty_id,name,created_at,appearance)
                              VALUES (?,?,?,?,?,?)''',
                           (account_id, str(uuid.uuid4()), str(uuid.uuid4()), name, int(time.time()), json.dumps(appearance)))
                if skin:
                    db.execute('INSERT INTO custom_skins VALUES (?,?,?,?,?)',
                               (account_id, skin.png, skin.sha256, skin.width, skin.height))
        except sqlite3.IntegrityError:
            return 409, {'error': 'Персонаж уже существует либо это имя занято.'}
        return 200, {'profile': self.profile_for(account_id)}

    def update_appearance(self, account_id: str, appearance: dict):
        try:
            verified = validate_appearance(appearance)
        except ValueError as exc:
            return 400, {'error': str(exc)}
        with self.connect() as db:
            cursor = db.execute('UPDATE characters SET appearance=? WHERE account_id=?',
                                (json.dumps(verified), account_id))
        if cursor.rowcount != 1:
            return 409, {'error': 'Сначала создай персонажа.'}
        return 200, {'profile': self.profile_for(account_id)}

    def skin_for(self, account_id: str):
        with self.connect() as db:
            row = db.execute('SELECT png,sha256 FROM custom_skins WHERE account_id=?',
                             (account_id,)).fetchone()
        if not row:
            return 404, {'error': 'Пользовательский скин не найден.'}
        return 200, {'skin_png': base64.b64encode(row['png']).decode('ascii'), 'sha256': row['sha256']}

    def update_skin(self, account_id: str, appearance: dict, skin_base64: str):
        try:
            verified = validate_appearance(appearance)
            skin = decode_skin_base64(skin_base64)
        except ValueError as exc:
            return 400, {'error': str(exc)}
        with self.connect() as db:
            exists = db.execute('SELECT 1 FROM characters WHERE account_id=?', (account_id,)).fetchone()
            if not exists:
                return 409, {'error': 'Сначала создай персонажа.'}
            db.execute('UPDATE characters SET appearance=? WHERE account_id=?',
                       (json.dumps(verified), account_id))
            db.execute('''INSERT INTO custom_skins(account_id,png,sha256,width,height)
                          VALUES (?,?,?,?,?) ON CONFLICT(account_id) DO UPDATE SET
                          png=excluded.png, sha256=excluded.sha256,
                          width=excluded.width, height=excluded.height''',
                       (account_id, skin.png, skin.sha256, skin.width, skin.height))
        return 200, {'profile': self.profile_for(account_id)}

    def reset_skin(self, account_id: str, appearance: dict):
        try:
            verified = validate_appearance(appearance)
        except ValueError as exc:
            return 400, {'error': str(exc)}
        with self.connect() as db:
            changed = db.execute('UPDATE characters SET appearance=? WHERE account_id=?',
                                 (json.dumps(verified), account_id))
            if changed.rowcount != 1:
                return 409, {'error': 'Сначала создай персонажа.'}
            db.execute('DELETE FROM custom_skins WHERE account_id=?', (account_id,))
        return 200, {'profile': self.profile_for(account_id)}

    def ticket(self, account_id: str):
        if self.profile_for(account_id)['character'] is None:
            return 409, {'error': 'Сначала создай персонажа.'}
        raw = secrets.token_urlsafe(48)
        expires = int(time.time()) + TICKET_SECONDS
        with self.connect() as db:
            db.execute('INSERT INTO tickets VALUES (?,?,?,0)', (token_hash(raw), account_id, expires))
        return 200, {'ticket': raw, 'expires_at': expires}

    def redeem(self, raw: str, secret: str):
        if not self.bridge_secret or not hmac.compare_digest(secret, self.bridge_secret):
            return 403, {'error': 'Серверный адаптер не авторизован.'}
        if not isinstance(raw, str) or not raw.isascii() or not 20 <= len(raw) <= 256:
            return 400, {'error': 'Неверный формат билета.'}
        # Atomic redemption; concurrent requests cannot consume same ticket.
        with self.connect() as db:
            result = db.execute('UPDATE tickets SET consumed=1 WHERE token_hash=? AND consumed=0 AND expires_at>? RETURNING account_id,expires_at',
                                (token_hash(raw), int(time.time()))).fetchone()
        if not result:
            return 401, {'error': 'Билет недействителен, просрочен или уже использован.'}
        profile = self.profile_for(result['account_id'])
        return 200, {'account_id': profile['account_id'], 'character_id': profile['character']['character_id'],
                     'dynasty_id': profile['character']['dynasty_id'], 'expires_at': result['expires_at']}


class Handler(BaseHTTPRequestHandler):
    store: AuthStore
    server_version = 'KingdomAuthDev/0.1'

    def log_message(self, fmt, *args):
        # Do not log headers or payloads (credentials and session/ticket secrets).
        pass

    def respond(self, status: int, payload: dict):
        data = json.dumps(payload, ensure_ascii=False).encode('utf-8')
        self.send_response(status)
        self.send_header('Content-Type', 'application/json; charset=utf-8')
        self.send_header('Cache-Control', 'no-store')
        self.send_header('X-Content-Type-Options', 'nosniff')
        self.send_header('Content-Length', str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def do_GET(self):
        if self.path == '/health':
            return self.respond(200, {'ok': True, 'mode': 'local_dev'})
        if self.path == '/v1/skin':
            account = self.require_session()
            if account:
                status, result = self.store.skin_for(account)
                return self.respond(status, result)
            return
        if self.path == '/v1/profile':
            account = self.require_session()
            if account:
                return self.respond(200, {'profile': self.store.profile_for(account)})
            return
        self.respond(404, {'error': 'Неизвестный маршрут.'})

    def require_session(self):
        header = self.headers.get('Authorization', '')
        account = self.store.session_account(header[7:] if header.startswith('Bearer ') else '')
        if not account:
            self.respond(401, {'error': 'Требуется повторный вход.'})
        return account

    def do_POST(self):
        if self.path not in ('/v1/register', '/v1/login', '/v1/character', '/v1/appearance', '/v1/skin', '/v1/skin/reset', '/v1/ticket', '/v1/redeem'):
            return self.respond(404, {'error': 'Неизвестный маршрут.'})
        try:
            length = int(self.headers.get('Content-Length', '0'))
            if length < 0 or length > (MAX_SKIN_REQUEST if self.path in ('/v1/skin', '/v1/character') else MAX_REQUEST):
                return self.respond(413, {'error': 'Запрос слишком большой.'})
            payload = json.loads(self.rfile.read(length).decode('utf-8'))
            if not isinstance(payload, dict):
                raise ValueError()
        except (ValueError, UnicodeDecodeError, json.JSONDecodeError):
            return self.respond(400, {'error': 'Ожидается JSON-объект.'})
        if self.path == '/v1/register':
            status, result = self.store.register(payload.get('username',''), payload.get('password',''))
        elif self.path == '/v1/login':
            status, result = self.store.login(payload.get('username',''), payload.get('password',''))
        elif self.path == '/v1/redeem':
            status, result = self.store.redeem(payload.get('ticket',''), self.headers.get('X-Kingdom-Bridge-Key', ''))
        else:
            account = self.require_session()
            if not account:
                return
            if self.path == '/v1/character':
                status, result = self.store.create_character(account, payload.get('name',''), payload.get('appearance'), payload.get('skin_png'))
            elif self.path == '/v1/appearance':
                status, result = self.store.update_appearance(account, payload.get('appearance'))
            elif self.path == '/v1/skin':
                status, result = self.store.update_skin(account, payload.get('appearance'), payload.get('skin_png'))
            elif self.path == '/v1/skin/reset':
                status, result = self.store.reset_skin(account, payload.get('appearance'))
            else:
                status, result = self.store.ticket(account)
        self.respond(status, result)


def serve(address: str, port: int, db_path: str, bridge_secret: str = ''):
    if address not in ('127.0.0.1', '::1', 'localhost'):
        raise SystemExit('Тестовый Auth Server разрешено запускать только на loopback.')
    store = AuthStore(db_path, bridge_secret)
    subclass = type('KingdomAuthHandler', (Handler,), {'store': store})
    server = ThreadingHTTPServer((address, port), subclass)
    print(f'Kingdom Auth DEV: http://{address}:{server.server_port}; база: {db_path}')
    print('Не открывай этот HTTP-сервис в интернет! Для публичной версии нужны HTTPS и аудит.')
    try:
        server.serve_forever()
    finally:
        server.server_close()


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--host', default='127.0.0.1')
    parser.add_argument('--port', type=int, default=8766)
    parser.add_argument('--db', default=str(Path(os.getenv('LOCALAPPDATA') or Path.home()) / 'ProjectKingdom' / 'auth-dev.sqlite3'))
    args = parser.parse_args()
    serve(args.host, args.port, args.db, os.environ.get('KINGDOM_BRIDGE_SECRET', ''))
