"""Read block states from an Anvil (1.20.1) world, no extra packages."""
import io
import math
import struct
import sys
import zlib
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from finish_world import read_payload, STRING, COMPOUND  # noqa: E402


def nbt_root(data):
    f = io.BytesIO(data)
    kind = f.read(1)[0]
    read_payload(f, STRING)
    return read_payload(f, kind)


class World:
    def __init__(self, folder):
        self.region = Path(folder) / "region"
        self.chunks = {}

    def _chunk(self, cx, cz):
        key = (cx, cz)
        if key in self.chunks:
            return self.chunks[key]
        rx, rz = cx >> 5, cz >> 5
        path = self.region / f"r.{rx}.{rz}.mca"
        sections = {}
        if path.exists():
            with open(path, "rb") as f:
                idx = (cx & 31) + (cz & 31) * 32
                f.seek(idx * 4)
                loc = struct.unpack(">I", f.read(4))[0]
                off, cnt = loc >> 8, loc & 0xFF
                if off:
                    f.seek(off * 4096)
                    length = struct.unpack(">I", f.read(4))[0]
                    comp = f.read(1)[0]
                    raw = f.read(length - 1)
                    data = zlib.decompress(raw) if comp == 2 else raw
                    root = nbt_root(data)
                    for sec in root["sections"].value[1]:
                        y = sec["Y"].value
                        bs = sec.get("block_states")
                        if not bs:
                            continue
                        bs = bs.value
                        pal = []
                        for p in bs["palette"].value[1]:
                            name = p["Name"].value
                            props = {k: v.value for k, v in p["Properties"].value.items()} if "Properties" in p else {}
                            pal.append((name, props))
                        longs = bs["data"].value if "data" in bs else None
                        sections[y] = (pal, longs)
        self.chunks[key] = sections
        return sections

    def get(self, x, y, z):
        secs = self._chunk(x >> 4, z >> 4)
        s = secs.get(y >> 4)
        if s is None:
            return ("minecraft:air", {})
        pal, longs = s
        if longs is None or len(pal) == 1:
            return pal[0]
        bits = max(4, math.ceil(math.log2(len(pal))))
        per = 64 // bits
        i = ((y & 15) * 16 + (z & 15)) * 16 + (x & 15)
        lng = longs[i // per] & 0xFFFFFFFFFFFFFFFF
        v = (lng >> ((i % per) * bits)) & ((1 << bits) - 1)
        return pal[v]
