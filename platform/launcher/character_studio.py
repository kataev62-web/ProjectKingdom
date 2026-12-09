"""Launcher character creator with a native, mouse-rotatable voxel 3D preview."""
from __future__ import annotations

import re
import tkinter as tk
from tkinter import ttk, messagebox, filedialog
from character_appearance import OPTIONS, DEFAULT, validate_appearance, CharacterPreview, save_skin
from skin_codec import validate_skin_bytes, SkinValidationError

BG = '#151a16'
PANEL = '#20251e'
GOLD = '#f1c657'
TEXT = '#f6ead1'
MUTED = '#b6b6a3'


class CharacterStudio(tk.Frame):
    def __init__(self, master, *, character=None, on_create=None, on_save=None, on_back=None):
        super().__init__(master, bg=BG)
        self.character = character
        self.on_create = on_create
        self.on_save = on_save
        self.on_back = on_back
        self.skin_bytes = None
        self.skin_dirty = False
        self.skin_reset = False
        self.has_server_skin = bool(character and character.get('skin'))
        appearance = character.get('appearance') if character else None
        try:
            appearance = validate_appearance(appearance)
        except ValueError:
            appearance = dict(DEFAULT)
        self.selection = {key:tk.StringVar(value=val) for key,val in appearance.items()}
        self.name = tk.StringVar(value=character['name'] if character else '')
        left = tk.Frame(self,bg=PANEL)
        left.pack(side='left',fill='both',expand=True,padx=(0,14))
        self.canvas = tk.Canvas(left,bg='#253029',highlightthickness=0,height=440,width=390)
        self.canvas.pack(fill='both',expand=True,padx=9,pady=(9,0))
        self.preview = CharacterPreview(self.canvas,appearance)
        nav = tk.Frame(left,bg=PANEL)
        nav.pack(fill='x',padx=9,pady=8)
        for title, delta in [('↶ 45°',-.7854),('Спереди',None),('45° ↷',.7854),('Сзади',3.14159)]:
            def turn(delta=delta):
                if delta is None:
                    self.preview.yaw = 0
                    self.preview.draw()
                elif delta == 3.14159:
                    self.preview.yaw = 3.14159
                    self.preview.draw()
                else:self.preview.turn(delta)
            tk.Button(nav,text=title,command=turn,bg='#353c2d',fg=TEXT,relief='flat',font=('Segoe UI',10),bd=0,padx=9,pady=9).pack(side='left',padx=2,expand=True,fill='x')
        # Scrollable settings panel: creation and upload controls stay reachable on 768px displays.
        right_shell = tk.Frame(self,bg=BG,width=303)
        right_shell.pack(side='right',fill='y')
        right_canvas = tk.Canvas(right_shell,bg=BG,highlightthickness=0,width=288)
        right_scrollbar = ttk.Scrollbar(right_shell,orient='vertical',command=right_canvas.yview)
        right_scrollbar.pack(side='right',fill='y')
        right_canvas.pack(side='left',fill='both',expand=True)
        right_canvas.configure(yscrollcommand=right_scrollbar.set)
        right = tk.Frame(right_canvas,bg=BG)
        frame_window = right_canvas.create_window((0,0),window=right,anchor='nw')
        right.bind('<Configure>',lambda _e:right_canvas.configure(scrollregion=right_canvas.bbox('all')))
        right_canvas.bind('<Configure>',lambda e:right_canvas.itemconfigure(frame_window,width=e.width))
        self.settings_scroller = right_canvas
        self._text(right,'ИМЯ ПЕРСОНАЖА',12,GOLD,True).pack(anchor='w',pady=(0,5))
        namebox = tk.Entry(right,textvariable=self.name,font=('Segoe UI',12),width=25,bg='#f5efdf',fg='#24251b')
        namebox.pack(anchor='w',fill='x',ipady=5,pady=(0,5))
        if character:
            namebox.configure(state='disabled')
        self._text(right,'3–16 латинских букв, цифр или _',9,MUTED).pack(anchor='w',pady=(0,9))
        for key,label in [('body_type','Телосложение'),('skin_tone','Цвет кожи'),('hair_style','Причёска'),
                          ('hair_color','Цвет волос'),('eye_color','Цвет глаз'),('outfit','Начальная одежда')]:
            self._text(right,label,10,TEXT,True).pack(anchor='w',pady=(6,2))
            choices=OPTIONS[key]
            display_to_key={title:token for token,title in choices.items()}
            shown=tk.StringVar(value=choices[self.selection[key].get()])
            widget=ttk.Combobox(right,textvariable=shown,values=list(choices.values()),state='readonly',width=24,font=('Segoe UI',11))
            widget.pack(fill='x',ipady=2)
            widget.bind('<<ComboboxSelected>>',lambda _e, k=key, v=shown, m=display_to_key:self._changed(k,m[v.get()]))
        self._text(right,'Внешность влияет только на внешний вид,\nне на профессию и способности.',9,MUTED,wraplength=290,justify='left').pack(anchor='w',pady=(10,6))
        self.skin_status = tk.StringVar(value='Загрузка сохранённого скина…' if self.has_server_skin else 'Стандартный скин Kingdom')
        self._text(right,'СВОЙ СКИН MINECRAFT',10,GOLD,True).pack(anchor='w',pady=(7,3))
        self._text(right,'PNG 64×64 или 64×32, до 256 КБ',9,MUTED).pack(anchor='w',pady=(0,2))
        self._text(right,'При своём скине настройки цвета применяются только к стандартному образу.',
                   9,MUTED,wraplength=290,justify='left').pack(anchor='w',pady=(0,6))
        tk.Label(right,textvariable=self.skin_status,bg=BG,fg=TEXT,
                 font=('Segoe UI',9),wraplength=290,justify='left').pack(anchor='w',pady=(0,5))
        def btn(text,action,primary=False):
            return tk.Button(right,text=text,command=action,bg='#397d39' if primary else '#3e382b',fg=TEXT,
                     activebackground='#518844',activeforeground='white',relief='flat',font=('Segoe UI',11,'bold'),
                     pady=10,padx=8,cursor='hand2')
        btn('📂  ЗАГРУЗИТЬ СВОЙ СКИН PNG',self.import_skin).pack(fill='x',pady=(2,4))
        btn('↺  ВЕРНУТЬ СТАНДАРТНЫЙ СКИН',self.reset_custom_skin).pack(fill='x',pady=(0,7))
        if not character:
            btn('СОЗДАТЬ ПЕРСОНАЖА',self.create,True).pack(fill='x',pady=(3,6))
            self._text(right,'Аккаунт получит одного персонажа и одну династию.\nПовторное создание запрещено.',9,MUTED,justify='left',wraplength=290).pack(anchor='w')
        else:
            btn('СОХРАНИТЬ ВНЕШНОСТЬ',self.save,True).pack(fill='x',pady=(3,6))
            btn('ЭКСПОРТ СКИНА PNG',self.export).pack(fill='x',pady=4)
        btn('← К аккаунту',self.on_back or (lambda:None)).pack(fill='x',pady=(8,0))

    def _text(self,parent,text,size,color,bold=False,**kw):
        return tk.Label(parent,text=text,bg=parent.cget('bg'),fg=color,font=('Segoe UI',size,'bold' if bold else 'normal'),**kw)

    def _changed(self,key,value):
        self.selection[key].set(value)
        self.preview.update(self.appearance())

    def appearance(self):
        return validate_appearance({key:var.get() for key,var in self.selection.items()})

    def create(self):
        name=self.name.get().strip()
        if not re.fullmatch(r'[A-Za-z0-9_]{3,16}',name):
            messagebox.showwarning('Персонаж','Имя должно содержать 3–16 латинских букв, цифр или _.')
            return
        if not messagebox.askyesno('Создание персонажа',f'Создать персонажа «{name}»?\n\n'
                                    'Имя и династия закрепятся за аккаунтом. Создать второго персонажа нельзя.'):
            return
        if self.on_create:self.on_create(name,self.appearance(),self.skin_bytes)

    def save(self):
        if self.on_save:
            action = ('skin_reset' if self.skin_reset else
                      'skin' if self.skin_dirty and self.skin_bytes is not None else 'appearance')
            self.on_save(self.appearance(), self.skin_bytes, action)

    def load_server_skin(self, raw: bytes):
        if self.skin_dirty or self.skin_reset:
            return  # Do not overwrite an import made while the fetch was running.
        asset = validate_skin_bytes(raw)
        self.skin_bytes = asset.png
        self.preview.set_skin(asset.png)
        self.skin_status.set('Сохранённый скин · %s×%s' % (asset.width,asset.height))

    def import_skin(self):
        path = filedialog.askopenfilename(title='Загрузить скин Minecraft',
                                          filetypes=[('PNG Minecraft','*.png')])
        if not path:
            return
        try:
            # Explicit bound before decoding any image.
            from pathlib import Path
            source=Path(path)
            if source.stat().st_size > 256*1024:
                raise SkinValidationError('Скин больше 256 КБ.')
            asset=validate_skin_bytes(source.read_bytes())
        except (OSError, SkinValidationError) as exc:
            messagebox.showerror('Загрузка скина',str(exc))
            return
        self.skin_bytes=asset.png
        self.skin_dirty=True
        self.skin_reset=False
        self.preview.set_skin(asset.png)
        self.skin_status.set(f'Выбран: {source.name} · {asset.width}×{asset.height} · не сохранён')

    def reset_custom_skin(self):
        self.skin_bytes=None
        self.skin_dirty=False
        self.skin_reset=self.has_server_skin
        self.preview.set_skin(None)
        self.skin_status.set('Стандартный скин · нажми «Сохранить внешность»')

    def export(self):
        path=filedialog.asksaveasfilename(title='Сохранить скин Minecraft',defaultextension='.png',
                                          filetypes=[('Minecraft PNG','*.png')],initialfile=self.name.get()+'_skin.png')
        if path:
            try:
                if self.skin_bytes is not None:
                    from pathlib import Path
                    Path(path).write_bytes(self.skin_bytes)
                else:
                    save_skin(self.appearance(),path)
            except OSError as ex:
                messagebox.showerror('Экспорт скина',str(ex))
            else:
                messagebox.showinfo('Экспорт скина','PNG 64×64 сохранён. Для появления скина в игре нужна отдельная настройка Minecraft/сервера.')
