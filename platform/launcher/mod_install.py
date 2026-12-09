"""Install TFC and required Modrinth dependencies, guide safe manual MineColonies installation."""
import hashlib
import json
import os
from pathlib import Path
from urllib.parse import quote
from urllib.request import Request, urlopen
from urllib.error import URLError
import ssl

API='https://api.modrinth.com/v2'
HEADERS={'User-Agent':'ProjectKingdomLauncher/0.5.1 (Minecraft Forge mod installer)'}
MODS={'TerraFirmaCraft':'terrafirmacraft'}
MINECOLONIES=['MineColonies','Structurize','MultiPiston','BlockUI','Domum Ornamentum']
KEYWORDS={'MineColonies':('minecolonies',), 'Structurize':('structurize',), 'MultiPiston':('multipiston',), 'BlockUI':('blockui',), 'Domum Ornamentum':('domum_ornamentum','domum-ornamentum','domumornamentum')}
URLS={'MineColonies':'https://www.curseforge.com/minecraft/mc-mods/minecolonies/files/all?page=1&pageSize=20&gameVersionTypeId=1',
'Structurize':'https://www.curseforge.com/minecraft/mc-mods/structurize/files',
'MultiPiston':'https://www.curseforge.com/minecraft/mc-mods/multi-piston/files',
'BlockUI':'https://www.curseforge.com/minecraft/mc-mods/blockui/files',
'Domum Ornamentum':'https://www.curseforge.com/minecraft/mc-mods/domum-ornamentum/files'}

def api_json(path):
    try:
        with urlopen(Request(API + path, headers=HEADERS),timeout=35) as r:
            return json.load(r)
    except URLError as exc:
        if isinstance(exc.reason, ssl.SSLError):
            raise RuntimeError("Не удалось проверить HTTPS-сертификат Modrinth. Убедитесь, что Windows обновлена, а VPN не подменяет сертификаты. SSL-проверка не отключена.") from exc
        raise

def versions(project):
    return api_json('/project/'+quote(str(project),safe='')+'/version?loaders='+quote('["forge"]')+'&game_versions='+quote('["1.20.1"]'))

def choose_version(project):
    candidates=versions(project)
    if not candidates:raise RuntimeError('Нет версии для Forge 1.20.1: '+str(project))
    candidates.sort(key=lambda v:(v.get('version_type')=='release',v.get('date_published','')),reverse=True)
    return candidates[0]

def verified_download(url,path,expected_sha1,notify):
    """Download only validated jar from Modrinth CDN; never run downloaded code here."""
    path=Path(path);tmp=path.with_suffix(path.suffix+'.download')
    if path.exists() and sha1(path)==expected_sha1:return False
    if tmp.exists():tmp.unlink()
    try:
        req=Request(url,headers=HEADERS)
        with urlopen(req,timeout=60) as inp,open(tmp,'wb') as out:
            while True:
                buf=inp.read(256*1024)
                if not buf:break
                out.write(buf)
        if sha1(tmp)!=expected_sha1:raise RuntimeError('Контрольная сумма SHA-1 не совпала: '+path.name)
        tmp.replace(path)
    finally:
        if tmp.exists():tmp.unlink()
    return True

def sha1(path):
    h=hashlib.sha1()
    with open(path,'rb') as f:
        for buf in iter(lambda:f.read(1024*1024),b''):h.update(buf)
    return h.hexdigest()

def install_tfc(game_dir,notify):
    target=Path(game_dir)/'mods';target.mkdir(parents=True,exist_ok=True)
    pending=[('terrafirmacraft',True)];seen=set();installed=[]
    while pending:
        project,required=pending.pop(0)
        if project in seen:continue
        seen.add(project)
        notify('status','Подбираем Forge 1.20.1: '+project)
        version=choose_version(project)
        if any(v!='1.20.1' for v in version.get('game_versions',[])):
            pass
        files=[f for f in version.get('files',[]) if f.get('filename','').lower().endswith('.jar') and not any(x in f.get('filename','').lower() for x in ('-sources','-dev','-javadoc'))]
        if not files:raise RuntimeError('Не найден JAR-файл для '+project)
        entry=next((f for f in files if f.get('primary')),files[0]);name=entry['filename']
        if '/' in name or chr(92) in name or name in ('.','..'):raise RuntimeError('Некорректное имя файла')
        sha=entry.get('hashes',{}).get('sha1')
        if not sha:raise RuntimeError('Нет контрольной суммы SHA-1 для '+name)
        notify('status','Скачиваем '+name)
        verified_download(entry['url'],target/name,sha,notify)
        installed.append(name)
        for dependency in version.get('dependencies',[]):
            if dependency.get('dependency_type')!='required':continue
            dep=dependency.get('project_id')
            if not dep and dependency.get('version_id'):
                v=api_json('/version/'+quote(dependency['version_id'],safe=''))
                dep=v.get('project_id')
            if not dep:raise RuntimeError('Не удалось определить обязательную зависимость '+str(dependency))
            pending.append((dep,True))
    return installed

def minecolonies_check(game_dir):
    files=[f.name.lower() for f in (Path(game_dir)/'mods').glob('*.jar')]
    return {name:any(any(token in f for token in aliases) for f in files) for name,aliases in KEYWORDS.items()}
