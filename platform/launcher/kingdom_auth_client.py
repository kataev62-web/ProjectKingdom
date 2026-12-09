"""Strict client for the Kingdom local-dev account API.

Do not send passwords over plain HTTP except to localhost during development.
Session and ticket values remain in memory and must never be logged.
"""
from __future__ import annotations

import json
import base64
import urllib.error
import urllib.request
from urllib.parse import urlsplit
from skin_codec import skin_to_base64, validate_skin_bytes


class KingdomAuthError(RuntimeError):
    pass


class _NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        raise KingdomAuthError('Перенаправление запрещено: проверь адрес сервиса аккаунтов.')


class KingdomAuthClient:
    def __init__(self, base_url: str = 'http://127.0.0.1:8766'):
        url = urlsplit(base_url)
        local = url.hostname in ('localhost', '127.0.0.1', '::1')
        if (url.scheme != 'https' and not (url.scheme == 'http' and local)) or url.username or url.password or url.query or url.fragment or url.path not in ('','/'):
            raise ValueError('Нужен HTTPS-адрес либо локальный http://127.0.0.1:8766.')
        if not url.netloc:
            raise ValueError('Адрес сервиса аккаунтов не указан.')
        self.base_url = base_url.rstrip('/')
        self.opener = urllib.request.build_opener(_NoRedirect)

    def request(self, path: str, data: dict | None = None, token: str = '') -> dict:
        payload = json.dumps(data).encode('utf-8') if data is not None else None
        headers = {'Accept': 'application/json', 'Content-Type': 'application/json'}
        if token:
            headers['Authorization'] = 'Bearer ' + token
        req = urllib.request.Request(self.base_url + path, payload, headers, method='POST' if data is not None else 'GET')
        try:
            with self.opener.open(req, timeout=8) as response:
                return json.loads(response.read(512 * 1024 if path == '/v1/skin' else 32768))
        except urllib.error.HTTPError as exc:
            try:
                message = json.loads(exc.read(32768)).get('error', 'Ошибка сервиса аккаунтов')
            except (ValueError, UnicodeDecodeError):
                message = 'Ошибка сервиса аккаунтов'
            raise KingdomAuthError(str(message)) from None
        except (TimeoutError, urllib.error.URLError) as exc:
            raise KingdomAuthError('Сервис аккаунтов недоступен. Запусти START_AUTH_LOCAL.bat для локального теста.') from exc

    def register(self, username: str, password: str) -> dict:
        return self.request('/v1/register', {'username': username, 'password': password})

    def login(self, username: str, password: str) -> dict:
        return self.request('/v1/login', {'username': username, 'password': password})

    def create_character(self, token: str, name: str, appearance: dict | None = None, skin_png: bytes | None = None) -> dict:
        payload = {'name': name, 'appearance': appearance}
        if skin_png is not None:
            payload['skin_png'] = skin_to_base64(skin_png)
        return self.request('/v1/character', payload, token)

    def update_appearance(self, token: str, appearance: dict) -> dict:
        return self.request('/v1/appearance', {'appearance': appearance}, token)

    def update_skin(self, token: str, appearance: dict, skin_png: bytes) -> dict:
        return self.request('/v1/skin', {'appearance': appearance, 'skin_png': skin_to_base64(skin_png)}, token)

    def reset_skin(self, token: str, appearance: dict) -> dict:
        return self.request('/v1/skin/reset', {'appearance': appearance}, token)

    def get_skin(self, token: str) -> bytes:
        payload = self.request('/v1/skin', token=token)
        try:
            raw = base64.b64decode(payload['skin_png'], validate=True)
            data = validate_skin_bytes(raw)
            if payload['sha256'] != data.sha256:
                raise ValueError('Несовпадение контрольной суммы скина')
            return data.png
        except (KeyError, ValueError) as exc:
            raise KingdomAuthError('Сервис вернул повреждённый скин.') from exc

    def profile(self, token: str) -> dict:
        return self.request('/v1/profile', token=token)

    def issue_ticket(self, token: str) -> dict:
        return self.request('/v1/ticket', {}, token)
