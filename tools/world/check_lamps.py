"""Audit of the emergency lamps (1.1) in a built Hospital world, plus loot/specimen access.

    python -I tools/world/check_lamps.py run-world/world 2 120 10

Every bodycamhorror:emergency_lamp in the hospital area: ceiling lamps need a block above and air at both ends
of the long axis (the model sticks out half a block each way); wall lamps need the wall behind them and air at
both ends along the wall. No lamp in the collapse rubble. Any leftover floor model (no "wall" property) fails.
"""
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from world_reader import World  # noqa: E402

W = World(sys.argv[1])
OX, OY, OZ = (int(v) for v in sys.argv[2:5])
STEP = {"north": (0, -1), "south": (0, 1), "west": (-1, 0), "east": (1, 0)}

FRONT_WOB = [0, 1, 2, 1, 0, 0, 1, 3, 2, 1, 0, 1, 1, 2, 0, 0, 1, 2, 3, 2, 1, 0, 0, 1, 2, 1, 1, 0, 2, 3,
             1, 0, 0, 1, 2, 1, 0, 1, 2, 2, 1, 0, 1, 2, 1, 0]


def in_collapse(x, z):
    if 12 <= x <= 76 and 8 <= z <= 52 and not (26 <= x <= 62 and 22 <= z <= 38):
        return x >= 51 + FRONT_WOB[(z - 8) % len(FRONT_WOB)]
    return False


def name(x, y, z):
    return W.get(OX + x, OY + y, OZ + z)[0]


def air(x, y, z):
    return name(x, y, z).endswith("air")


fails = 0
lamps = []
for x in range(-3, 92):
    for z in range(-11, 66):
        for y in range(-10, 14):
            n, props = W.get(OX + x, OY + y, OZ + z)
            if n == "bodycamhorror:emergency_lamp":
                lamps.append((x, y, z, props))
print(f"emergency lamps: {len(lamps)}")
for x, y, z, p in lamps:
    problems = []
    if "wall" not in p:
        problems.append("old model (no wall property)")
    facing = p.get("facing", "north")
    fx, fz = STEP[facing]
    if p.get("wall") == "true":
        if air(x - fx, y, z - fz):
            problems.append("no wall behind")
        ax, az = (1, 0) if fx == 0 else (0, 1)
        kind = f"wall->{facing}"
    else:
        if air(x, y + 1, z):
            problems.append("no ceiling above")
        ax, az = (1, 0) if fx != 0 else (0, 1)
        kind = "ceiling " + ("X" if ax else "Z")
    for s in (1, -1):
        if not air(x + s * ax, y, z + s * az):
            problems.append(f"end blocked at {(x + s * ax, y, z + s * az)}: {name(x + s * ax, y, z + s * az)}")
    for dx, dz in STEP.values():
        if name(x + dx, y, z + dz) == "bodycamhorror:lamp":
            problems.append(f"right next to a ceiling lamp at {(x + dx, y, z + dz)}")
    if in_collapse(x, z):
        problems.append("inside collapse zone")
    if not air(x, y - 1, z) and p.get("wall") != "true":
        problems.append("block right under a ceiling lamp")
    tag = "FAIL" if problems else "ok"
    fails += bool(problems)
    print(f"  {tag} ({x}, {y}, {z}) {kind} lit={p.get('lit')} {'; '.join(problems)}")
print(f"lamp problems: {fails}")
sys.exit(1 if fails else 0)
