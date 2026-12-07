"""Character appearance model and 64x64 Minecraft-compatible skin PNG exporter.

Local editor only: this PNG is not automatically installed or uploaded to Forge.
All choices are deliberately cosmetic, never used for character identity.
"""
from __future__ import annotations

import math
import io
import struct
import zlib
from pathlib import Path

from PIL import Image
from skin_codec import validate_skin_bytes

OPTIONS = {
    'body_type': {'classic': 'Обычные руки', 'slim': 'Тонкие руки'},
    'skin_tone': {'light': 'Светлая', 'tan': 'Смуглая', 'brown': 'Тёмная', 'deep': 'Очень тёмная'},
    'hair_style': {'short': 'Короткие', 'long': 'Длинные', 'hood': 'Капюшон'},
    'hair_color': {'brown': 'Каштановые', 'black': 'Чёрные', 'blond': 'Русые', 'red': 'Рыжие', 'silver': 'Седые'},
    'eye_color': {'blue': 'Голубые', 'green': 'Зелёные', 'brown': 'Карие'},
    'outfit': {'traveler': 'Путник', 'artisan': 'Ремесленник', 'guard': 'Стражник', 'farmer': 'Фермер'},
}
DEFAULT = {'body_type': 'classic', 'skin_tone': 'tan', 'hair_style': 'short',
           'hair_color': 'brown', 'eye_color': 'green', 'outfit': 'traveler'}
COLORS = {
    'skin_tone': {'light': '#edc4a2', 'tan': '#ce9973', 'brown': '#946345', 'deep': '#603c2b'},
    'hair_color': {'brown': '#543722', 'black': '#221c1a', 'blond': '#b28b4e', 'red': '#a34427', 'silver': '#aab0ae'},
    'eye_color': {'blue': '#4c84b5', 'green': '#478c67', 'brown': '#794e37'},
    'outfit': {'traveler': '#41634a', 'artisan': '#86673a', 'guard': '#596a75', 'farmer': '#7e7445'},
}


def validate_appearance(value: dict | None) -> dict:
    if value is None:
        return dict(DEFAULT)
    if not isinstance(value, dict) or set(value) != set(DEFAULT):
        raise ValueError('Неверный набор настроек внешности персонажа.')
    for key, choices in OPTIONS.items():
        if not isinstance(value[key], str) or value[key] not in choices:
            raise ValueError(f'Недопустимый вариант для {key}.')
    return dict(value)


def rgb(value: str) -> tuple[int, int, int]:
    return tuple(int(value[i:i+2], 16) for i in (1, 3, 5))


def blend(color: str, amount: float) -> str:
    r, g, b = rgb(color)
    vals = [round(max(0, min(255, x * amount))) for x in (r, g, b)]
    return '#%02x%02x%02x' % tuple(vals)


def palette(appearance: dict) -> dict:
    a = validate_appearance(appearance)
    garment = COLORS['outfit'][a['outfit']]
    return {'skin': COLORS['skin_tone'][a['skin_tone']], 'hair': COLORS['hair_color'][a['hair_color']],
            'eye': COLORS['eye_color'][a['eye_color']], 'cloth': garment,
            'pants': '#544334' if a['outfit'] != 'guard' else '#394a55',
            'boots': '#31271f', 'belt': '#34271d', 'trim': '#c4a665',
            'hood': blend(garment, .73)}


def _png_chunk(tag: bytes, data: bytes) -> bytes:
    return struct.pack('>I', len(data)) + tag + data + struct.pack('>I', zlib.crc32(tag + data) & 0xffffffff)


def skin_png(appearance: dict) -> bytes:
    """Build valid, opaque 64x64 PNG with Minecraft classic/slim skin UV locations."""
    a = validate_appearance(appearance)
    p = palette(a)
    pixels = [bytearray(64 * 4) for _ in range(64)]
    def fill(x0, y0, w, h, color):
        rr, gg, bb = rgb(color)
        for y in range(y0, min(y0+h, 64)):
            for x in range(x0, min(x0+w, 64)):
                pixels[y][x*4:x*4+4] = bytes((rr, gg, bb, 255))
    skin, hair, cloth, pants, boots = (p[x] for x in ('skin','hair','cloth','pants','boots'))
    # Entire first-layer UV maps. Head (8), torso (8x12), arms (4x12), legs (4x12).
    # Head: top,bottom,left,front,right,back in the standard 1.20.1 skin layout.
    for x, y, w, h in [(8,0,8,8),(16,0,8,8),(0,8,8,8),(8,8,8,8),(16,8,8,8),(24,8,8,8)]:
        fill(x,y,w,h, skin)
    fill(8, 0, 8, 6, hair)
    fill(8,8,8,2,hair)
    if a['hair_style'] in ('long','hood'):
        fill(0,8,8,5, p['hood'] if a['hair_style']=='hood' else hair)
        fill(16,8,8,5, p['hood'] if a['hair_style']=='hood' else hair)
        fill(24,8,8,8, p['hood'] if a['hair_style']=='hood' else hair)
        if a['hair_style']=='hood':
            fill(8,8,8,2,p['hood'])
    # Face eyes/mouth on front UV.
    fill(10,12,1,1,p['eye']); fill(13,12,1,1,p['eye'])
    fill(11,14,2,1,blend(skin, .72))
    # Torso, first layer: front x20:28 y20:32.
    for x,y,w,h in [(20,16,8,4),(28,16,8,4),(16,20,4,12),(20,20,8,12),(28,20,4,12),(32,20,8,12)]:
        fill(x,y,w,h,cloth)
    fill(20,28,8,1,p['belt']);fill(23,28,2,1,p['trim']);fill(20,20,8,1,blend(cloth,1.17))
    # Arms: right classic first-layer atlas, left second-layer atlas, adjust UV width for slim.
    arm_w = 3 if a['body_type']=='slim' else 4
    for origin, row in [(40,20),(32,52)]:
        # simplified atlas packed at same coordinates for all models; slim front is 3px wide
        for x,y,w,h in [(origin+4,row-4,arm_w,4),(origin+4+arm_w,row-4,arm_w,4),
                         (origin,row,4,12),(origin+4,row,arm_w,12),
                         (origin+4+arm_w,row,4,12),(origin+8+arm_w,row,arm_w,12)]:
            fill(x,y,w,h,cloth)
        fill(origin+4,row+8,arm_w,4,skin)
    # Legs right and left: standard atlas mapping.
    for origin,row in [(0,20),(16,52)]:
        for x,y,w,h in [(origin+4,row-4,4,4),(origin+8,row-4,4,4),(origin,row,4,12),
                         (origin+4,row,4,12),(origin+8,row,4,12),(origin+12,row,4,12)]:
            fill(x,y,w,h,pants)
        fill(origin+4,row+9,4,3,boots)
    # Classic skin uses opaque base layer and transparent outer-overlay layer.
    scanlines = b''.join(b'\0'+bytes(row) for row in pixels)
    return b'\x89PNG\r\n\x1a\n' + _png_chunk(b'IHDR',struct.pack('>IIBBBBB',64,64,8,6,0,0,0)) + _png_chunk(b'IDAT',zlib.compress(scanlines,9)) + _png_chunk(b'IEND',b'')


def save_skin(appearance: dict, filepath: str | Path) -> Path:
    target = Path(filepath)
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_bytes(skin_png(appearance))
    return target


class CharacterPreview:
    """Native Tk Canvas voxel character projection; mouse drag rotates 360 degrees."""
    def __init__(self, canvas, appearance: dict | None = None):
        self.canvas = canvas
        self.skin_image = None
        self.appearance = validate_appearance(appearance)
        self.yaw = -.45
        self.drag_x = None
        canvas.bind('<B1-Motion>', self.drag)
        canvas.bind('<ButtonPress-1>', self.press)
        canvas.bind('<ButtonRelease-1>', self.release)
        canvas.bind('<Configure>', lambda _: self.draw())
        self.draw()

    def press(self, event): self.drag_x = event.x
    def release(self, _event): self.drag_x = None
    def drag(self, event):
        if self.drag_x is not None:
            self.yaw += (event.x - self.drag_x) * .018
            self.drag_x = event.x
            self.draw()
    def turn(self, amount):
        self.yaw += amount
        self.draw()
    def update(self, appearance: dict):
        self.appearance = validate_appearance(appearance)
        self.draw()

    def set_skin(self, raw: bytes | None):
        if raw is None:
            self.skin_image = None
        else:
            asset = validate_skin_bytes(raw)
            self.skin_image = Image.open(io.BytesIO(asset.png)).convert('RGBA')
        self.draw()

    def draw(self):
        if self.skin_image is not None:
            self._draw_imported()
            return
        c = self.canvas
        c.delete('all')
        w, h = max(1,c.winfo_width()), max(1,c.winfo_height())
        s = min(w / 22.0, h / 39.0)
        cx, cy = w / 2, h * .91
        cyaw, syaw = math.cos(self.yaw), math.sin(self.yaw)
        colors = palette(self.appearance)
        def project(pt):
            x,y,z=pt
            xx=x*cyaw+z*syaw
            zz=-x*syaw+z*cyaw
            # slightly elevated orthographic view, emphasizing depth
            return (cx+xx*s, cy-y*s + zz*s*.18)
        # Coordinate face order, outward-facing geometry on each cube.
        faces_def = [
            ('front', [(0,0,-1),(1,0,-1),(1,1,-1),(0,1,-1)]),
            ('back', [(1,0,1),(0,0,1),(0,1,1),(1,1,1)]),
            ('left', [(0,0,1),(0,0,-1),(0,1,-1),(0,1,1)]),
            ('right', [(1,0,-1),(1,0,1),(1,1,1),(1,1,-1)]),
            ('top', [(0,1,-1),(1,1,-1),(1,1,1),(0,1,1)]),
            ('bottom', [(0,0,1),(1,0,1),(1,0,-1),(0,0,-1)]),
        ]
        boxes=[]
        def add_box(x1,y1,z1,x2,y2,z2,material,kind=''):
            for face, pts in faces_def:
                world=[(x1+(x2-x1)*a,y1+(y2-y1)*b,z1 if d<0 else z2) if face in ('front','back')
                    else (x1 if face=='left' else x2,y1+(y2-y1)*b,z1+(z2-z1)*(d+1)/2) if face in ('left','right')
                    else (x1+(x2-x1)*a,y1 if face=='bottom' else y2,z1+(z2-z1)*(d+1)/2)
                    for a,b,d in pts]
                depth=sum(-x*syaw+z*cyaw for x,y,z in world)/4
                # painter sorting: draw farthest faces first
                boxes.append((depth, world,material,face,kind))
        # model front faces toward viewer at yaw=0 (negative z)
        add_box(-4,0,-2,0,12,2,'pants','leg_l');add_box(0,0,-2,4,12,2,'pants','leg_r')
        add_box(-4,0,-2,0,3,2,'boots');add_box(0,0,-2,4,3,2,'boots')
        add_box(-4,12,-2,4,24,2,'cloth','torso')
        arm_w=3 if self.appearance['body_type']=='slim' else 4
        add_box(-4-arm_w,12,-2,-4,24,2,'cloth','arm_l')
        add_box(4,12,-2,4+arm_w,24,2,'cloth','arm_r')
        add_box(-4-arm_w,12,-2,-4,16,2,'skin','hand_l')
        add_box(4,12,-2,4+arm_w,16,2,'skin','hand_r')
        add_box(-4,24,-4,4,32,4,'skin','head')
        # hair is a raised block cap, with face visible lower
        hair_color='hood' if self.appearance['hair_style']=='hood' else 'hair'
        add_box(-4.25,30,-4.25,4.25,32.55,4.25,hair_color,'hair_cap')
        if self.appearance['hair_style'] in ('long','hood'):
            add_box(-4.2,25,3.7,4.2,30,4.35,hair_color,'hair_back')
        # Use distance ordering and show surfaces when oriented towards camera.
        view=(syaw,-cyaw)
        normals={'front':(0,-1),'back':(0,1),'left':(-1,0),'right':(1,0)}
        for _depth,world,material,face,kind in sorted(boxes,key=lambda item:item[0],reverse=True):
            if face in normals and sum(a*b for a,b in zip(normals[face],view)) <= .001:
                continue
            if face=='bottom':continue
            base=colors[material]
            shade={'front':1,'back':.77,'left':.79,'right':.91,'top':1.13}[face]
            poly=[n for pt in world for n in project(pt)]
            c.create_polygon(poly,fill=blend(base,shade),outline=blend(base,.56),width=1)
            # Small medieval details painted on the front face using projected quads.
            if face=='front' and kind=='head':
                for eye_x in (-2.1,1.2):
                    eye=[(eye_x,27.6,-4.03),(eye_x+.9,27.6,-4.03),(eye_x+.9,28.6,-4.03),(eye_x,28.6,-4.03)]
                    c.create_polygon([v for q in eye for v in project(q)],fill=colors['eye'],outline='')
                mouth=[(-.8,26.1,-4.04),(.8,26.1,-4.04),(.8,26.35,-4.04),(-.8,26.35,-4.04)]
                c.create_polygon([v for q in mouth for v in project(q)],fill=blend(colors['skin'],.68),outline='')
            if face=='front' and kind=='torso':
                belt=[(-4,15.0,-2.02),(4,15.0,-2.02),(4,16.4,-2.02),(-4,16.4,-2.02)]
                c.create_polygon([v for q in belt for v in project(q)],fill=colors['belt'],outline='')
                buckle=[(-.9,15.0,-2.04),(.9,15.0,-2.04),(.9,16.4,-2.04),(-.9,16.4,-2.04)]
                c.create_polygon([v for q in buckle for v in project(q)],fill=colors['trim'],outline='')
        c.create_text(w/2,h-10,text='Перетащи персонажа для поворота · 360°',
                      fill='#cbbf9b',font=('Segoe UI',9))

    def _draw_imported(self):
        """Draw the real uploaded Minecraft UV texture on a rotatable block model.

        Uses native Tk polygons so it works without OpenGL/video-card dependencies.
        Outer clothing/hat layers are composited over the base skin pixels.
        """
        c = self.canvas
        c.delete('all')
        skin = self.skin_image
        if skin is None:
            return
        w, h = max(1, c.winfo_width()), max(1, c.winfo_height())
        scale = min(w / 22.0, h / 39.0)
        yaw_sin, yaw_cos = math.sin(self.yaw), math.cos(self.yaw)
        def project(x, y, z):
            rx = x * yaw_cos + z * yaw_sin
            rz = -x * yaw_sin + z * yaw_cos
            return (w / 2 + rx * scale, h * .91 - y * scale + rz * scale * .18)

        def layout(x, y, top_width, depth, body_height, second_y=None, legacy=False):
            # Named texture faces in Minecraft Java PNG UV coordinates (head/torso/limbs).
            return {
                'top': (x + depth, y, top_width, depth),
                'bottom': (x + depth + top_width, y, top_width, depth),
                'right': (x, y + depth, depth, body_height),
                'front': (x + depth, y + depth, top_width, body_height),
                'left': (x + depth + top_width, y + depth, depth, body_height),
                'back': (x + depth * 2 + top_width, y + depth, top_width, body_height),
            }

        rects = {
            'head': layout(0, 0, 8, 8, 8),
            'body': layout(16, 16, 8, 4, 12),
            'right_arm': layout(40, 16, 4, 4, 12),
            'right_leg': layout(0, 16, 4, 4, 12),
            'left_arm': layout(32, 48, 4, 4, 12) if skin.height == 64 else layout(40, 16, 4, 4, 12),
            'left_leg': layout(16, 48, 4, 4, 12) if skin.height == 64 else layout(0, 16, 4, 4, 12),
        }
        overlays = {
            'head': layout(32, 0, 8, 8, 8),
            'body': layout(16, 32, 8, 4, 12),
            'right_arm': layout(40, 32, 4, 4, 12),
            'right_leg': layout(0, 32, 4, 4, 12),
            'left_arm': layout(48, 48, 4, 4, 12),
            'left_leg': layout(0, 48, 4, 4, 12),
        }
        arm_width = 3 if self.appearance['body_type'] == 'slim' and skin.height == 64 else 4
        parts = [
            ('right_leg', -4, 0, -2, 0, 12, 2),
            ('left_leg', 0, 0, -2, 4, 12, 2),
            ('body', -4, 12, -2, 4, 24, 2),
            ('right_arm', -4-arm_width, 12, -2, -4, 24, 2),
            ('left_arm', 4, 12, -2, 4+arm_width, 24, 2),
            ('head', -4, 24, -4, 4, 32, 4),
        ]
        camera = (yaw_sin, -yaw_cos)
        normals = {'front': (0, -1), 'back': (0, 1), 'left': (-1, 0), 'right': (1, 0)}
        regions = []
        for name, x1, y1, z1, x2, y2, z2 in parts:
            for face, (u0, v0, ulen, vlen) in rects[name].items():
                if face == 'bottom':
                    continue
                if face in normals and sum(a*b for a,b in zip(camera,normals[face])) <= 0.001:
                    continue
                if face == 'front':
                    def at(u,v,x1=x1,x2=x2,y1=y1,y2=y2,z1=z1): return (x1+(x2-x1)*u, y2-(y2-y1)*v, z1)
                elif face == 'back':
                    def at(u,v,x1=x1,x2=x2,y1=y1,y2=y2,z2=z2): return (x2-(x2-x1)*u, y2-(y2-y1)*v, z2)
                elif face == 'left':
                    def at(u,v,x1=x1,y1=y1,y2=y2,z1=z1,z2=z2): return (x1, y2-(y2-y1)*v, z2-(z2-z1)*u)
                elif face == 'right':
                    def at(u,v,x2=x2,y1=y1,y2=y2,z1=z1,z2=z2): return (x2, y2-(y2-y1)*v, z1+(z2-z1)*u)
                else:
                    def at(u,v,x1=x1,x2=x2,y2=y2,z1=z1,z2=z2): return (x1+(x2-x1)*u, y2, z2-(z2-z1)*v)
                avg_z=sum((-xx*yaw_sin+zz*yaw_cos) for xx,yy,zz in
                          (at(0,0),at(1,0),at(0,1),at(1,1)))/4
                regions.append((avg_z, name, face, (u0,v0,ulen,vlen), at))
        for _depth, name, face, (u0,v0,uw,vh), at in sorted(regions, key=lambda v:v[0], reverse=True):
            ou,ov,_,_ = overlays[name][face]
            for v in range(vh):
                for u in range(uw):
                    base = skin.getpixel((u0+u,v0+v))
                    if skin.height == 64:
                        top = skin.getpixel((ou+u,ov+v))
                        opacity = top[3]/255
                        r,g,b = (round(base[i]*(1-opacity)+top[i]*opacity) for i in range(3))
                        alpha = max(base[3],top[3])
                    else:
                        r,g,b,alpha = base
                    if alpha == 0:
                        continue
                    shade = {'front':1,'back':.68,'right':.79,'left':.88,'top':1.12}[face]
                    fill = '#%02x%02x%02x' % tuple(max(0,min(255,round(cval*shade))) for cval in (r,g,b))
                    pts = [at(u/uw,v/vh),at((u+1)/uw,v/vh),at((u+1)/uw,(v+1)/vh),at(u/uw,(v+1)/vh)]
                    c.create_polygon([p for xyz in pts for p in project(*xyz)],fill=fill,outline='')
        c.create_text(w/2,h-10,text='Загруженный скин · перетащи для поворота',
                      fill='#cbbf9b',font=('Segoe UI',9))
