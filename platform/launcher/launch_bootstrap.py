"""Start local Kingdom developer auth transparently, then the existing launcher GUI.

Only for a local test build. The public release must use HTTPS auth and a
server-side Forge bridge. The auth endpoint is deliberately loopback-only.
"""
from __future__ import annotations
import os
import runpy
import subprocess
import sys
import time
from pathlib import Path
from urllib.request import urlopen

APP_DIR = Path(__file__).resolve().parent
AUTH_HEALTH = 'http://127.0.0.1:8766/health'


def auth_running() -> bool:
    try:
        with urlopen(AUTH_HEALTH, timeout=0.6) as response:
            return response.status == 200 and b'local_dev' in response.read(1024)
    except (OSError, ValueError):
        return False


def start_local_auth() -> bool:
    if auth_running():
        return True
    flags = getattr(subprocess, 'CREATE_NO_WINDOW', 0)
    log_root = Path(os.environ.get('LOCALAPPDATA') or str(Path.home())) / 'ProjectKingdom'
    log_root.mkdir(parents=True, exist_ok=True)
    # Do not expose the process on external IPs; the service binds to 127.0.0.1.
    with (log_root / 'auth-dev.log').open('ab') as log:
        command = ([sys.executable, '--serve-local-auth'] if getattr(sys, 'frozen', False)
                   else [sys.executable, str(APP_DIR / 'kingdom_auth_service.py'), '--host', '127.0.0.1', '--port', '8766'])
        subprocess.Popen(command, cwd=str(APP_DIR),
                         stdout=log, stderr=subprocess.STDOUT, stdin=subprocess.DEVNULL,
                         creationflags=flags, close_fds=True)
    for _ in range(40):
        if auth_running():
            return True
        time.sleep(0.15)
    return False


if __name__ == '__main__':
    os.chdir(APP_DIR)
    from launcher import load_settings
    local_auth = load_settings().get("auth_url", "").rstrip("/") == "http://127.0.0.1:8766"
    if local_auth and not start_local_auth():
        # Error is shown in the GUI rather than hiding a background service failure.
        from tkinter import messagebox, Tk
        root = Tk()
        root.withdraw()
        messagebox.showerror('Kingdom Auth DEV', 'Не удалось запустить локальную авторизацию. '
                             'Проверь %LOCALAPPDATA%\\ProjectKingdom\\auth-dev.log')
        root.destroy()
        raise SystemExit(1)
    runpy.run_path(str(APP_DIR / 'launcher.py'), run_name='__main__')
