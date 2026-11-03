# 读取存档区域文件（.mca）里的区块高度图，导出逐列高度表（0080f 游戏实测用）。
# 用法: python tools/mca_heights.py <world/region 目录> <x0> <z0> <x1> <z1> <输出.csv>
#   坐标为方块坐标（含端点）；输出 CSV 列：x,z,surface,floor（均为"最高非空方块之上一格"的 y，与 Heightmap 语义一致）
#   surface = WORLD_SURFACE（含水）；floor = OCEAN_FLOOR（最高的阻挡运动的实心方块）。两者之差 > 0 即该列有水。
# 只用标准库：区域文件头 4 KiB 偏移表 + zlib 压缩的 NBT；高度图按 1.21 打包（不跨 long）。
import os
import struct
import sys
import zlib

MIN_Y = -64          # wegener:overworld_tall 的 min_y
HEIGHT = 576         # 世界高度 → 高度图位宽 ceil(log2(577)) = 10


def read_nbt(buf, pos, tag_type):
    """读一个指定类型的 NBT 负载，返回 (值, 新位置)。只实现本工具需要的类型。"""
    if tag_type == 1:   # byte
        return buf[pos], pos + 1
    if tag_type == 2:   # short
        return struct.unpack_from('>h', buf, pos)[0], pos + 2
    if tag_type == 3:   # int
        return struct.unpack_from('>i', buf, pos)[0], pos + 4
    if tag_type == 4:   # long
        return struct.unpack_from('>q', buf, pos)[0], pos + 8
    if tag_type == 5:   # float
        return struct.unpack_from('>f', buf, pos)[0], pos + 4
    if tag_type == 6:   # double
        return struct.unpack_from('>d', buf, pos)[0], pos + 8
    if tag_type == 7:   # byte array
        n = struct.unpack_from('>i', buf, pos)[0]
        return buf[pos + 4:pos + 4 + n], pos + 4 + n
    if tag_type == 8:   # string
        n = struct.unpack_from('>H', buf, pos)[0]
        return buf[pos + 2:pos + 2 + n].decode('utf-8', 'replace'), pos + 2 + n
    if tag_type == 9:   # list
        et = buf[pos]
        n = struct.unpack_from('>i', buf, pos + 1)[0]
        pos += 5
        out = []
        for _ in range(n):
            v, pos = read_nbt(buf, pos, et)
            out.append(v)
        return out, pos
    if tag_type == 10:  # compound
        out = {}
        while True:
            t = buf[pos]
            pos += 1
            if t == 0:
                return out, pos
            n = struct.unpack_from('>H', buf, pos)[0]
            name = buf[pos + 2:pos + 2 + n].decode('utf-8', 'replace')
            pos += 2 + n
            v, pos = read_nbt(buf, pos, t)
            out[name] = v
    if tag_type == 11:  # int array
        n = struct.unpack_from('>i', buf, pos)[0]
        return list(struct.unpack_from('>%di' % n, buf, pos + 4)), pos + 4 + 4 * n
    if tag_type == 12:  # long array
        n = struct.unpack_from('>i', buf, pos)[0]
        return list(struct.unpack_from('>%dq' % n, buf, pos + 4)), pos + 4 + 8 * n
    raise ValueError('未知 NBT 类型 %d' % tag_type)


def unpack_heightmap(longs):
    bits = (HEIGHT).bit_length()   # 577 需 10 位
    per = 64 // bits
    mask = (1 << bits) - 1
    vals = []
    for i in range(256):
        word = longs[i // per] & 0xFFFFFFFFFFFFFFFF
        vals.append((word >> ((i % per) * bits)) & mask)
    return vals   # 值 = 顶面 y − MIN_Y


def chunk_heights(region_dir, cx, cz):
    rx, rz = cx >> 5, cz >> 5
    path = os.path.join(region_dir, 'r.%d.%d.mca' % (rx, rz))
    if not os.path.exists(path):
        return None
    with open(path, 'rb') as f:
        data = f.read()
    idx = 4 * ((cx & 31) + (cz & 31) * 32)
    loc = struct.unpack_from('>I', data, idx)[0]
    off, cnt = loc >> 8, loc & 0xFF
    if off == 0 or cnt == 0:
        return None
    start = off * 4096
    length = struct.unpack_from('>I', data, start)[0]
    comp = data[start + 4]
    raw = data[start + 5:start + 4 + length]
    if comp == 2:
        buf = zlib.decompress(raw)
    elif comp == 1:
        import gzip
        buf = gzip.decompress(raw)
    else:
        raise ValueError('未支持的压缩 %d' % comp)
    # 根：compound（类型 10 + 空名）
    assert buf[0] == 10
    n = struct.unpack_from('>H', buf, 1)[0]
    root, _ = read_nbt(buf, 3 + n, 10)
    if root.get('Status') not in ('minecraft:full', 'full'):
        return None
    hm = root.get('Heightmaps', {})
    if 'WORLD_SURFACE' not in hm or 'OCEAN_FLOOR' not in hm:
        return None
    return unpack_heightmap(hm['WORLD_SURFACE']), unpack_heightmap(hm['OCEAN_FLOOR'])


def main():
    region_dir = sys.argv[1]
    x0, z0, x1, z1 = map(int, sys.argv[2:6])
    out = sys.argv[6]
    cache = {}
    rows = 0
    missing = 0
    with open(out, 'w', encoding='utf-8') as f:
        f.write('x,z,surface,floor\n')
        for z in range(z0, z1 + 1):
            for x in range(x0, x1 + 1):
                ck = (x >> 4, z >> 4)
                if ck not in cache:
                    cache[ck] = chunk_heights(region_dir, ck[0], ck[1])
                h = cache[ck]
                if h is None:
                    missing += 1
                    continue
                i = (x & 15) + (z & 15) * 16
                f.write('%d,%d,%d,%d\n' % (x, z, h[0][i] + MIN_Y, h[1][i] + MIN_Y))
                rows += 1
    print('导出 %d 列，缺失（区块未生成/未完成）%d 列 → %s' % (rows, missing, out))


if __name__ == '__main__':
    main()
