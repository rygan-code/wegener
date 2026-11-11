# 悬空水检查（0080h 游戏实测用）：读存档区域文件的真实方块，统计"水面高于相邻无水列地面"的水列。
# 用法: python tools/perched_check.py <world/region 目录> <x0> <z0> <x1> <z1>
# 判定：从 WORLD_SURFACE 往下扫（跳过空气/树叶/植物——不用 OCEAN_FLOOR 高度图，树叶算阻挡会把林下的水和地面盖住），
#       本列最高含水方块（水/海草/海带/气泡柱）之上一格 = 水面 s；四邻中某列整列无含水方块、其实心顶面之上一格 f < s，
#       且该邻列在 s−1 高度不是含水方块 → 水会向干地溢流（悬空水）。水→水台阶（相邻水列水面低）不计。
# 分类：悬空的若是流动水，且 16 格（曼哈顿；流动水从泉下的瀑布再漫开可达十几格）内、高处有"原版泉"（单个水源、六面中至少五面是实心方块，即 spring_water 地物
#       在崖壁里开的泉眼）→ 记为原版泉水瀑布，单列，不计入河湖悬空水。
#       0080n：水列 6 格内有海平面以上的浮冰块（packed_ice / blue_ice，原版 iceberg 地物）→ 记为原版冰山，单列（实测：冰海上
#       冰山边的水落在海冰 y62 之上一格，离线水文在该处无水）。
import os
import struct
import sys
import zlib

sys.path.insert(0, os.path.dirname(__file__))
import mca_heights as m   # noqa: E402

WET = {'water', 'seagrass', 'tall_seagrass', 'kelp', 'kelp_plant', 'bubble_column', 'light'}   # light：0098 热泉/阶地的含水光源方块（不冻的热水）
# 不算地面、也不挡视线的方块（地表植物、树叶、空气）
PLANTS = {'air', 'cave_air', 'short_grass', 'tall_grass', 'fern', 'large_fern', 'vine', 'dead_bush', 'snow',
          'sweet_berry_bush', 'sugar_cane', 'lily_pad', 'moss_carpet', 'pink_petals', 'glow_lichen', 'cocoa'}
FLOWERS = ('dandelion', 'poppy', 'orchid', 'allium', 'azure_bluet', 'tulip', 'oxeye_daisy', 'cornflower',
           'lily_of_the_valley', 'sunflower', 'lilac', 'rose_bush', 'peony', 'mushroom', 'sapling')


def passable(name):
    return name in PLANTS or name.endswith('_leaves') or name.endswith(FLOWERS)


# 0095 水能漫进去（被水冲掉/替换）的方块：空气与非树叶植物。树叶、原木、冰、其余实心方块都挡水
ICE = {'ice', 'packed_ice', 'blue_ice', 'frosted_ice'}


def floodable(name):
    # 雪层（snow）不被水冲掉、挡水（实测存档：溪水与同高雪层相邻数分钟不流入）
    return name in ('air', 'cave_air') or (name in PLANTS and name not in ('air', 'snow')) or name.endswith(FLOWERS)


class World:
    def __init__(self, region_dir):
        self.region_dir = region_dir
        self.cache = {}

    def root(self, cx, cz):
        key = (cx, cz)
        if key in self.cache:
            return self.cache[key]
        path = os.path.join(self.region_dir, 'r.%d.%d.mca' % (cx >> 5, cz >> 5))
        data = open(path, 'rb').read()
        loc = struct.unpack_from('>I', data, 4 * ((cx & 31) + (cz & 31) * 32))[0]
        off = loc >> 8
        start = off * 4096
        length = struct.unpack_from('>I', data, start)[0]
        buf = zlib.decompress(data[start + 5:start + 4 + length])
        n = struct.unpack_from('>H', buf, 1)[0]
        r = m.read_nbt(buf, 3 + n, 10)[0]
        self.cache[key] = r
        return r

    def state(self, x, y, z):
        r = self.root(x >> 4, z >> 4)
        for sec in r['sections']:
            if (sec['Y'] - 256 if sec['Y'] > 127 else sec['Y']) != y >> 4:   # 分段 Y 是有符号字节（y<0 的段存成 252–255）
                continue
            bs = sec['block_states']
            pal = bs['palette']
            if 'data' not in bs:
                return pal[0]
            bits = max(4, (len(pal) - 1).bit_length())
            per = 64 // bits
            idx = ((y & 15) * 16 + (z & 15)) * 16 + (x & 15)
            w = bs['data'][idx // per] & 0xFFFFFFFFFFFFFFFF
            return pal[(w >> ((idx % per) * bits)) & ((1 << bits) - 1)]
        return {'Name': 'minecraft:air'}

    def is_source(self, x, y, z):
        st = self.state(x, y, z)
        return st['Name'] == 'minecraft:water' and st.get('Properties', {}).get('level') == '0'

    def is_spring(self, x, y, z):
        """原版泉眼：单个水源，六面至少五面是实心（非空气、非水），且同高 2 格内没有别的水源（0080t：寒带河面结冰后，
        冰算实心，河里的水源也满足"五面实心"，河的跌水漫岸被误记成泉水瀑布）。"""
        if not self.is_source(x, y, z):
            return False
        for dz in range(-2, 3):
            for dx in range(-2, 3):
                if (dx or dz) and self.is_source(x + dx, y, z + dz):
                    return False
        solid = 0
        for dx, dy, dz in ((1, 0, 0), (-1, 0, 0), (0, 1, 0), (0, -1, 0), (0, 0, 1), (0, 0, -1)):
            n = self.block(x + dx, y + dy, z + dz)
            if n != 'air' and n not in WET:
                solid += 1
        return solid >= 5

    def near_spring(self, x, s, z, r=16):
        for dz in range(-r, r + 1):
            rem = r - abs(dz)
            for dx in range(-rem, rem + 1):
                for y in range(s - 1, s + 24):
                    try:
                        if self.is_spring(x + dx, y, z + dz):
                            return True
                    except (OSError, struct.error, zlib.error, KeyError):
                        pass
        return False

    def upstream_spring(self, x, y, z, rad=64, cap=4000):
        """0095 沿相连的水往上游搜（水平 + 向上，含流动水），找到原版泉眼即 True——流水顺高崖淌出几十格，原按 16 格半径判不到。"""
        from collections import deque
        seen = {(x, y, z)}
        q = deque([(x, y, z)])
        while q and len(seen) < cap:
            cx, cy, cz = q.popleft()
            try:
                if self.is_source(cx, cy, cz):
                    if self.is_spring(cx, cy, cz):
                        return True
                    continue   # 别的水源（河湖）——不再沿它扩展
                for dx, dy, dz in ((1, 0, 0), (-1, 0, 0), (0, 0, 1), (0, 0, -1), (0, 1, 0)):
                    nx, ny, nz = cx + dx, cy + dy, cz + dz
                    if (nx, ny, nz) in seen or abs(nx - x) > rad or abs(nz - z) > rad:
                        continue
                    if self.block(nx, ny, nz) == 'water':
                        seen.add((nx, ny, nz))
                        q.append((nx, ny, nz))
            except (OSError, struct.error, zlib.error, KeyError):
                pass
        return False

    def upstream_fall(self, x, y, z, rad=48, cap=3000):
        """0113 瀑布/跌水：沿相连的水往上游搜（水平 + 向上），找到高出起点 3 格以上的水源（河水从谷缘倾泻而下）即 True。"""
        from collections import deque
        seen = {(x, y, z)}
        q = deque([(x, y, z)])
        while q and len(seen) < cap:
            cx, cy, cz = q.popleft()
            try:
                if cy >= y + 3 and self.is_source(cx, cy, cz):
                    return True
                for dx, dy, dz in ((1, 0, 0), (-1, 0, 0), (0, 0, 1), (0, 0, -1), (0, 1, 0)):
                    nx, ny, nz = cx + dx, cy + dy, cz + dz
                    if (nx, ny, nz) in seen or abs(nx - x) > rad or abs(nz - z) > rad:
                        continue
                    if self.block(nx, ny, nz) == 'water':
                        seen.add((nx, ny, nz))
                        q.append((nx, ny, nz))
            except (OSError, struct.error, zlib.error, KeyError):
                pass
        return False

    def near_iceberg(self, x, z, r=6):
        for dz in range(-r, r + 1):
            for dx in range(-r, r + 1):
                for y in range(63, 72):
                    try:
                        if self.block(x + dx, y, z + dz) in ('packed_ice', 'blue_ice'):
                            return True
                    except (OSError, struct.error, zlib.error, KeyError):
                        pass
        return False

    def block(self, x, y, z):
        r = self.root(x >> 4, z >> 4)
        for sec in r['sections']:
            if (sec['Y'] - 256 if sec['Y'] > 127 else sec['Y']) != y >> 4:   # 分段 Y 是有符号字节（y<0 的段存成 252–255）
                continue
            bs = sec['block_states']
            pal = bs['palette']
            if 'data' not in bs:
                return pal[0]['Name'].replace('minecraft:', '')
            bits = max(4, (len(pal) - 1).bit_length())
            per = 64 // bits
            idx = ((y & 15) * 16 + (z & 15)) * 16 + (x & 15)
            w = bs['data'][idx // per] & 0xFFFFFFFFFFFFFFFF
            return pal[(w >> ((idx % per) * bits)) & ((1 << bits) - 1)]['Name'].replace('minecraft:', '')
        return 'air'

    def heights(self, x, z):
        h = m.chunk_heights(self.region_dir, x >> 4, z >> 4)
        i = (x & 15) + (z & 15) * 16
        return h[0][i] + m.MIN_Y, h[1][i] + m.MIN_Y


def main():
    region = sys.argv[1]
    x0, z0, x1, z1 = map(int, sys.argv[2:6])
    w = World(region)
    hcache = {}

    def hs(x, z):
        k = (x >> 4, z >> 4)
        if k not in hcache:
            hcache[k] = m.chunk_heights(region, k[0], k[1])
        h = hcache[k]
        if h is None:
            return None
        i = (x & 15) + (z & 15) * 16
        return h[0][i] + m.MIN_Y, h[1][i] + m.MIN_Y

    water = {}
    floor = {}
    frozen = {}
    for z in range(z0, z1 + 1):
        for x in range(x0, x1 + 1):
            h = hs(x, z)
            if h is None:
                continue
            s, _ = h
            # 0080k：不用 OCEAN_FLOOR 高度图当地面——树叶算"阻挡运动"，林下的水和地面都会被它盖住（实测林中小溪漏检 ~27%）。
            # 从 WORLD_SURFACE 往下扫：跳过空气/树叶/植物，遇到含水方块记水面，再往下到第一块实心方块记地面
            y = s - 1
            while y > m.MIN_Y and passable(w.block(x, y, z)):
                y -= 1
            if w.block(x, y, z) in ICE:   # 0095 冻住的水面：冰下的水与冰面同算水体（冰面 = 水面）
                frozen[(x, z)] = y + 1
            if w.block(x, y, z) in WET:
                water[(x, z)] = y + 1
                while y > m.MIN_Y and (w.block(x, y, z) in WET or passable(w.block(x, y, z))):
                    y -= 1
            floor[(x, z)] = y + 1
    bad = []
    for (x, z), s in water.items():
        for dx, dz in ((1, 0), (-1, 0), (0, 1), (0, -1)):
            n = (x + dx, z + dz)
            if n not in floor or n in water or n in frozen or floor[n] >= s:
                continue
            nst = w.state(n[0], s - 1, n[1])
            nb = nst['Name'].replace('minecraft:', '')
            if nb in WET:
                continue
            # 0095 邻格在水面高度挡水（树叶/原木/实心）、结冰（下一级台阶冻成冰）、含水方块（红树林叶、珊瑚扇等本身带水）→ 不外溢
            if nb in ICE or nst.get('Properties', {}).get('waterlogged') == 'true' or not floodable(nb):
                continue
            bad.append(((x, z), s, n, floor[n]))
            break
    spring = []
    berg = []
    river = []
    fall = []
    for b in bad:
        (x, z), s = b[0], b[1]
        top = w.state(x, s - 1, z)
        flowing = top['Name'] == 'minecraft:water' and top.get('Properties', {}).get('level') != '0'
        if flowing and (w.upstream_spring(x, s - 1, z) or w.near_spring(x, s, z)):
            spring.append(b)
        elif w.near_iceberg(x, z):
            berg.append(b)
        elif flowing and w.upstream_fall(x, s - 1, z):
            fall.append(b)
        else:
            river.append(b)
    print('列 %d，有水列 %d，悬空水列 %d（河湖 %d，原版泉水瀑布 %d，原版冰山 %d，河流瀑布 %d）'
          % (len(floor), len(water), len(bad), len(river), len(spring), len(berg), len(fall)))
    for b in (river if 'all' in sys.argv[6:] else river[:10]):   # 第 7 个参数 all：列出全部（与离线水体逐列比对用）
        print('   河湖', b)
    for b in spring[:3]:
        print('   泉', b)


if __name__ == '__main__':
    main()
