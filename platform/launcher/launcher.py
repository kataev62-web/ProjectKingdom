"""Project Kingdom Launcher 24.0 — automatic local game preparation and start."""
import json
import queue
import os
import re
import subprocess
import threading
import shutil
import uuid
import sys
import webbrowser
import tkinter as tk
from pathlib import Path
from tkinter import messagebox, ttk
try:
    import truststore
except ImportError:
    # Standard Python HTTPS certificate verification remains enabled.
    # start_windows.bat installs truststore on Windows.
    truststore = None
if truststore is not None:
    truststore.inject_into_ssl()
import engine
import mod_install
import local_repository
import quick_play
from kingdom_auth_client import KingdomAuthClient, KingdomAuthError
from character_studio import CharacterStudio

VERSION = '24.0'
BASE = Path(getattr(sys, '_MEIPASS', Path(__file__).resolve().parent))
LAUNCHER_HOME = Path(sys.executable).resolve().parent if getattr(sys, 'frozen', False) else BASE
CONFIG = Path(os.getenv('APPDATA', str(Path.home()))) / 'ProjectKingdom' / 'launcher.json'
DEFAULTS = {'ram_gb': 6, 'resolution': '1280x720', 'fullscreen': False, 'game_dir': str(local_repository.ROOT / 'game'), 'nickname': 'Traveler', 'ms_client_id': '', 'ms_redirect_uri': 'http://localhost:8765', 'auth_url': 'http://127.0.0.1:8766', 'server_address': 'de1.nkohosting.com:15072', 'performance_profile': 'Средний', 'java_path': ''}
DARK = '#151a16'
PANEL = '#20251e'
GOLD = '#f1c657'
TEXT = '#f6ead1'
MUTED = '#b6b6a3'


def load_settings():
    defaults = DEFAULTS.copy()
    public = quick_play.BUNDLE / 'connection.json'
    if public.is_file():
        data = json.loads(public.read_text(encoding='utf-8'))
        defaults.update({k: data[k] for k in ('server_address', 'auth_url', 'ms_client_id', 'ms_redirect_uri') if data.get(k)})
    try:
        data = json.loads(CONFIG.read_text(encoding='utf-8'))
        return {**defaults, **{k: v for k, v in data.items() if k in DEFAULTS}}
    except (OSError, ValueError, TypeError):
        return dict(defaults)


class Launcher:
    def __init__(self, root):
        self.root = root
        self.config = load_settings()
        engine.selected_java = self.config.get('java_path', '')
        self.old_game_dir = self.config.get("game_dir", "")
        if not (Path(self.old_game_dir) / "versions").exists():
            self.config["game_dir"] = str(local_repository.ROOT / "game")
        self.image = None
        self.events = queue.Queue()
        self.busy = False
        self.game_running = False
        self.step_detail = None
        self.login_data = None  # Microsoft tokens are kept in RAM only, never on disk.
        self.pending_auth = None
        self.kingdom_session = None  # RAM only; development Auth API session
        self.kingdom_profile = None
        self.progressbar = None
        self.install_log = None
        self.status_detail = None
        self.root.title('Project Kingdom Launcher — ' + VERSION)
        self.root.geometry('1180x780')
        self.root.minsize(860, 620)
        self.root.configure(bg=DARK)
        self.build()
        self.kingdom_account()
        self.root.after(100, self.poll_events)

    def label(self, parent, text, size=12, color=TEXT, bold=False, bg=None, **kw):
        return tk.Label(parent, text=text, font=('Segoe UI', size, 'bold' if bold else 'normal'),
                        fg=color, bg=bg or parent.cget('bg'), **kw)

    def button(self, parent, title, action, bg='#3d3426', fg=TEXT, **kw):
        return tk.Button(parent, text=title, command=action, bg=bg, fg=fg,
                         activebackground='#587a30', activeforeground='white', relief='flat',
                         cursor='hand2', font=('Segoe UI', 12, 'bold'), bd=0, **kw)

    def build(self):
        top = tk.Frame(self.root, bg='#263020', height=78)
        top.pack(fill='x')
        top.pack_propagate(False)
        self.label(top, '♛  PROJECT KINGDOM', 25, GOLD, True).pack(side='left', padx=24, pady=12)
        self.label(top, 'ЛАУНЧЕР  •  ' + VERSION, 11, MUTED).pack(side='right', padx=24)

        body = tk.Frame(self.root, bg=DARK)
        body.pack(fill='both', expand=True)
        menu = tk.Frame(body, bg='#2b271f', width=190)
        menu.pack(side='left', fill='y')
        menu.pack_propagate(False)
        for name, callback in [('⌂  Главная', self.home), ('▶  Играть', self.play),
                               ('▣  Сборка', self.build_info), ('♜  Сервер', self.server_page), ('▤  Новости', self.news),
                               ('⚙  Настройки', self.settings), ('♙  Kingdom аккаунт', self.kingdom_account), ('ⓘ  О проекте', self.about)]:
            self.button(menu, name, callback, anchor='w', padx=16, pady=13).pack(fill='x', padx=8, pady=5)
        self.label(menu, 'PROJECT KINGDOM\nРанний прототип', 10, MUTED, bg='#2b271f', justify='center').pack(side='bottom', pady=20)
        self.content = tk.Frame(body, bg=DARK)
        self.content.pack(side='left', fill='both', expand=True)

    def clear(self):
        for child in self.content.winfo_children():
            child.destroy()

    def home(self):
        self.clear()
        # Fixed-height hero; responsive pre-rendered cover crops preserve aspect ratio.
        hero = tk.Canvas(self.content, height=265, bg='#303b30', highlightthickness=0)
        hero.pack(fill='x')
        hero.pack_propagate(False)
        self.hero = hero
        self.hero_images = {}
        for width in (650,):
            try:
                self.hero_images[width] = tk.PhotoImage(file=str(BASE / 'assets' / f'hero_{width}.png'))
            except tk.TclError:
                pass
        def redraw_hero(event):
            if not hero.winfo_exists():
                return
            width = max(1, event.width)
            hero.delete('all')
            if self.hero_images:
                selected = min(self.hero_images, key=lambda w: abs(w - width))
                # Center the cover crop, with no non-uniform stretching.
                hero.create_image(width // 2, 0, image=self.hero_images[selected], anchor='n')
            else:
                hero.create_text(24, 110, text='PROJECT KINGDOM', fill=GOLD, anchor='w', font=('Segoe UI', 30, 'bold'))
        hero.bind('<Configure>', redraw_hero)
        heading = tk.Frame(self.content, bg='#202a20')
        heading.pack(fill='x')
        self.label(heading, 'ПОСТРОЙ СВОЁ КОРОЛЕВСТВО', 19, GOLD, True).pack(anchor='w', padx=24, pady=(12, 2))
        self.label(heading, 'Мир профессий, поселений, торговли и приключений', 11, TEXT).pack(anchor='w', padx=24, pady=(0, 13))

        area = tk.Frame(self.content, bg=DARK)
        area.pack(fill='both', expand=True, padx=20, pady=14)
        self.label(area, 'ОСНОВЫ НАШЕГО МИРА', 14, GOLD, True).pack(anchor='w', pady=(0, 8))
        cards = tk.Frame(area, bg=DARK)
        cards.pack(fill='x')
        for title, desc in [('⚒  РЕМЁСЛА', 'Осваивай профессии\nи создавай предметы'),
                            ('♜  ПОСЕЛЕНИЯ', 'Строй деревни\nи управляй землями'),
                            ('⚔  ДИПЛОМАТИЯ', 'Заключай союзы\nи защищай королевство')]:
            card = tk.Frame(cards, bg=PANEL, highlightbackground='#6d5c36', highlightthickness=1)
            card.pack(side='left', fill='both', expand=True, padx=4)
            self.label(card, title, 12, GOLD, True).pack(anchor='w', padx=12, pady=(12, 5))
            self.label(card, desc, 10, TEXT, justify='left').pack(anchor='w', padx=12, pady=(0, 14))
        footer = tk.Frame(area, bg=DARK)
        footer.pack(side='bottom', fill='x', pady=(15, 2))
        self.label(footer, '● Сервер ещё не запущен   •   Сборка в разработке', 10, MUTED).pack(side='left')
        self.button(footer, '▶  ИГРАТЬ', self.play, bg='#3f852e', padx=30, pady=12).pack(side='right')

    def page(self, heading, subtitle=''):
        self.clear()
        panel = tk.Frame(self.content, bg=DARK)
        panel.pack(fill='both', expand=True, padx=32, pady=26)
        self.label(panel, heading, 22, GOLD, True).pack(anchor='w', pady=(0, 8))
        if subtitle:
            self.label(panel, subtitle, 12, MUTED, wraplength=700, justify='left').pack(anchor='w', pady=(0, 22))
        return panel

    def server_page(self):
        p = self.page('СЕРВЕР PROJECT KINGDOM',
                      'Локальный Forge-сервер на этом компьютере. Порядок запуска и установки есть в папке server_tools рядом с лаунчером.')
        tools = LAUNCHER_HOME.parent / 'server_tools'
        self.label(p, 'Адрес тестового сервера: 127.0.0.1:25565', 14, GOLD, True).pack(anchor='w', pady=8)
        self.label(p, 'Для начала нужен один запуск установки и принятие EULA Minecraft.', 11, MUTED).pack(anchor='w', pady=6)
        if not tools.is_dir():
            self.label(p, 'Папка server_tools отсутствует в этом архиве. Сначала подготовим отдельную серверную сборку.', 11, '#ffb080').pack(anchor='w', pady=10)
        for title, filename in [('ПОДГОТОВИТЬ СЕРВЕР', '01_install_server.bat'),
                                ('КОПИРОВАТЬ СЕРВЕРНЫЕ МОДЫ', '02_sync_server_mods.bat'),
                                ('ЗАПУСТИТЬ СЕРВЕР', '03_start_server.bat')]:
            script = tools / filename
            control = self.button(p, title, lambda f=script: os.startfile(f), padx=14, pady=10)
            if not script.is_file():
                control.configure(state='disabled', cursor='arrow')
            control.pack(anchor='w', pady=6)
        self.label(p, 'НЕ открывай порт 25565 в интернет при online-mode=false.', 11, '#ffb080').pack(anchor='w', pady=14)

    def play(self):
        """One button: prepare Forge + available mods, then start the game."""
        if self.busy:
            messagebox.showinfo('Project Kingdom', 'Загрузка уже выполняется. Прогресс показан на экране.')
            return
        if self.game_running:
            messagebox.showinfo('Project Kingdom', 'Minecraft уже запущен. Переключись в окно игры.')
            return
        if not self.kingdom_session or not self.kingdom_profile:
            self.kingdom_account()
            messagebox.showinfo('Kingdom', 'Сначала войди в аккаунт Kingdom, затем нажми «ИГРАТЬ».')
            return
        character = self.kingdom_profile.get('character')
        if not character:
            self.character_page()
            messagebox.showinfo('Kingdom', 'Для входа сначала создай персонажа.')
            return
        # Identity is copied before starting a worker. The Kingdom auth ticket
        # integration into Forge is a separate future module, not simulated here.
        name = str(character.get('name', ''))
        if not re.fullmatch(r'[A-Za-z0-9_]{3,16}', name):
            messagebox.showerror('Kingdom', 'Имя персонажа не подходит для тестового Minecraft-профиля.')
            return
        cfg = self.config.copy()
        try:
            engine.parse_server_address(cfg.get('server_address', ''))
        except ValueError as exc:
            messagebox.showerror('Адрес сервера', str(exc))
            self.settings()
            return
        if self.login_data:
            minecraft_auth = dict(self.login_data)
            auth_label = 'Microsoft / Minecraft Java Edition'
        else:
            minecraft_auth = {'mode': 'offline', 'name': name}
            auth_label = 'Локальный тестовый режим'
            host, _ = engine.parse_server_address(cfg.get('server_address', ''))
            if host and host.lower() not in ('localhost', '127.0.0.1'):
                self.account()
                messagebox.showinfo('Microsoft', 'Для входа на сервер войдите в Minecraft через Microsoft.')
                return

        self.busy = True
        self.show_play_loading(name, auth_label, cfg.get('server_address', ''))

        def worker():
            try:
                quick_play.prepare(cfg['game_dir'], self.queue_event, profile=cfg.get('performance_profile', 'Средний'))
                self.queue_event('status', 'Проверяем параметры запуска Forge…')
                cmd = engine.get_launch_command(
                    cfg['game_dir'], minecraft_auth, int(cfg['ram_gb']),
                    cfg['resolution'], cfg['fullscreen'],
                    server_address=cfg.get('server_address', ''))
                # Never log command lines: official Minecraft tokens are included.
                self.queue_event('status', 'Запускаем окно Minecraft…')
                process = subprocess.Popen(cmd, cwd=cfg['game_dir'])
                self.queue_event('started', process.pid)
                code = process.wait()
                self.queue_event('stopped', code)
            except Exception as exc:
                self.queue_event('error', f'{type(exc).__name__}: {exc}')
        threading.Thread(target=worker, daemon=True).start()

    def show_play_loading(self, name: str, auth_label: str, server_address: str):
        p = self.page('ЗАГРУЗКА PROJECT KINGDOM',
            'Лаунчер автоматически проверит клиент, установит отсутствующие файлы и запустит Minecraft.')
        self.label(p, 'Персонаж: ' + name, 16, GOLD, True).pack(anchor='w', pady=(4, 7))
        self.label(p, 'Режим: ' + auth_label, 11, MUTED).pack(anchor='w', pady=3)
        self.label(p, 'Подключение: ' + (server_address or 'адрес не задан — откроется главное меню Minecraft'),
                   11, MUTED).pack(anchor='w', pady=(0, 18))
        self.step_detail = self.label(p, '1/4 · Подготовка файлов', 14, GOLD, True)
        self.step_detail.pack(anchor='w', pady=(5, 12))
        self.status_detail = self.label(p, 'Проверяем установленную сборку…', 11, TEXT, wraplength=700,
                                        justify='left')
        self.status_detail.pack(anchor='w', pady=(0, 10))
        self.progressbar = ttk.Progressbar(p, orient='horizontal', mode='determinate', maximum=100, length=600)
        self.progressbar.pack(fill='x', pady=(0, 16))
        self.install_log = tk.Text(p, height=10, bg=PANEL, fg=TEXT, wrap='word', font=('Consolas', 10))
        self.install_log.pack(fill='both', expand=True)
        self.install_log.insert('end', 'Запуск одним нажатием. Проверка и установка выполняются в фоне.\n')
        self.install_log.insert('end', 'Установленные файлы не скачиваются повторно без необходимости.\n')
        self.install_log.insert('end', 'Minecraft Forge запускается автоматически после подготовки.\n')
        self.install_log.config(state='disabled')
        self.label(p, 'Публичный сервер и проверка токена Kingdom ещё не подключены. '
                      'Локальный профиль предназначен только для закрытого тестирования.',
                   10, MUTED, wraplength=700, justify='left').pack(anchor='w', pady=10)

    def queue_event(self, kind, value=None):
        self.events.put((kind, value))

    def poll_events(self):
        try:
            for _ in range(200):
                kind, data = self.events.get_nowait()
                if kind == 'stage':
                    if self.step_detail is not None and self.step_detail.winfo_exists():
                        self.step_detail.config(text=str(data)[:180])
                elif kind == 'status':
                    if self.status_detail is not None and self.status_detail.winfo_exists():
                        self.status_detail.config(text=str(data)[:200])
                    if self.install_log is not None and self.install_log.winfo_exists():
                        self.install_log.config(state='normal')
                        self.install_log.insert('end', str(data)[:500] + '\n')
                        # Keep a bounded log to avoid GUI slowdown during large installs.
                        if int(self.install_log.index('end-1c').split('.')[0]) > 450:
                            self.install_log.delete('1.0', '151.0')
                        self.install_log.see('end')
                        self.install_log.config(state='disabled')
                elif kind == 'progress':
                    if self.progressbar is not None and self.progressbar.winfo_exists():
                        self.progressbar['value'] = int(data)
                elif kind == 'max':
                    if self.progressbar is not None and self.progressbar.winfo_exists():
                        self.progressbar['maximum'] = max(int(data), 1)
                elif kind == 'complete':
                    self.busy = False
                    if self.progressbar is not None and self.progressbar.winfo_exists():
                        self.progressbar['value'] = self.progressbar['maximum']
                    if self.status_detail is not None and self.status_detail.winfo_exists():
                        self.status_detail.config(text=str(data))
                    messagebox.showinfo('Project Kingdom', str(data))
                    if self.content.winfo_exists() and self.install_log is not None and self.install_log.winfo_exists():
                        self.build_info()
                elif kind == 'error':
                    self.busy = False
                    if self.status_detail is not None and self.status_detail.winfo_exists():
                        self.status_detail.config(text='Ошибка: ' + str(data)[:160])
                    messagebox.showerror('Ошибка Project Kingdom', str(data) + '\n\nНажми «ИГРАТЬ» повторно после исправления ошибки. Скачанные файлы сохранятся.')
                elif kind == 'kingdom_authenticated':
                    self.busy = False
                    self.kingdom_session = data['session_token']
                    self.kingdom_profile = data['profile']
                    self.kingdom_account()
                elif kind == 'kingdom_character_created':
                    self.busy = False
                    self.kingdom_profile = data['profile']
                    self.kingdom_account()
                elif kind == 'kingdom_skin_loaded':
                    self.busy = False
                    if (getattr(self,'active_character_studio',None) is not None
                            and self.active_character_studio.winfo_exists()):
                        self.active_character_studio.load_server_skin(data)
                elif kind == 'kingdom_skin_updated':
                    self.busy = False
                    self.kingdom_profile = data['profile']
                    self.kingdom_account()
                    messagebox.showinfo('Kingdom', 'Свой скин успешно сохранён в аккаунте.')
                elif kind == 'kingdom_skin_reset':
                    self.busy = False
                    self.kingdom_profile = data['profile']
                    self.kingdom_account()
                    messagebox.showinfo('Kingdom', 'Стандартный скин восстановлен.')
                elif kind == 'kingdom_appearance_updated':
                    self.busy = False
                    self.kingdom_profile = data['profile']
                    self.kingdom_account()
                    messagebox.showinfo('Kingdom', 'Внешность персонажа сохранена.')
                elif kind == 'kingdom_error':
                    self.busy = False
                    messagebox.showerror('Kingdom аккаунт', str(data))
                elif kind == 'logged_in':
                    self.busy = False
                    self.login_data = data
                    self.pending_auth = None
                    messagebox.showinfo('Microsoft', f'Вход выполнен: {data["name"]}. Токены не сохраняются на диск.')
                    self.play()
                elif kind == 'started':
                    self.busy = False
                    self.game_running = True
                    if self.step_detail is not None and self.step_detail.winfo_exists():
                        self.step_detail.config(text='✓ Minecraft запущен')
                    if self.status_detail is not None and self.status_detail.winfo_exists():
                        self.status_detail.config(text='Игра запущена. Переключись в окно Minecraft.')
                elif kind == 'stopped':
                    if self.step_detail is not None and self.step_detail.winfo_exists():
                        self.step_detail.config(text='Minecraft завершён' if data == 0 else f'Minecraft завершился с ошибкой ({data})')
                    self.game_running = False
                    self.busy = False
                    # The game can exit without closing the launcher.
                    if self.status_detail is not None and self.status_detail.winfo_exists():
                        self.status_detail.config(text=f'Игра завершилась с кодом {data}.')
        except queue.Empty:
            pass
        try:
            self.root.after(100, self.poll_events)
        except tk.TclError:
            pass

    def run_job(self, target):
        if self.busy:
            messagebox.showwarning('Project Kingdom', 'Дождись завершения текущей операции.')
            return
        self.busy = True
        def worker():
            try:
                result = target()
                self.queue_event('complete', result)
            except Exception as exc:
                self.queue_event('error', f'{type(exc).__name__}: {exc}')
        threading.Thread(target=worker, daemon=True).start()

    def install_minecraft(self):
        self.build_info()
        self.run_job(lambda: self._install_vanilla())

    def _install_vanilla(self):
        engine.install_vanilla(self.config['game_dir'], self.queue_event)
        return 'Minecraft 1.20.1 установлен или восстановлен. Теперь можно установить Forge.'

    def install_forge(self):
        self.build_info()
        self.run_job(lambda: self._install_forge())

    def _install_forge(self):
        forge_id = engine.install_forge(self.config['game_dir'], self.queue_event)
        return f'Forge установлен: {forge_id}. Моды пока не загружены.'

    def install_tfc(self):
        self.build_info()
        self.run_job(lambda: self._install_tfc())

    def _install_tfc(self):
        installed=mod_install.install_tfc(self.config['game_dir'], self.queue_event)
        return 'TerraFirmaCraft и обязательные зависимости: '+', '.join(installed)

    def minecolonies_guide(self):
        import webbrowser
        p=self.page('MINECOLONIES — УСТАНОВКА',
          'Скачай JAR для Minecraft 1.20.1 и Forge из официальных страниц авторов. '
          'Сохраняй файлы в папку mods, не распаковывая. Не выбирай NeoForge и Fabric.')
        found=mod_install.minecolonies_check(self.config['game_dir'])
        for name,url in mod_install.URLS.items():
            row=tk.Frame(p,bg=PANEL);row.pack(fill='x',pady=4)
            self.label(row, name+(' — обнаружен' if found[name] else ' — не найден'),11,
                       '#98d38b' if found[name] else MUTED).pack(side='left',padx=10,pady=8)
            self.button(row,'Открыть страницу',lambda u=url:webbrowser.open(u),padx=12,pady=6).pack(side='right',padx=8)
        self.button(p,'ОТКРЫТЬ ПАПКУ MODS',self.open_mods,padx=12,pady=8).pack(anchor='w',pady=8)
        self.button(p,'ПРОВЕРИТЬ ФАЙЛЫ',self.minecolonies_guide,bg='#3f852e',padx=12,pady=8).pack(anchor='w')
        self.label(p,'Наличие JAR не гарантирует совместимость: после установки проверим запуск Forge.',10,MUTED).pack(anchor='w',pady=8)

    def open_mods(self):
        folder=engine.create_game_dirs(self.config['game_dir'])/'mods'
        os.startfile(folder)

    def launch_game(self):
        # Legacy API for older menu callers: always use the one-click path.
        self.play()

    def local_profile(self):
        p = self.page('ТЕСТОВЫЙ ПРОФИЛЬ', 'Локальный профиль для закрытых тестов. Не подтверждает право использования Minecraft.')
        self.label(p, 'Никнейм персонажа', 12, TEXT, True).pack(anchor='w', pady=(0, 8))
        nickname = tk.StringVar(value=self.config.get('nickname', 'Traveler'))
        tk.Entry(p, textvariable=nickname, width=30, font=('Segoe UI', 13)).pack(anchor='w')
        self.label(p, 'Допустимо 3–16 символов: латинские буквы, цифры, подчёркивание.', 10, MUTED).pack(anchor='w', pady=8)
        def save_profile():
            name = nickname.get().strip()
            if not re.fullmatch(r'[A-Za-z0-9_]{3,16}', name):
                messagebox.showerror('Неверный никнейм', 'Используй 3–16 латинских букв, цифр или _.')
                return
            self.config['nickname'] = name
            self.save_config()
            messagebox.showinfo('Профиль сохранён', f'Локальный профиль {name} сохранён.\n\nПерейди в раздел «Играть». Запуск возможен только с установленными файлами клиента.')
        self.button(p, 'СОХРАНИТЬ ПРОФИЛЬ', save_profile, bg='#3f852e', padx=20, pady=10).pack(anchor='w', pady=12)
        self.button(p, 'ПРОВЕРИТЬ КОМПЬЮТЕР', self.diagnostics, padx=20, pady=10).pack(anchor='w')

    def save_config(self):
        CONFIG.parent.mkdir(parents=True, exist_ok=True)
        CONFIG.write_text(json.dumps(self.config, ensure_ascii=False, indent=2), encoding='utf-8')

    def diagnostics(self):
        p = self.page('ПРОВЕРКА КОМПЬЮТЕРА', 'Проверяем Java 17 и создаём отдельную папку проекта. Системные настройки не изменяются.')
        output = tk.Text(p, height=13, bg=PANEL, fg=TEXT, font=('Consolas', 11), wrap='word')
        output.pack(fill='both', expand=True, pady=(0, 12))
        output.insert('end', 'Проверка запущена...\n')
        output.config(state='disabled')
        def worker():
            lines=[]
            java=shutil.which('java')
            if java:
                try:
                    result=subprocess.run([java, '-version'], capture_output=True, text=True, timeout=10, creationflags=getattr(subprocess,'CREATE_NO_WINDOW',0))
                    version=(result.stderr or result.stdout).strip().splitlines()[0]
                    lines.append('Java: ' + version)
                    lines.append('Java 17: ' + ('найдена' if re.search(r'version [\"]17[.\"]|openjdk 17',version) else 'не обнаружена (установи JDK 17)'))
                except (OSError, subprocess.TimeoutExpired, IndexError) as exc:
                    lines.append('Java: ошибка проверки: ' + str(exc))
            else:
                lines.append('Java: не найдена в PATH. Требуется JDK 17 для Forge 1.20.1.')
            try:
                game=Path(self.config['game_dir']).expanduser()
                for sub in ('mods','config','logs','resourcepacks','saves'):
                    (game/sub).mkdir(parents=True,exist_ok=True)
                lines.append('Папка проекта: ' + str(game))
                lines.append('Подкаталоги mods, config, logs, resourcepacks, saves: готовы')
            except OSError as exc:
                lines.append('Ошибка создания папок: ' + str(exc))
            state=engine.get_install_status(self.config['game_dir'])
            lines.append('Minecraft 1.20.1: ' + ('файлы обнаружены' if state['vanilla'] else 'не установлен'))
            lines.append('Forge: ' + (state['forge'] or 'не установлен'))
            lines.append('Модов в папке: ' + str(state['mods']))
            def show():
                if not output.winfo_exists(): return
                output.config(state='normal')
                output.delete('1.0','end')
                output.insert('end','\n'.join(lines))
                output.config(state='disabled')
            self.root.after(0,show)
        threading.Thread(target=worker,daemon=True).start()


    def _root_check(self):
        if not Path('D:/').exists():
            messagebox.showerror('Диск D:', 'Диск D: не найден. Подключи его и попробуй снова.')
            return False
        return True

    def migrate_to_d(self):
        if not self._root_check(): return
        source = self.config['game_dir']
        dest = str(local_repository.ROOT / 'game')
        if Path(source).resolve() == Path(dest).resolve():
            messagebox.showinfo('Project Kingdom', 'Игровая папка уже настроена на диск D:.')
            return
        if not messagebox.askyesno('Безопасный перенос',
                'Скопировать Minecraft, Forge и моды на диск D:?\n'
                'Исходные файлы на C: останутся нетронутыми.\n'
                'Перенос может занять несколько минут.'):
            return
        def job():
            copied, skipped = local_repository.migrate_game(source,notify=self.queue_event)
            # Change active directory only after the copy finishes successfully.
            self.config['game_dir'] = dest
            self.save_config()
            return f'Перенос завершён: {copied} скопировано, {skipped} уже существовало. Исходные файлы сохранены.'
        self.run_job(job)

    def import_mods(self):
        if not self._root_check(): return
        def job():
            names=local_repository.import_existing_mods(self.config['game_dir'],notify=self.queue_event)
            return f'Хранилище обновлено: {len(names)} новых модов. Манифест записан.'
        self.run_job(job)

    def update_local_pack(self):
        if not self._root_check(): return
        def job():
            added=local_repository.install_pack(notify=self.queue_event)
            return f'Локальная сборка установлена: {len(added)} файлов обновлено.'
        self.run_job(job)

    def open_repository(self):
        if not self._root_check(): return
        root=local_repository.prepare()
        os.startfile(str(root / 'repository' / 'mods'))

    def build_info(self):
        p = self.page('УСТАНОВКА ИГРОВОЙ СБОРКИ',
                      'Загрузка из официальных источников по твоему нажатию. Нужен интернет. '
                      'Установка Forge может занять несколько минут и потребовать много места на диске.')
        state = engine.get_install_status(self.config['game_dir'])
        for title, value in [
            ('Minecraft Java 1.20.1', 'файлы обнаружены' if state['vanilla'] else 'не установлен'),
            ('Forge 47.4.10', state['forge'] or 'не установлен'),
            ('Моды', f'JAR-файлов: {state["mods"]}'),
        ]:
            row = tk.Frame(p, bg=PANEL)
            row.pack(fill='x', pady=4, ipady=7)
            self.label(row, title, 11, TEXT, True).pack(side='left', padx=12)
            self.label(row, value, 10, MUTED).pack(side='right', padx=12)
        actions = tk.Frame(p, bg=DARK)
        actions.pack(anchor='w', pady=(15, 8))
        def repair():
            self.run_job(lambda: quick_play.prepare(self.config['game_dir'], self.queue_event,
                         profile=self.config.get('performance_profile', 'Средний'), repair=True))
        self.button(p, 'УСТАНОВИТЬ / ВОССТАНОВИТЬ СБОРКУ', repair, bg='#3f852e', padx=8, pady=7).pack(anchor='w')
        self.status_detail = self.label(p, 'Ожидание команды. Файлы не будут скачиваться без твоего согласия.', 10, MUTED)
        self.status_detail.pack(anchor='w', pady=(10, 6))
        self.progressbar = ttk.Progressbar(p, orient='horizontal', length=620, mode='determinate', maximum=100)
        self.progressbar.pack(fill='x', pady=(0, 8))
        self.install_log = tk.Text(p, height=7, bg=PANEL, fg=TEXT, wrap='word', font=('Consolas', 10))
        self.install_log.pack(fill='both', expand=True)
        self.install_log.insert('end', f'Игровая папка: {state["game_dir"]}\n')
        self.install_log.insert('end', 'При сетевых обрывах файлы докачиваются. Повторный запуск сохраняет уже загруженное.\n')
        self.install_log.config(state='disabled')

    def news(self):
        p = self.page('НОВОСТИ ПРОЕКТА', 'Локальные записи разработки — не сообщения действующего сервера.')
        for title, desc in [('09.10.2026  •  Launcher 0.5.0', 'Установка Minecraft и Forge, прогресс, вход Microsoft и запуск игры.'),
                            ('09.10.2026  •  Launcher 0.3.0', 'Тестовый профиль, проверка Java и подготовка папок.'),
                            ('09.10.2026  •  Launcher 0.1.0', 'Первый прототип успешно запущен на Windows 11.')]:
            card = tk.Frame(p, bg=PANEL)
            card.pack(fill='x', pady=6)
            self.label(card, title, 13, GOLD, True).pack(anchor='w', padx=15, pady=(12, 4))
            self.label(card, desc, 11).pack(anchor='w', padx=15, pady=(0, 12))

    def settings(self):
        p = self.page('НАСТРОЙКИ', 'Выделение памяти и разрешение применяются к игре при настоящем запуске.')
        self.label(p, 'Память для Minecraft (ГБ)', 12, TEXT, True).pack(anchor='w')
        ram = tk.IntVar(value=int(self.config.get('ram_gb', 4)))
        performance = tk.StringVar(value=self.config.get('performance_profile', 'Средний'))
        preset = ttk.Combobox(p, textvariable=performance, values=list(quick_play.profiles.PROFILES), state='readonly')
        preset.pack(anchor='w')
        preset.bind('<<ComboboxSelected>>', lambda event: ram.set(quick_play.profiles.PROFILES[performance.get()][0]))
        self.label(p, 'Java 17 · путь к java.exe или java, пустое поле — автопоиск', 10, MUTED).pack(anchor='w')
        java_path = tk.StringVar(value=self.config.get('java_path', ''))
        tk.Entry(p, textvariable=java_path, width=54).pack(anchor='w')
        tk.Scale(p, from_=2, to=8, orient='horizontal', variable=ram, bg=DARK, fg=TEXT,
                 troughcolor='#45613b', highlightthickness=0, length=300).pack(anchor='w')
        self.label(p, 'Адрес API аккаунтов Kingdom', 12, TEXT, True).pack(anchor='w', pady=(18, 6))
        auth_url = tk.StringVar(value=self.config.get('auth_url', 'http://127.0.0.1:8766'))
        tk.Entry(p, textvariable=auth_url, width=48, font=('Consolas', 11)).pack(anchor='w')
        self.label(p, 'На локальном тесте: http://127.0.0.1:8766. В интернете требуется HTTPS.', 10, MUTED).pack(anchor='w', pady=(4, 7))
        self.label(p, 'Адрес игрового сервера (необязательно)', 12, TEXT, True).pack(anchor='w', pady=(14, 6))
        server_address = tk.StringVar(value=self.config.get('server_address', ''))
        tk.Entry(p, textvariable=server_address, width=42, font=('Consolas', 11)).pack(anchor='w')
        self.label(p, 'Пример: 127.0.0.1:25565. Если поле пустое, откроется меню Minecraft.',
                   10, MUTED).pack(anchor='w', pady=(4, 7))
        self.label(p, 'Разрешение экрана', 12, TEXT, True).pack(anchor='w', pady=(18, 6))
        resolution = tk.StringVar(value=self.config.get('resolution', '1280x720'))
        ttk.Combobox(p, textvariable=resolution, values=['1280x720', '1366x768', '1600x900', '1920x1080'],
                     state='readonly', width=18).pack(anchor='w')
        full = tk.BooleanVar(value=bool(self.config.get('fullscreen', False)))
        tk.Checkbutton(p, text='Полноэкранный режим', variable=full, bg=DARK, fg=TEXT,
                       selectcolor='#303b2d', activebackground=DARK, activeforeground=TEXT).pack(anchor='w', pady=18)
        def save():
            try:
                KingdomAuthClient(auth_url.get().strip())
            except ValueError as exc:
                messagebox.showerror('Адрес API', str(exc))
                return
            try:
                engine.parse_server_address(server_address.get())
            except ValueError as exc:
                messagebox.showerror('Адрес игрового сервера', str(exc))
                return
            engine.selected_java = java_path.get().strip()
            self.config.update(java_path=engine.selected_java, performance_profile=performance.get(), ram_gb=ram.get(), resolution=resolution.get(), fullscreen=full.get(),
                               auth_url=auth_url.get().strip(), server_address=server_address.get().strip())
            self.save_config()
            messagebox.showinfo('Project Kingdom', 'Настройки сохранены.')
        self.button(p, 'СОХРАНИТЬ', save, bg='#3f852e', padx=22, pady=10).pack(anchor='w')

    def kingdom_job(self, method, *args):
        if self.busy:
            messagebox.showwarning('Kingdom', 'Сейчас выполняется другая операция.')
            return
        self.busy = True
        url = self.config['auth_url']
        def worker():
            try:
                client = KingdomAuthClient(url)
                if method == 'register':
                    result = client.register(*args)
                    self.queue_event('kingdom_authenticated', result)
                elif method == 'login':
                    result = client.login(*args)
                    self.queue_event('kingdom_authenticated', result)
                elif method == 'character':
                    result = client.create_character(*args)
                    self.queue_event('kingdom_character_created', result)
                elif method == 'load_skin':
                    self.queue_event('kingdom_skin_loaded', client.get_skin(*args))
                    return
                elif method == 'skin':
                    result = client.update_skin(*args)
                    self.queue_event('kingdom_skin_updated', result)
                    return
                elif method == 'skin_reset':
                    result = client.reset_skin(*args)
                    self.queue_event('kingdom_skin_reset', result)
                    return
                elif method == 'appearance':
                    result = client.update_appearance(*args)
                    self.queue_event('kingdom_appearance_updated', result)
            except Exception as exc:
                # Never include passwords, bearer tokens or URLs with query strings in errors.
                self.queue_event('kingdom_error', str(exc) if isinstance(exc, (KingdomAuthError, ValueError))
                                 else 'Ошибка сервиса аккаунтов. Проверь локальный сервер и его журнал.')
        threading.Thread(target=worker, daemon=True).start()

    def kingdom_account(self):
        p = self.page('АККАУНТ PROJECT KINGDOM',
            'Локальная тестовая регистрация Kingdom. При запуске через ярлык сервис запускается автоматически. '
            'Пока НЕ подключён к авторизации Forge и не предназначен для публичного доступа.')
        dev_script = LAUNCHER_HOME / 'START_AUTH_LOCAL.bat'
        if dev_script.is_file():
            self.button(p, '▶  ЗАПУСТИТЬ ЛОКАЛЬНЫЙ СЕРВИС АККАУНТОВ',
                        lambda: os.startfile(dev_script), padx=12, pady=8).pack(anchor='w', pady=(0, 12))
        if self.kingdom_session and self.kingdom_profile:
            profile = self.kingdom_profile
            self.label(p, 'Аккаунт: ' + profile['username'], 15, GOLD, True).pack(anchor='w', pady=6)
            self.label(p, 'AccountId: ' + profile['account_id'], 10, MUTED).pack(anchor='w', pady=4)
            character = profile.get('character')
            if character:
                self.label(p, 'Персонаж: ' + character['name'], 14, TEXT, True).pack(anchor='w', pady=8)
                self.label(p, 'Один аккаунт — один персонаж — одна династия.', 11, MUTED).pack(anchor='w')
                self.button(p, '✦  ОТКРЫТЬ 3D-РЕДАКТОР ВНЕШНОСТИ', self.character_page,
                            bg='#3f852e', padx=16, pady=10).pack(anchor='w', pady=8)
                self.label(p, 'Имя и династия неизменны. Настройки внешности сохраняются в профиле Kingdom.',
                           10, MUTED).pack(anchor='w', pady=3)
                self.button(p, '▶  ИГРАТЬ', self.play, bg='#3f852e', padx=22, pady=12).pack(anchor='w', pady=(16, 6))
            else:
                self.label(p, 'Создай внешность и выбери имя своего единственного персонажа.',
                           12, TEXT).pack(anchor='w', pady=(14, 8))
                self.button(p, '✦  СОЗДАТЬ ПЕРСОНАЖА В 3D', self.character_page,
                            bg='#3f852e', padx=17, pady=12).pack(anchor='w')
            def logout():
                self.kingdom_session = None
                self.kingdom_profile = None
                self.kingdom_account()
            self.button(p, 'ВЫЙТИ ИЗ KINGDOM', logout, padx=14, pady=8).pack(anchor='w', pady=18)
            return
        self.label(p, 'Имя аккаунта', 12, TEXT, True).pack(anchor='w', pady=(0, 5))
        username = tk.StringVar()
        tk.Entry(p, textvariable=username, width=32, font=('Segoe UI', 13)).pack(anchor='w', pady=(0, 10))
        self.label(p, 'Пароль', 12, TEXT, True).pack(anchor='w', pady=(0, 5))
        password = tk.StringVar()
        tk.Entry(p, textvariable=password, show='●', width=32, font=('Segoe UI', 13)).pack(anchor='w', pady=(0, 10))
        self.label(p, 'Имя: 3–24 символа (A–Z, цифры, _). Пароль: не меньше 10 символов.', 10, MUTED).pack(anchor='w', pady=(0, 14))
        def submit(method):
            u, pw = username.get().strip(), password.get()
            password.set('')
            if not re.fullmatch(r'[A-Za-z0-9_]{3,24}', u) or not 10 <= len(pw) <= 128:
                messagebox.showwarning('Kingdom', 'Проверь имя аккаунта и длину пароля (10–128).')
                return
            self.kingdom_job(method, u, pw)
        row = tk.Frame(p, bg=DARK)
        row.pack(anchor='w', pady=2)
        self.button(row, 'ЗАРЕГИСТРИРОВАТЬСЯ', lambda: submit('register'), bg='#3f852e', padx=14, pady=10).pack(side='left', padx=(0, 9))
        self.button(row, 'ВОЙТИ', lambda: submit('login'), padx=20, pady=10).pack(side='left')
        self.label(p, 'Пароли и сессии не сохраняются в настройках лаунчера.', 10, MUTED).pack(anchor='w', pady=14)

    def character_page(self):
        if not self.kingdom_session or not self.kingdom_profile:
            self.kingdom_account()
            return
        character = self.kingdom_profile.get('character')
        p = self.page('СОЗДАНИЕ ПЕРСОНАЖА' if character is None else 'ВНЕШНОСТЬ ПЕРСОНАЖА',
                      'Выбери облик жителя Kingdom. Поверни 3D-персонажа мышью. '
                      'Имя, CharacterId и DynastyId закрепляются за аккаунтом при первом создании.')
        def persist(appearance, custom_png, mode):
            if mode == 'skin':
                self.kingdom_job('skin',self.kingdom_session,appearance,custom_png)
            elif mode == 'skin_reset':
                self.kingdom_job('skin_reset',self.kingdom_session,appearance)
            else:
                self.kingdom_job('appearance',self.kingdom_session,appearance)
        studio = CharacterStudio(p, character=character,
            on_create=lambda name,appearance,custom_png:self.kingdom_job('character',self.kingdom_session,name,appearance,custom_png),
            on_save=persist,
            on_back=self.kingdom_account)
        studio.pack(fill='both',expand=True)
        self.active_character_studio=studio
        if character and character.get('skin'):
            self.kingdom_job('load_skin',self.kingdom_session)

    def account(self):
        p = self.page('АККАУНТ MINECRAFT',
                      'Официальная авторизация через Microsoft. Нужен Minecraft Java Edition и Azure Application '
                      'с разрешением Minecraft API. Логин и пароли вводятся только на сайте Microsoft.')
        self.label(p, 'Microsoft Client ID (Application ID)', 12, TEXT, True).pack(anchor='w')
        client_id = tk.StringVar(value=self.config.get('ms_client_id', ''))
        tk.Entry(p, textvariable=client_id, width=62, font=('Consolas', 11)).pack(anchor='w', pady=(5, 12))
        self.label(p, 'Redirect URI (точно как зарегистрировано в Azure)', 12, TEXT, True).pack(anchor='w')
        redirect = tk.StringVar(value=self.config.get('ms_redirect_uri', 'http://localhost:8765'))
        tk.Entry(p, textvariable=redirect, width=62, font=('Consolas', 11)).pack(anchor='w', pady=(5, 12))
        self.label(p, 'Client ID не является паролем. Токены входа храним только в памяти приложения.', 10, MUTED).pack(anchor='w', pady=(0, 8))
        def save_ms_settings():
            cid = client_id.get().strip()
            uri = redirect.get().strip()
            if cid and not re.fullmatch(r'[a-zA-Z0-9-]{10,100}', cid):
                messagebox.showerror('Microsoft', 'Неверный формат Client ID.')
                return False
            if not uri.startswith(('http://localhost:', 'http://127.0.0.1:', 'https://')):
                messagebox.showerror('Microsoft', 'Укажи корректный HTTPS или локальный Redirect URI.')
                return False
            self.config.update(ms_client_id=cid, ms_redirect_uri=uri)
            self.save_config()
            return True
        def start_login():
            if not save_ms_settings():
                return
            if not self.config['ms_client_id']:
                messagebox.showwarning('Microsoft', 'Нужно указать Client ID приложения Azure, допущенного к Minecraft API.')
                return
            try:
                lib = engine.get_library()
                login_url, state, verifier = lib.microsoft_account.get_secure_login_data(
                    self.config['ms_client_id'], self.config['ms_redirect_uri'])
            except Exception as exc:
                messagebox.showerror('Microsoft', str(exc))
                return
            self.pending_auth = (state, verifier)
            win = tk.Toplevel(self.root)
            win.title('Microsoft — завершение входа')
            win.geometry('670x260')
            win.configure(bg=DARK)
            self.label(win, 'Войди в Microsoft в браузере.', 14, GOLD, True).pack(anchor='w', padx=18, pady=(14, 6))
            self.label(win, 'После перенаправления вставь сюда ПОЛНЫЙ URL из адресной строки.\n'
                            'Этот адрес может содержать временный код доступа — никому его не отправляй.',
                       10, MUTED, justify='left').pack(anchor='w', padx=18)
            url_var = tk.StringVar()
            tk.Entry(win, textvariable=url_var, width=82, font=('Consolas', 10)).pack(anchor='w', padx=18, pady=14)
            def finish_login():
                url = url_var.get().strip()
                if not url:
                    messagebox.showwarning('Microsoft', 'Вставь URL страницы после входа.')
                    return
                from urllib.parse import urlsplit
                expected = urlsplit(self.config['ms_redirect_uri'])
                actual = urlsplit(url)
                if (expected.scheme, expected.netloc, expected.path) != (actual.scheme, actual.netloc, actual.path):
                    messagebox.showerror('Microsoft', 'Адрес перенаправления не совпадает с указанным Redirect URI.')
                    return
                try:
                    auth_code = lib.microsoft_account.parse_auth_code_url(url, state)
                    if not auth_code:
                        raise ValueError('Код авторизации отсутствует.')
                except (AssertionError, KeyError, ValueError) as exc:
                    messagebox.showerror('Microsoft', 'Ошибка проверки кода/state: ' + str(exc))
                    return
                if self.busy:
                    messagebox.showwarning('Microsoft', 'Другая операция ещё выполняется.')
                    return
                win.destroy()
                self.busy = True
                def worker():
                    try:
                        data = lib.microsoft_account.complete_login(self.config['ms_client_id'], None,
                                            self.config['ms_redirect_uri'], auth_code, verifier)
                        self.queue_event('logged_in', data)
                    except Exception as exc:
                        self.queue_event('error', f'{type(exc).__name__}: {exc}')
                threading.Thread(target=worker, daemon=True).start()
            self.button(win, 'ЗАВЕРШИТЬ ВХОД', finish_login, bg='#3f852e', padx=15, pady=8).pack(anchor='w', padx=18)
            webbrowser.open(login_url)
        self.button(p, 'СОХРАНИТЬ НАСТРОЙКИ', save_ms_settings, padx=15, pady=9).pack(anchor='w', pady=5)
        self.button(p, 'ВОЙТИ ЧЕРЕЗ MICROSOFT', start_login, bg='#3f852e', padx=15, pady=9).pack(anchor='w', pady=5)
        if self.login_data:
            self.label(p, 'Авторизован: ' + self.login_data['name'], 12, GOLD, True).pack(anchor='w', pady=12)
            self.button(p, 'ВЫЙТИ ИЗ АККАУНТА', self.sign_out, padx=12, pady=8).pack(anchor='w')

    def sign_out(self):
        self.login_data = None
        self.pending_auth = None
        self.account()

    def about(self):
        p = self.page('О PROJECT KINGDOM', 'Minecraft-сервер с экономикой, профессиями, NPC, государствами и средневековой жизнью.')
        self.label(p, 'Версия лаунчера: ' + VERSION + '\n'
                       'Minecraft: 1.20.1\nForge: 47.4.10\n'
                       'Установка игры: через minecraft-launcher-lib\n'
                       'Обновления сборки: AutoModpack\n'
                       'Локальный никнейм: тестовый режим без Microsoft' ,
                   12, justify='left').pack(anchor='w')


if __name__ == '__main__':
    app = tk.Tk()
    Launcher(app)
    app.mainloop()
