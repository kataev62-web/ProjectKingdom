"""Secure cosmetic PNG parsing for Kingdom character skins.

Allowed: Minecraft Java 64x64 modern or 64x32 legacy skin, RGB/RGBA PNG.
No gameplay identity is derived from skin contents; player/dynasty IDs remain fixed.
"""
from __future__ import annotations

import base64
import hashlib
import io
from dataclasses import dataclass

from PIL import Image, UnidentifiedImageError

MAX_SKIN_BYTES = 256 * 1024
MAX_BASE64_CHARS = ((MAX_SKIN_BYTES + 2) // 3) * 4
PNG_HEADER = b'\x89PNG\r\n\x1a\n'


class SkinValidationError(ValueError):
    pass


@dataclass(frozen=True)
class SkinAsset:
    png: bytes
    width: int
    height: int
    sha256: str


def validate_skin_bytes(source: bytes) -> SkinAsset:
    if not isinstance(source, bytes) or len(source) > MAX_SKIN_BYTES or not source.startswith(PNG_HEADER):
        raise SkinValidationError('Выбери PNG-скин Minecraft размером не более 256 КБ.')
    try:
        with Image.open(io.BytesIO(source)) as img:
            if img.format != 'PNG' or img.size not in ((64, 64), (64, 32)):
                raise SkinValidationError('Размер скина должен быть 64×64 или 64×32 пикселя.')
            if getattr(img, 'n_frames', 1) != 1:
                raise SkinValidationError('Анимированные PNG не поддерживаются.')
            if img.mode not in ('RGB', 'RGBA', 'P'):
                raise SkinValidationError('Скин должен быть цветным PNG (RGB/RGBA).')
            image = img.convert('RGBA')
            image.load()
        file = io.BytesIO()
        image.save(file, format='PNG', optimize=True)
        normalized = file.getvalue()
        if len(normalized) > MAX_SKIN_BYTES:
            raise SkinValidationError('Слишком сложный PNG: файл больше 256 КБ.')
        return SkinAsset(normalized, image.width, image.height, hashlib.sha256(normalized).hexdigest())
    except (OSError, SyntaxError, UnidentifiedImageError, Image.DecompressionBombError) as exc:
        raise SkinValidationError('Не удалось прочитать изображение. Выбери обычный PNG-скин Minecraft.') from exc


def decode_skin_base64(value: str) -> SkinAsset:
    if not isinstance(value, str) or len(value) > MAX_BASE64_CHARS or not value:
        raise SkinValidationError('Некорректные данные скина или превышен лимит размера.')
    try:
        data = base64.b64decode(value, validate=True)
    except (ValueError, base64.binascii.Error) as exc:
        raise SkinValidationError('Некорректное кодирование скина.') from exc
    return validate_skin_bytes(data)


def skin_to_base64(raw: bytes) -> str:
    return base64.b64encode(validate_skin_bytes(raw).png).decode('ascii')
