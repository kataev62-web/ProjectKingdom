"""Network-resilient downloads for minecraft-launcher-lib.

Written for Project Kingdom; no game data is included.  Downloads are kept in
*.part and resumed after network interruptions where HTTP Range is supported.
Successful downloads are atomically moved to their destination only after the
expected SHA-1 digest has been verified (when provided by Mojang).
"""
from __future__ import annotations

import hashlib
import lzma
import os
import re
import time
from contextlib import contextmanager
from pathlib import Path
from urllib.parse import urlsplit
from typing import Any, Callable

import requests

RETRIES_PER_FILE = 6
BLOCK_SIZE = 256 * 1024


def _digest(path: Path) -> str:
    h = hashlib.sha1()
    with path.open('rb') as inp:
        for block in iter(lambda: inp.read(1024 * 1024), b''):
            h.update(block)
    return h.hexdigest()


def _notify(callback: dict | None, message: str) -> None:
    if callback:
        callback.get('setStatus', lambda _: None)(message)


def download_file(url: str, path: str | os.PathLike, callback: dict | None = None,
                  sha1: str | None = None, lzma_compressed: bool | None = False,
                  session: Any = None, minecraft_directory: str | os.PathLike | None = None,
                  overwrite: bool | None = False) -> bool:
    """Replacement with the exact public signature of library `_helper.download_file`.

    Does not alter verified files. Safely handles broken responses, HTTP 429,
    transient 5xx, and servers that ignore/incorrectly honour Range requests.
    """
    dest = Path(path)
    if minecraft_directory is not None:
        root = Path(minecraft_directory).resolve()
        if not dest.resolve().is_relative_to(root):
            raise ValueError('Попытка скачать файл за пределы игровой папки.')
    if urlsplit(url).scheme != 'https':
        raise ValueError('Для игровых файлов разрешены только HTTPS-ссылки.')
    if dest.is_file() and not overwrite:
        if sha1 is None or _digest(dest) == sha1:
            return False

    dest.parent.mkdir(parents=True, exist_ok=True)
    # Store the compressed source separately from decompressed output.
    partial = dest.with_name(dest.name + ('.lzma.part' if lzma_compressed else '.part'))
    requester = session or requests
    filename = dest.name[:70]
    last_error: Exception | None = None
    for attempt in range(1, RETRIES_PER_FILE + 1):
        offset = partial.stat().st_size if partial.exists() else 0
        headers = {'User-Agent': 'ProjectKingdomLauncher/0.4.1'}
        if offset:
            headers['Range'] = f'bytes={offset}-'
        try:
            response = requester.get(url, headers=headers, stream=True, timeout=(12, 45))
            try:
                status = response.status_code
                if status == 416:
                    partial.unlink(missing_ok=True)
                    raise IOError('Сервер отверг позицию докачки')
                if status not in (200, 206):
                    response.raise_for_status()
                    raise IOError(f'HTTP {status} при загрузке {filename}')

                # A server may ignore Range and respond with a full file (200).
                # Never append this to the partial download.
                if status == 206:
                    value = response.headers.get('Content-Range', '')
                    match = re.fullmatch(r'bytes\s+(\d+)-(\d+)/(\d+|\*)', value)
                    if not match or int(match.group(1)) != offset:
                        partial.unlink(missing_ok=True)
                        raise IOError('Сервер вернул неверный диапазон докачки')
                    append = True
                else:
                    append = False
                    offset = 0
                length = response.headers.get('Content-Length', '')
                expected_bytes = int(length) if length.isdecimal() else None
                received = 0
                last_update = time.monotonic()
                with partial.open('ab' if append else 'wb') as out:
                    for block in response.iter_content(chunk_size=BLOCK_SIZE):
                        if block:
                            out.write(block)
                            received += len(block)
                            # Large files can take minutes over a VPN. Show
                            # traffic still flowing without disrupting the
                            # installer's file-count progress bar.
                            if (expected_bytes is not None and expected_bytes > 12 * 1024 * 1024
                                    and time.monotonic() - last_update >= 5):
                                mb_done = (offset + received) / (1024 * 1024)
                                mb_total = (offset + expected_bytes) / (1024 * 1024)
                                _notify(callback, f'Загрузка {filename}: {mb_done:.1f} / {mb_total:.1f} МБ')
                                last_update = time.monotonic()
                if expected_bytes is not None and expected_bytes != received:
                    raise IOError(f'Передано {received} из {expected_bytes} байт')
                if not partial.stat().st_size:
                    raise IOError('Сервер вернул пустой файл')
                if lzma_compressed:
                    try:
                        decoded = lzma.decompress(partial.read_bytes())
                    except lzma.LZMAError as exc:
                        raise IOError('Не удалось распаковать неполный LZMA-файл') from exc
                    output = dest.with_name(dest.name + '.decoded.part')
                    output.write_bytes(decoded)
                    if sha1 is not None and _digest(output) != sha1:
                        output.unlink(missing_ok=True)
                        raise IOError('SHA-1 распакованного файла не совпал')
                    output.replace(dest)
                    partial.unlink(missing_ok=True)
                else:
                    if sha1 is not None and _digest(partial) != sha1:
                        # If the length matched but digest did not, we cannot
                        # trust bytes already stored; download clean next time.
                        partial.unlink(missing_ok=True)
                        raise IOError('Контрольная сумма SHA-1 не совпала')
                    partial.replace(dest)
                return True
            finally:
                response.close()
        except (requests.RequestException, OSError, EOFError, ValueError) as exc:
            last_error = exc
            if isinstance(exc, requests.HTTPError):
                code = exc.response.status_code if exc.response is not None else 0
                if code in (400, 401, 403, 404, 410):
                    raise RuntimeError(f'Сервер отклонил файл {filename}: HTTP {code}') from exc
            if attempt == RETRIES_PER_FILE:
                break
            _notify(callback, f'Обрыв соединения: {filename}. Докачка, попытка {attempt + 1}/{RETRIES_PER_FILE}...')
            time.sleep(min(attempt * 1.2, 5))
    raise RuntimeError(f'Не удалось скачать {filename} после {RETRIES_PER_FILE} попыток. '
                       f'Проверь VPN и повтори установку. Уже загруженные файлы сохраняются. '
                       f'Причина: {last_error}') from last_error


@contextmanager
def enable_reliable_download(lib: Any):
    """Patch only while a single installation is running; restore afterwards."""
    members = []
    for name in ('_helper', 'install', 'runtime'):
        module = getattr(lib, name, None)
        if module is not None and hasattr(module, 'download_file'):
            members.append((module, module.download_file))
            module.download_file = download_file
    # Use fewer parallel transfers on unstable VPN connections.  The upstream
    # installer normally creates a thread pool sized to the CPU.
    install_module = getattr(lib, 'install', None)
    if install_module is not None:
        for func_name in ('install_libraries', 'install_assets'):
            old = getattr(install_module, func_name, None)
            if not callable(old):
                continue
            def limited(*args, _old=old, **kwargs):
                kwargs.setdefault('max_workers', 3)
                return _old(*args, **kwargs)
            members.append((install_module, func_name, old))
            setattr(install_module, func_name, limited)
        if hasattr(install_module, 'install_jvm_runtime'):
            old = install_module.install_jvm_runtime
            members.append((install_module, 'install_jvm_runtime', old))
            # Minecraft 1.20.1 uses Java 17, which the launcher verifies
            # beforehand. Don't download a second bundled Java runtime.
            def skip_bundled_runtime(*args, **kwargs):
                if args and len(args) > 2 and isinstance(args[2], dict):
                    _notify(args[2], 'Java 17 уже установлена — пропускаем дополнительную загрузку Java.')
                elif 'callback' in kwargs:
                    _notify(kwargs['callback'], 'Java 17 уже установлена — дополнительная Java не нужна.')
            install_module.install_jvm_runtime = skip_bundled_runtime
    try:
        yield
    finally:
        for member in reversed(members):
            if len(member) == 3:
                module, name, old = member
                setattr(module, name, old)
            else:
                module, old = member
                module.download_file = old
