"""Windows executable entry point for the existing Kingdom launcher."""
import os
from pathlib import Path
import sys
import tkinter as tk

import launch_bootstrap
from kingdom_auth_service import serve
from launcher import Launcher, load_settings


def main():
    if "--serve-local-auth" in sys.argv:
        db = Path(os.environ.get("LOCALAPPDATA") or Path.home()) / "ProjectKingdom" / "auth-dev.sqlite3"
        serve("127.0.0.1", 8766, str(db))
        return
    if "--self-test" in sys.argv:
        import minecraft_launcher_lib
        import install_ru
        root = tk.Tk()
        root.withdraw()
        app = Launcher(root)
        app.build_info()
        app.settings()
        root.update_idletasks()
        root.destroy()
        return
    if load_settings().get("auth_url", "").rstrip("/") == "http://127.0.0.1:8766":
        if not launch_bootstrap.start_local_auth():
            from tkinter import messagebox
            messagebox.showerror("Project Kingdom", "Не удаётся запустить локальный сервис аккаунтов.")
            return
    root = tk.Tk()
    Launcher(root)
    root.mainloop()


if __name__ == "__main__":
    main()
