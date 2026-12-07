"""Local-only pack repository; no network or arbitrary remote URLs."""
import hashlib
import json
import os
from pathlib import Path
import shutil

def select_install_root():
    """Preserve an existing D: world; never assume a new machine has D:."""
    old_root = Path('D:/ProjectKingdom')
    if (old_root / 'game' / 'versions').is_dir() or (old_root / 'repository' / 'manifest.json').is_file():
        return old_root
    return Path(os.environ.get('LOCALAPPDATA') or (Path.home() / 'AppData' / 'Local')) / 'ProjectKingdom'

ROOT = select_install_root()
ALLOWED = ('mods', 'config')

def digest(path):
    h = hashlib.sha256()
    with open(path,'rb') as stream:
        for block in iter(lambda: stream.read(1024*1024), b''):
            h.update(block)
    return h.hexdigest()

def prepare(root=ROOT):
    root=Path(root)
    for sub in ('game', 'repository/mods', 'repository/config','launcher','server','backups'):
        (root/sub).mkdir(parents=True, exist_ok=True)
    return root

def make_manifest(root=ROOT):
    root=prepare(root)
    repo=root/'repository'
    items=[]
    for category in ALLOWED:
        for f in sorted((repo/category).rglob('*')):
            if not f.is_file() or f.is_symlink(): continue
            if category=='mods' and f.suffix.lower()!='.jar': continue
            rel=f.relative_to(repo).as_posix()
            items.append({'path':rel,'size':f.stat().st_size,'sha256':digest(f)})
    manifest={'format':1,'minecraft':'1.20.1','source':'local','files':items}
    temp=repo/'manifest.json.tmp'
    temp.write_text(json.dumps(manifest,ensure_ascii=False,indent=2),encoding='utf-8')
    temp.replace(repo/'manifest.json')
    return manifest

def safe_target(base, relative):
    p=Path(relative)
    if p.is_absolute() or '..' in p.parts or len(p.parts)<2 or p.parts[0] not in ALLOWED:
        raise ValueError('Недопустимый путь в манифесте')
    return base/p

def install_pack(root=ROOT, notify=None):
    root=prepare(root)
    repo=root/'repository'; manifest_file=repo/'manifest.json'
    if not manifest_file.is_file():
        raise FileNotFoundError('Сначала создай манифест локального хранилища')
    m=json.loads(manifest_file.read_text(encoding='utf-8'))
    if m.get('format') != 1: raise ValueError('Неподдерживаемый формат манифеста')
    installed=[]
    for entry in m['files']:
        rel=entry['path']; source=safe_target(repo,rel); target=safe_target(root/'game',rel)
        if not source.is_file() or source.is_symlink() or digest(source)!=entry['sha256']:
            raise ValueError('Файл повреждён или отсутствует: '+rel)
        if target.is_file() and digest(target)==entry['sha256']:
            if notify: notify('status','Уже установлен: '+rel)
            continue
        target.parent.mkdir(parents=True,exist_ok=True)
        temp=target.with_name(target.name+'.pk-tmp')
        try:
            shutil.copy2(source,temp)
            if digest(temp)!=entry['sha256']: raise ValueError('Ошибка контрольной суммы '+rel)
            temp.replace(target)
        finally:
            temp.unlink(missing_ok=True)
        installed.append(rel)
        if notify: notify('status','Установлен: '+rel)
    return installed

def import_existing_mods(game_dir,root=ROOT,notify=None):
    root=prepare(root)
    src=Path(game_dir)/'mods'; dst=root/'repository'/'mods'
    imported=[]
    if src.is_dir():
        for f in src.glob('*.jar'):
            target=dst/f.name
            if f.is_symlink(): continue
            if target.exists() and digest(f)==digest(target): continue
            if target.exists():
                raise FileExistsError('В хранилище уже есть другой файл с именем '+f.name)
            shutil.copy2(f,target)
            if digest(f)!=digest(target):
                target.unlink(missing_ok=True)
                raise ValueError('Ошибка копирования '+f.name)
            imported.append(f.name)
            if notify: notify('status','Добавлен в хранилище: '+f.name)
    make_manifest(root)
    return imported

def migrate_game(source, root=ROOT, notify=None):
    root=prepare(root)
    source=Path(source).resolve(); target=(root/'game').resolve()
    if source==target: return (0,0)
    if target in source.parents or source in target.parents:
        raise ValueError('Исходная и целевая папки пересекаются')
    if not source.is_dir(): raise FileNotFoundError('Не найдена исходная папка: '+str(source))
    files=[p for p in source.rglob('*') if p.is_file() and not p.is_symlink()]
    needed=sum(p.stat().st_size for p in files)
    free=shutil.disk_usage(target).free
    if free < needed + 500*1024*1024:
        raise OSError('Недостаточно места на диске D: для безопасного копирования')
    copied=skipped=0
    for p in files:
        rel=p.relative_to(source); dest=target/rel
        if dest.exists():
            if dest.is_file() and p.stat().st_size==dest.stat().st_size and digest(p)==digest(dest):
                skipped+=1; continue
            raise FileExistsError('На диске D: уже есть другой файл: '+str(rel))
        dest.parent.mkdir(parents=True,exist_ok=True)
        tmp=dest.with_name(dest.name+'.pk-tmp')
        try:
            shutil.copy2(p,tmp)
            if digest(p)!=digest(tmp): raise ValueError('Ошибка проверки: '+str(rel))
            tmp.replace(dest)
        finally:
            tmp.unlink(missing_ok=True)
        copied+=1
        if notify and copied % 25==0: notify('status',f'Перенос: {copied} файлов')
    return copied,skipped
