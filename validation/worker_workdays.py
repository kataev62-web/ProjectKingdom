"""Prints the work counters of the workers of a world for the acceptance script.

Usage: py -3 worker_workdays.py <world>/data/kingdom_npc_v1.dat
"""
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

from dump_nbt import load


def main(path):
    data = load(path)
    data = data.get('data', data)
    for index, worker in enumerate(data.get('Workers') or [], 1):
        print('WORKER id=%d job=%s workdays=%d field=%d' % (
            worker.get('Id', index), worker.get('Job', ''),
            worker.get('WorkUnits', 0), len(worker.get('FieldInventory') or [])))


if __name__ == '__main__':
    main(sys.argv[1])
