"""Real Minecraft/Forge installation services for Project Kingdom.

No game files, credentials, or Microsoft access tokens are bundled or generated.
All Minecraft downloads are delegated to minecraft-launcher-lib (Mojang sources).
"""
from __future__ import annotations

import os
import hashlib
import re
import shutil
import subprocess
from pathlib import Path
from typing import Any, Callable
from reliable_download import enable_reliable_download

GAME_VERSION = '1.20.1'
FORGE_VERSION = '47.4.10'


def get_library():
    try:
        import minecraft_launcher_lib
    except ImportError as exc:
        raise RuntimeError('Библиотека minecraft-launcher-lib не установлена. Запусти start_windows.bat.') from exc
    return minecraft_launcher_lib


selected_java = ''


def java17_path() -> str:
    """Prefer the private Java 17 installed for Kingdom over system PATH.

    A system Java 8/21 must not override the isolated runtime. An override
    may be set for a managed installation but is version checked as well.
    """
    local = Path(os.environ.get('LOCALAPPDATA') or (Path.home() / 'AppData' / 'Local'))
    candidates = []
    override = os.environ.get('KINGDOM_JAVA_EXE', '').strip()
    if override:
        candidates.append(override)
    candidates.append(str(local / 'ProjectKingdom' / 'runtime' / 'java17' / 'bin' / 'java.exe'))
    system = shutil.which('java')
    if system:
        candidates.append(system)
    if selected_java:
        candidates = [selected_java]
    for candidate in candidates:
        if not Path(candidate).is_file():
            continue
        try:
            result = subprocess.run([candidate, '-version'], capture_output=True, text=True, timeout=12,
                                    creationflags=getattr(subprocess, 'CREATE_NO_WINDOW', 0))
        except (OSError, subprocess.TimeoutExpired):
            continue
        version = result.stderr or result.stdout
        if result.returncode == 0 and re.search(r'(?:version\s+"17(?:\.|\")|openjdk\s+17(?:\.|\s))', version):
            return candidate
    raise RuntimeError('Не найдена Java 17. Выберите исполняемый файл Java 17 в настройках лаунчера.')


def create_game_dirs(game_dir: str | Path) -> Path:
    root = Path(game_dir).expanduser()
    for part in ('mods', 'config', 'logs', 'resourcepacks', 'saves'):
        (root / part).mkdir(parents=True, exist_ok=True)
    return root


def vanilla_present(game_dir: str | Path) -> bool:
    root = Path(game_dir) / 'versions' / GAME_VERSION
    jar = root / f'{GAME_VERSION}.jar'
    if not jar.is_file() or not (root / f'{GAME_VERSION}.json').is_file():
        return False
    with jar.open('rb') as stream:
        return hashlib.file_digest(stream, 'sha1').hexdigest() == '0c3ec587af28e5a785c0b4a7b8a30f9a8f78f838'


def forge_installed_id(game_dir: str | Path) -> str | None:
    """Looks for a Forge profile JSON. This is a presence check, NOT hash verification."""
    versions = Path(game_dir) / 'versions'
    if not versions.is_dir():
        return None
    matching = []
    for path in versions.iterdir():
        if path.is_dir() and path.name == f'{GAME_VERSION}-forge-{FORGE_VERSION}' and (path / (path.name + '.json')).is_file():
            matching.append(path.name)
    return sorted(matching, reverse=True)[0] if matching else None


def get_install_status(game_dir: str | Path) -> dict[str, Any]:
    game_dir = Path(game_dir)
    forge_id = forge_installed_id(game_dir)
    return {
        'game_dir': str(game_dir),
        'vanilla': vanilla_present(game_dir),
        'forge': forge_id,
        'mods': len(list((game_dir / 'mods').glob('*.jar'))) if (game_dir / 'mods').is_dir() else 0,
    }


def progress_callbacks(notify: Callable[[str, Any], None]) -> dict:
    return {
        'setStatus': lambda msg: notify('status', str(msg)),
        'setProgress': lambda value: notify('progress', int(value)),
        'setMax': lambda value: notify('max', max(int(value), 1)),
    }


def install_vanilla(game_dir: str | Path, notify: Callable[[str, Any], None]) -> None:
    java17_path()  # Fail early rather than after several gigabytes have been downloaded.
    lib = get_library()
    root = create_game_dirs(game_dir)
    notify('status', f'Установка / восстановление Minecraft {GAME_VERSION}...')
    # Installation retains previously verified files on disk.  Retry resumable
    # network downloads inside the library rather than redoing all files.
    with enable_reliable_download(lib):
        lib.install.install_minecraft_version(GAME_VERSION, str(root), callback=progress_callbacks(notify))
    if not vanilla_present(root):
        raise RuntimeError('Установка завершилась, но основные файлы Minecraft не найдены.')
    notify('status', f'Minecraft {GAME_VERSION}: файлы обнаружены.')


def install_forge(game_dir: str | Path, notify: Callable[[str, Any], None]) -> str:
    java = java17_path()
    lib = get_library()
    root = create_game_dirs(game_dir)
    if not vanilla_present(root):
        install_vanilla(root, notify)
    notify('status', f'Установка Forge {FORGE_VERSION} для Minecraft {GAME_VERSION}...')
    loader = lib.mod_loader.get_mod_loader('forge')
    with enable_reliable_download(lib):
        installed_id = loader.install(GAME_VERSION, str(root), loader_version=FORGE_VERSION,
                                      callback=progress_callbacks(notify), java=java)
    found = forge_installed_id(root)
    if not found:
        raise RuntimeError('Установщик Forge завершился, но профиль Forge не появился.')
    notify('status', f'Forge: обнаружен профиль {found}')
    return str(installed_id or found)


def get_launch_command(game_dir: str | Path, auth: dict[str, str], ram_gb: int, resolution: str,
                       fullscreen: bool, server_address: str = '') -> list[str]:
    """Construct launch command for either official or local test identity.

    Local mode sends no valid Microsoft session token. It can only join servers
    configured for offline authentication; it never grants a game entitlement.
    """
    if auth.get('mode') == 'offline':
        if not re.fullmatch(r'[A-Za-z0-9_]{3,16}', auth.get('name', '')):
            raise ValueError('Никнейм должен содержать 3–16 латинских букв, цифр или _.')
        import uuid
        auth = {'name': auth['name'], 'id': uuid.uuid3(uuid.NAMESPACE_DNS, 'OfflinePlayer:' + auth['name']).hex,
                'access_token': '0', 'mode': 'offline'}
    elif not all(auth.get(field) for field in ('name', 'id', 'access_token')):
        raise RuntimeError('Выполни вход через Microsoft или выбери локальный тестовый профиль.')
    installed = forge_installed_id(game_dir)
    if not vanilla_present(game_dir) or not installed:
        raise RuntimeError('Сначала установи Minecraft 1.20.1 и Forge в разделе «Сборка».')
    java = java17_path()
    m = re.fullmatch(r'(\d{3,5})x(\d{3,5})', resolution)
    if not m:
        raise ValueError('Неверное разрешение экрана.')
    ram_gb = max(2, min(8, int(ram_gb)))
    lib = get_library()
    set_fullscreen(game_dir, bool(fullscreen))
    options = {
        'username': auth['name'],
        'uuid': auth['id'],
        'token': auth['access_token'],
        'launcherName': 'ProjectKingdom',
        'launcherVersion': '24',
        'gameDirectory': str(Path(game_dir).expanduser()),
        'executablePath': java,
        'jvmArguments': [f'-Xmx{ram_gb}G', '-Xms1G'],
        'customResolution': True,
        'resolutionWidth': m.group(1),
        'resolutionHeight': m.group(2),
    }
    command = lib.command.get_minecraft_command(installed, str(Path(game_dir).expanduser()), options)
    host, port = parse_server_address(server_address)
    if host:
        if auth.get('mode') == 'offline' and host.lower() not in ('127.0.0.1', 'localhost'):
            raise ValueError('Локальный тестовый профиль нельзя подключать к удалённым серверам. Для публичной игры нужен официальный вход Minecraft.')
        command.extend(['--server', host, '--port', str(port)])
    return command


def set_fullscreen(game_dir: str | Path, enabled: bool) -> None:
    """Apply the checkbox to Minecraft's own video settings before launching."""
    path = Path(game_dir) / 'options.txt'
    lines = path.read_text(encoding='utf-8').splitlines() if path.is_file() else []
    value = 'fullscreen:true' if enabled else 'fullscreen:false'
    lines = [line for line in lines if not line.startswith('fullscreen:')]
    lines.append(value)
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text('\n'.join(lines) + '\n', encoding='utf-8')


def parse_server_address(address: str) -> tuple[str, int]:
    """Return server host/port for Minecraft's documented --server/--port flags.

    Empty address means open the main menu. Reject shell/meta characters even
    though the subprocess uses a list, to keep configuration intentionally narrow.
    """
    address = address.strip()
    if not address:
        return ('', 0)
    match = re.fullmatch(r'([A-Za-z0-9][A-Za-z0-9.-]{0,252})(?::([0-9]{1,5}))?', address)
    if not match or '..' in match.group(1):
        raise ValueError('Адрес сервера: укажи домен/IP и необязательный порт, например 127.0.0.1:25565.')
    port = int(match.group(2) or 25565)
    if not 1 <= port <= 65535:
        raise ValueError('Порт сервера должен быть от 1 до 65535.')
    return match.group(1), port
