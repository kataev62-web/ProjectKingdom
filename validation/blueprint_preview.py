"""Предпросмотр чертежа MCA и переписи ратуши по данным сервера (без клиента).

Использование:
    python blueprint_preview.py <data/mca_villages.dat> <jar MCA> <out.png>
        [--kingdom "перепись поселения"] [--plots "свободно,арендовано"]

Рисует то, что показывает клиент MCA на своём чертеже: рамки зданий цветами их
типов, границу поселения и строки сводки Королевства, и рядом — ту же
перепись, что показывает ратуша. Это предпросмотр данных сервера, а не
снимок экрана клиента.
"""
import json
import os
import sys
import zipfile

from PIL import Image, ImageDraw, ImageFont

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from dump_nbt import load  # noqa: E402

# Цвета типов зданий Королевства — те же, что регистрирует мод в MCA.
KINGDOM_TYPES = {
    'kingdom_town_hall': 'FFFFD966',
    'kingdom_house': 'FF8FBF6F',
    'kingdom_tavern': 'FFE08A5B',
    'kingdom_enterprise': 'FF6E93C8',
    'kingdom_bank': 'FFB48CD6',
    'kingdom_market': 'FFF2C14E',
    'kingdom_warehouse': 'FFA0A0A0',
    'kingdom_port': 'FF3FA9C9',
    'kingdom_plot_free': 'FF7BD389',
    'kingdom_plot_leased': 'FFCE6B6B',
    'kingdom_plot_owned': 'FFC9A227',
    'kingdom_plot_public': 'FF6F8FE0',
}

NAMES = {
    'kingdom_town_hall': 'Ратуша',
    'kingdom_house': 'Жилой дом',
    'kingdom_tavern': 'Таверна',
    'kingdom_enterprise': 'Предприятие',
    'kingdom_bank': 'Банк',
    'kingdom_market': 'Рынок',
    'kingdom_warehouse': 'Склад',
    'kingdom_port': 'Порт',
    'kingdom_plot_free': 'Свободный участок',
    'kingdom_plot_leased': 'Арендованный участок',
    'kingdom_plot_owned': 'Участок горожанина',
    'kingdom_plot_public': 'Общественный участок',
}

BG = (26, 24, 22)
GOLD = (255, 217, 102)
INK = (235, 225, 210)
MUTED = (160, 150, 135)


def font(size):
    for name in ('segoeui.ttf', 'arial.ttf', 'DejaVuSans.ttf'):
        for root in (r'C:\Windows\Fonts', '/usr/share/fonts/truetype/dejavu'):
            path = os.path.join(root, name)
            if os.path.exists(path):
                try:
                    return ImageFont.truetype(path, size)
                except OSError:
                    pass
    return ImageFont.load_default()


def mca_colors(jar):
    """Цвета типов зданий MCA из его data pack."""
    colors = {}
    try:
        with zipfile.ZipFile(jar) as archive:
            for name in archive.namelist():
                if not (name.startswith('data/mca/building_types/') and name.endswith('.json')):
                    continue
                try:
                    data = json.loads(archive.read(name).decode('utf-8'))
                except ValueError:
                    continue
                color = data.get('color')
                if color:
                    colors[os.path.basename(name)[:-5]] = color
    except (OSError, zipfile.BadZipFile):
        pass
    return colors


def village_of(path):
    root = load(path)
    data = root.get('data', root) if isinstance(root, dict) else {}
    villages = [v for v in (data.get('villages') or []) if isinstance(v, dict)]
    if not villages:
        return None
    villages.sort(key=lambda v: len(v.get('residentNames') or {}), reverse=True)
    return villages[0]


def bounds(village):
    box = village.get('box') or {}
    minX, minY = int(box.get('minX', 0)), int(box.get('minY', 0))
    minZ = int(box.get('minZ', 0))
    maxX, maxY = int(box.get('maxX', 0)), int(box.get('maxY', 0))
    maxZ = int(box.get('maxZ', 0))
    if not box or maxX < minX or maxZ < minZ:
        # MCA не хранит границу в файле: она считается по зданиям поселения.
        minX = minY = minZ = 1 << 30
        maxX = maxY = maxZ = -(1 << 30)
        for building in village.get('buildings') or []:
            if not isinstance(building, dict):
                continue
            minX = min(minX, int(building.get('pos0X', 0)))
            minY = min(minY, int(building.get('pos0Y', 0)))
            minZ = min(minZ, int(building.get('pos0Z', 0)))
            maxX = max(maxX, int(building.get('pos1X', 0)))
            maxY = max(maxY, int(building.get('pos1Y', 0)))
            maxZ = max(maxZ, int(building.get('pos1Z', 0)))
    return minX, minY, minZ, maxX, maxY, maxZ


def render(villages_path, jar, out_path, kingdom=None, plots=None):
    village = village_of(villages_path)
    if village is None:
        raise SystemExit('в сохранении нет поселений MCA')
    colors = mca_colors(jar)
    colors.update(KINGDOM_TYPES)

    minX, minY, minZ, maxX, maxY, maxZ = bounds(village)
    centerX, centerZ = (minX + maxX) // 2, (minZ + maxZ) // 2
    count = max(maxX - minX + 1, maxZ - minZ + 1)

    width, height = 1180, 940
    image = Image.new('RGB', (width, height), BG)
    draw = ImageDraw.Draw(image)
    title = font(23)
    big = font(19)
    small = font(15)
    legend = font(14)

    draw.text((26, 18), 'Чертёж поселения MCA — данные поселения Королевства',
              fill=(255, 229, 187), font=title)
    draw.text((26, 48), 'Предпросмотр серверных данных чертежа MCA и ратуши '
                        '(не снимок экрана клиента)', fill=MUTED, font=small)

    # --- карта: та же математика, что у MCA -----------------------------------
    map_size = 300
    origin_x, origin_y = 26, 92
    scale = min(map_size * 0.92 / max(1, count), 4.0)
    draw.rectangle([origin_x, origin_y, origin_x + map_size, origin_y + map_size],
                   outline=(70, 64, 58), width=2)

    def to_screen(x, z):
        return (origin_x + map_size / 2 + (x - centerX) * scale,
                origin_y + map_size / 2 + (z - centerZ) * scale)

    bx0, by0 = to_screen(minX, minZ)
    bx1, by1 = to_screen(maxX, maxZ)
    draw.rectangle([bx0, by0, bx1, by1], outline=GOLD, width=2)

    used = {}
    for building in village.get('buildings') or []:
        if not isinstance(building, dict):
            continue
        kind = str(building.get('type', '?'))
        x0, z0 = to_screen(int(building.get('pos0X', 0)), int(building.get('pos0Z', 0)))
        x1, z1 = to_screen(int(building.get('pos1X', 0)), int(building.get('pos1Z', 0)))
        draw.rectangle([min(x0, x1), min(z0, z1), max(x0, x1), max(z0, z1)],
                       outline='#' + colors.get(kind, 'FF888888'), width=2)
        used[kind] = used.get(kind, 0) + 1

    draw.text((origin_x, origin_y + map_size + 12),
              'Граница поселения', fill=MUTED, font=small)

    # --- сводка чертежа MCA ----------------------------------------------------
    panel_x = origin_x + map_size + 40
    y = 92
    draw.text((panel_x, y), 'Сводка на чертеже MCA', fill=GOLD, font=big)
    y += 30
    residents = len(village.get('residentNames') or {})
    beds = int(village.get('beds', 0))
    draw.text((panel_x, y), 'Население поселения: %d из %d мест' % (residents, beds),
              fill=INK, font=small)
    y += 20
    draw.text((panel_x, y), 'Свободных жилых мест: %d' % max(0, beds - residents),
              fill=INK, font=small)
    y += 20
    if plots:
        free, leased = [part.strip() for part in plots.split(',')]
        draw.text((panel_x, y), 'Участков свободно: %s, арендовано: %s' % (free, leased),
                  fill=INK, font=small)
        y += 20
    y += 16

    # --- перепись ратуши -------------------------------------------------------
    draw.text((panel_x, y), 'Ратуша Королевства — та же перепись', fill=GOLD, font=big)
    y += 30
    if kingdom:
        for part in kingdom.split('|'):
            draw.text((panel_x, y), part.strip(), fill=INK, font=small)
            y += 20
    y += 16

    draw.text((panel_x, y), 'Здания на чертеже', fill=GOLD, font=big)
    y += 30
    for kind in sorted(used, key=lambda k: (not k.startswith('kingdom_'), k)):
        draw.rectangle([panel_x, y, panel_x + 18, y + 13],
                       outline='#' + colors.get(kind, 'FF888888'), width=2)
        draw.text((panel_x + 28, y - 2), '%s (%d)' % (NAMES.get(kind, kind), used[kind]),
                  fill=INK, font=legend)
        y += 22

    image.save(out_path)
    print('saved', out_path)


if __name__ == '__main__':
    args = sys.argv[1:]
    kingdom = None
    plots = None
    for flag in ('--kingdom', '--plots'):
        if flag in args:
            index = args.index(flag)
            value = args[index + 1]
            del args[index:index + 2]
            if flag == '--kingdom':
                kingdom = value
            else:
                plots = value
    render(args[0], args[1], args[2], kingdom, plots)
