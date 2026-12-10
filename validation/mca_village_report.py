"""Сводка поселений MCA из сохранения мира: имя, население, вместимость, здания.

Использование: python mca_village_report.py <путь к data/mca_villages.dat>
Печатает по одной строке на поселение в формате:
    village id=<id> name=<имя> residents=<n> beds=<n> types=<типы через запятую>
"""
import json
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from dump_nbt import load  # noqa: E402


def report(path):
    root = load(path)
    # The villages of MCA lie in the tag "data" of the file of the world.
    data = root.get('data', root) if isinstance(root, dict) else {}
    rows = []
    for village in data.get('villages', []) or []:
        if not isinstance(village, dict):
            continue
        residents = village.get('residentNames') or {}
        homes = village.get('residentHomes') or {}
        buildings = village.get('buildings') or []
        types = []
        for building in buildings:
            if isinstance(building, dict):
                types.append(str(building.get('type', '?')))
        rows.append({
            'id': village.get('id'),
            'name': village.get('name', ''),
            'residents': len(residents),
            'beds': village.get('beds', 0),
            'homes': len(homes),
            'types': sorted(set(types)),
            'buildingCount': len(buildings),
        })
    return rows


if __name__ == '__main__':
    if len(sys.argv) < 2:
        print('нужен путь к data/mca_villages.dat', file=sys.stderr)
        raise SystemExit(2)
    for row in report(sys.argv[1]):
        print('village id=%(id)s name=%(name)s residents=%(residents)d beds=%(beds)d '
              'homes=%(homes)d buildings=%(buildingCount)d types=%(types)s' % row)
    print(json.dumps(report(sys.argv[1]), ensure_ascii=False))
