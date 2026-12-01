"""Reachability check of the Hospital map in a built world.

python -I tools/world/reach.py run-world/world 2 120 10   (after make-world.ps1; hospital built in 0 120 0)
Scheme point (x, y, z) is world (ox + x, oy + y, oz + z). Player: jump 1.25, height 1.8, falls any height.
Permissive model (doors open, stairs climbable from any side, 1-gap sprint jumps up to +1) so a "no path" is trustworthy.
"""
import math
import sys
from collections import deque, Counter

sys.path.insert(0, __import__("os").path.dirname(__file__))
from world_reader import World  # noqa: E402

W = World(sys.argv[1])
OX, OY, OZ = (int(v) for v in sys.argv[2:5])
X0, X1, Z0, Z1, Y0, Y1 = -3, 91, -11, 65, -10, 20

PASS_SUBSTR = ("air", "cobweb", "_sign", "torch", "carpet", "button", "lever", "minecraft:light", "redstone_wire",
               "rail", "tripwire", "pressure_plate", "banner", "flower", "grass", "fern", "vine", "chain", "_door",
               "dead_bush", "rose", "tulip", "poppy", "dandelion", "moss_carpet", "glow_lichen", "sculk_vein")
TALL_SUBSTR = ("fence", "_wall", "iron_bars", "glass_pane", "pane")
CLIMB = ("ladder", "vine", "scaffolding", "twisting", "weeping")
unknown = Counter()


def box(name, props):
    """Collision interval (bottom, top) within the block, or None."""
    short = name.split(":", 1)[1]
    if any(c in name for c in CLIMB) and "vine" not in name:
        return "climb"
    if name.endswith("_trapdoor"):
        if props.get("open") == "true":
            return None
        return (0.8125, 1.0) if props.get("half") == "top" else (0.0, 0.1875)
    if short in ("air", "cave_air", "void_air", "cobweb", "light", "redstone_wire", "tripwire", "grass", "tall_grass",
                 "fern", "dead_bush", "glow_lichen", "sculk_vein", "chain", "vine") or short.endswith(
            ("_sign", "torch", "_carpet", "_button", "lever", "rail", "_pressure_plate", "_banner", "_door",
             "_tulip", "poppy", "dandelion", "lantern")):
        return None
    if short.endswith("_slab"):
        t = props.get("type", "bottom")
        return (0.0, 0.5) if t == "bottom" else (0.5, 1.0) if t == "top" else (0.0, 1.0)
    if short.endswith("_stairs"):
        return (0.0, 1.0)
    if short == "snow":
        layers = int(props.get("layers", 1))
        return None if layers == 1 else (0.0, (layers - 1) / 8)
    if any(s in short for s in TALL_SUBSTR) and not short.endswith("wall_banner"):
        return (0.0, 1.5)
    if not name.startswith("minecraft:"):
        unknown[name] += 1
    return (0.0, 1.0)


cols = {}
stairs = set()
climb = set()


def column(x, z):
    """Collision intervals in scheme y units, sorted."""
    if (x, z) in cols:
        return cols[(x, z)]
    iv = []
    for y in range(Y0, Y1 + 1):
        name, props = W.get(OX + x, OY + y, OZ + z)
        b = box(name, props)
        if b is None:
            continue
        if b == "climb":
            climb.add((x, y, z))
            continue
        if name.endswith("_stairs") and props.get("half", "bottom") == "bottom":
            stairs.add((x, y, z))
        iv.append((y + b[0], y + b[1]))
    cols[(x, z)] = iv
    return iv


def clear(x, z, lo, hi):
    for a, b in column(x, z):
        if a < hi - 1e-6 and b > lo + 1e-6:
            return False
    return True


def surfaces(x, z):
    out = []
    iv = column(x, z)
    for a, b in iv:
        if clear(x, z, b, b + 1.8):
            out.append(b)
    # half step on a bottom stair
    for (sx, sy, sz) in stairs:
        pass
    for y in range(Y0, Y1 + 1):
        if (x, y, z) in stairs and clear(x, z, y + 1, y + 2.8):
            out.append(y + 0.5)
    return sorted(set(out))


surf = {}
for x in range(X0, X1 + 1):
    for z in range(Z0, Z1 + 1):
        surf[(x, z)] = surfaces(x, z)

DIRS = [(1, 0), (-1, 0), (0, 1), (0, -1)]


def neighbours(node, blocked=frozenset()):
    x, z, h = node
    for dx, dz in DIRS:
        nx, nz = x + dx, z + dz
        if (nx, nz) not in surf or (nx, nz) in blocked:
            continue
        for h2 in surf[(nx, nz)]:
            if h2 > h + 1.25 + 1e-6:
                continue
            if h2 > h:
                ok = clear(x, z, h, h2 + 1.8) and clear(nx, nz, h2, h2 + 1.8)
                if not ok and (x, math.floor(h2 - 0.01), z) in stairs:
                    ok = True
                # half-step stairs: up 0.5 then 0.5 is already split into surfaces
            else:
                ok = clear(nx, nz, h2, h + 1.8)
            if ok:
                yield (nx, nz, h2)
        # 1-gap sprint jump
        mx, mz = nx + dx, nz + dz
        if (mx, mz) not in surf or (mx, mz) in blocked:
            continue
        for h2 in surf[(mx, mz)]:
            if h2 > h + 1.0 + 1e-6:
                continue
            top = max(h, h2) + 1.8 + 1.0
            if clear(x, z, h, top) and clear(nx, nz, max(h, h2) + 0.01, top) and clear(mx, mz, h2, top):
                yield (mx, mz, h2)
    # ladders / vines in this column
    for y in range(int(h) - 1, int(h) + 3):
        if (x, y, z) in climb:
            for h2 in surf[(x, z)]:
                if h2 > h:
                    yield (x, z, h2)


def bfs(starts, blocked=frozenset()):
    seen = set()
    q = deque()
    for s in starts:
        seen.add(s)
        q.append(s)
    parent = {}
    while q:
        n = q.popleft()
        for m in neighbours(n, blocked):
            if m not in seen:
                seen.add(m)
                parent[m] = n
                q.append(m)
    return seen, parent


def node_at(x, z, near_h):
    best = None
    for h in surf.get((x, z), []):
        if best is None or abs(h - near_h) < abs(best - near_h):
            best = h
    return (x, z, best) if best is not None and abs(best - near_h) <= 1.0 else None


def path(parent, n):
    out = [n]
    while n in parent:
        n = parent[n]
        out.append(n)
    return out[::-1]


# ---- masks from HospitalBuilder (1.1) ----
FRONT_WOB = [0, 1, 2, 1, 0, 0, 1, 3, 2, 1, 0, 1, 1, 2, 0, 0, 1, 2, 3, 2, 1, 0, 0, 1, 2, 1, 1, 0, 2, 3,
             1, 0, 0, 1, 2, 1, 0, 1, 2, 2, 1, 0, 1, 2, 1, 0]
SPILL = [2, 3, 4, 4, 5, 3, 2, 2, 3, 4, 5, 4, 3, 2, 3, 4, 2]
YARD_WOB = [0, 1, 2, 2, 1, 0, 1, 3, 2, 1, 0, 0, 1, 2]


def front(z):
    return 51 + FRONT_WOB[(z - 8) % len(FRONT_WOB)]


def rubble_mask(x, z):
    if 12 <= x <= 76 and 8 <= z <= 52:
        court = 26 <= x <= 62 and 22 <= z <= 38
        if court:
            return x > 62 - SPILL[z - 22]  # mountain part, not the 1-block fringe
        return x > front(z)  # skip the first column (fringe)
    if 1 <= x <= 87 and -7 <= z <= 61:
        lim = 58 + YARD_WOB[(z + 7) % 14] if z < 8 else 57 + YARD_WOB[(z * 3) % 14] if z > 52 else 77
        return x > lim
    return False


def report():
    spawn_a = [node_at(x, z, 0) for x, z in [(40, 10), (42, 11), (44, 10), (46, 11), (48, 10), (44, 12)]]
    spawn_b = [node_at(x, z, 0) for x, z in [(19, 49), (21, 50), (23, 49), (25, 50), (27, 49), (23, 51)]]
    print("spawn A nodes", spawn_a)
    print("spawn B nodes", spawn_b)
    reach, parent = bfs([n for n in spawn_a if n])
    print("reachable nodes from A:", len(reach))
    print("B spawns reachable from A:", all(n in reach for n in spawn_b if n))

    bad = sorted(n for n in reach if rubble_mask(n[0], n[1]) and n[2] >= 1.6)
    print("ON RUBBLE (reachable, mask, feet>=1.6):", len(bad))
    for n in bad[:30]:
        print("   ", n, "path tail:", path(parent, n)[-6:])
    out = sorted(n for n in reach if not (0 <= n[0] <= 88 and -8 <= n[1] <= 62))
    print("OUTSIDE FENCE:", len(out), out[:10])
    roof = sorted(n for n in reach if n[2] >= 9.5)
    print("ROOF/HIGH (feet>=9.5):", len(roof), roof[:20])
    eastmost = {}
    for x, z, h in reach:
        if h >= -0.5:
            eastmost[z] = max(eastmost.get(z, -99), x)
    print("east-most reachable x per z:", [(z, eastmost[z]) for z in sorted(eastmost)])
    # rubble edge: reachable nodes adjacent to mask, their height vs neighbour surface
    steps = Counter()
    for x, z, h in reach:
        for dx, dz in DIRS:
            nx, nz = x + dx, z + dz
            if rubble_mask(nx, nz) and not rubble_mask(x, z):
                hs = surf.get((nx, nz), [])
                if hs:
                    steps[round(min(s for s in hs if s >= h - 0.01) - h if any(s >= h - 0.01 for s in hs) else -1, 2)] += 1
    print("step from reachable floor up to adjacent rubble (min over surfaces above):", sorted(steps.items()))

    # pit
    PIT_X, PIT_Z = 55, 30
    home = node_at(PIT_X, PIT_Z, -6)
    print("tenant home node", home, "reachable from A:", home in reach)
    slope = set()
    for sx, sz in [(53, 29), (52, 28), (51, 27), (50, 26), (49, 25)]:
        slope.add((sx, sz)); slope.add((sx, sz + 1))
    pit_reach, pp = bfs([home], blocked=frozenset(slope))
    print("pit without slope: max feet", max(h for _, _, h in pit_reach), "nodes", len(pit_reach))
    esc = [n for n in pit_reach if n[2] > -1.5]
    print("  escape nodes without slope:", esc[:10])
    if esc:
        print("  path:", path(pp, esc[0]))
    pr, ppp = bfs([home])
    top = [n for n in pr if n[2] >= -0.01]
    print("pit with slope reaches courtyard:", bool(top))
    pit_nodes = [n for n in reach if n[2] <= -5 and 48 <= n[0] <= 62 and 22 <= n[1] <= 38]
    print("pit floor nodes reachable from A:", len(pit_nodes))
    # walls of pit: is the pit a box? count distinct floor heights and rim shape
    rim = Counter(len(surf[(x, z)]) for x in range(48, 63) for z in range(23, 39))

    # breaches
    def can(a, b, label):
        na, nb = node_at(*a), node_at(*b)
        if not na or not nb:
            print(f"  {label}: node missing {a}->{na} {b}->{nb}")
            return
        r, pa = bfs([na])
        direct = nb in set(neighbours(na)) or any(nb in set(neighbours(m)) for m in neighbours(na))
        print(f"  {label}: reachable={nb in r} short(<=2 steps)={direct}")

    print("breaches (scheme points):")
    can((13, 30, 0), (10, 30, 0), "ambulance hole x12 z28-32 (inside->outside)")
    can((10, 30, 0), (13, 30, 0), "ambulance hole outside->inside")
    can((40, 9, 0), (40, 6, 0), "vestibule N -> north yard")
    can((22, 51, 0), (22, 54, 0), "pharmacy -> front yard")
    can((24, 34, 0), (27, 34, 0), "showers -> courtyard")
    can((33, 20, 0), (33, 23, 0), "lab -> courtyard")
    can((30, 42, 0), (30, 44, 0), "dressing room <-> corridor")
    can((14, 15, 5), (9, 15, 0), "ward 1 floor2 -> outside down")
    can((9, 15, 0), (14, 15, 5), "outside -> ward 1 floor2 (must be False/long)")
    # can you get up into ward 1 directly from the pile?
    n_out = node_at(10, 15, 0)
    r_up, _ = bfs([n_out])
    print("  from outside below ward1, direct climb into x12-14 z14-16 feet 5:",
          [n for n in neighbours(node_at(11, 15, 3) or (11, 15, 3))])
    # loot (stand on the point) and specimen points (stand next to the furniture), from HospitalBuilder.points()
    tape = [(56, -6, 31), (50, 0, 23), (14, 0, 12), (23, 0, 38), (30, 0, 41), (15, 5, 35), (33, 5, 10), (22, 5, 50)]
    loot = [(14, 0, 30), (23, 0, 22), (34, 0, 19), (40, 0, 42), (5, 0, 26), (52, 0, 57), (38, 0, 0), (15, 5, 15),
            (24, 5, 10), (34, 5, 41)]
    ok_loot = [l for l in loot if any((n[0], n[1]) == (l[0], l[2]) and abs(n[2] - l[1]) <= 1 for n in reach)]
    ok_tape = [t for t in tape if any(abs(n[0] - t[0]) + abs(n[1] - t[2]) == 1 and abs(n[2] - t[1]) <= 1 for n in reach)]
    print(f"loot reachable: {len(ok_loot)}/{len(loot)}", [l for l in loot if l not in ok_loot])
    print(f"specimen reachable: {len(ok_tape)}/{len(tape)}", [t for t in tape if t not in ok_tape])
    print("unknown blocks treated full:", unknown.most_common(15))
    print("climbables:", sorted(climb)[:20])
    return reach


if __name__ == "__main__":
    report()
