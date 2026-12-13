"""Prints the forest plots of a world for the acceptance script.

Usage: py -3 forest_area.py <world>/data/kingdom_forests_v1.dat
"""
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

from dump_nbt import load


def main(path):
    data = load(path)
    data = data.get('data', data)
    areas = data.get('Areas') or []
    for area in areas:
        print('AREA minX=%d maxX=%d minZ=%d maxZ=%d y=%d sapling=%s min=%d max=%d replant=%d enabled=%d' % (
            area.get('MinX', 0), area.get('MaxX', 0), area.get('MinZ', 0), area.get('MaxZ', 0),
            area.get('Y', 0), area.get('Sapling', ''), area.get('Minimum', 0),
            area.get('Maximum', 0), area.get('Replant', 0), area.get('Enabled', 0)))


if __name__ == '__main__':
    main(sys.argv[1])
