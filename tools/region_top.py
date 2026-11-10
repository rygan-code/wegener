# 存档俯视图（0080t）：按顶面方块上色，1 像素 = 1 格。用法: python tools/region_top.py <region 目录> <x0> <z0> <边长> <out.png>
import sys
sys.path.insert(0, __import__('os').path.dirname(__file__))
import perched_check as pc
import mca_heights as mh
from PIL import Image

COL = {'water': (40, 90, 200), 'sand': (230, 215, 150), 'red_sand': (200, 120, 60), 'gravel': (140, 140, 140),
       'stone': (120, 120, 120), 'grass_block': (90, 160, 70), 'dirt': (130, 95, 60), 'snow_block': (245, 245, 250),
       'snow': (245, 245, 250), 'ice': (170, 210, 240), 'packed_ice': (150, 190, 230), 'podzol': (110, 80, 50),
       'mud': (90, 80, 70), 'clay': (160, 165, 180), 'terracotta': (160, 100, 70), 'sandstone': (215, 200, 140),
       'snow_layer': (245, 245, 250), 'powder_snow': (240, 240, 250), 'coarse_dirt': (120, 85, 55), 'moss_block': (80, 120, 50),
       'andesite': (130, 130, 130), 'diorite': (190, 190, 190), 'granite': (150, 105, 90), 'tuff': (100, 100, 95), 'calcite': (220, 220, 215),
       # 0080z 群系补充：红树林 / 沼泽 / 恶地色带 / 珊瑚
       'mangrove_leaves': (70, 120, 40), 'mangrove_roots': (90, 70, 45), 'muddy_mangrove_roots': (85, 70, 55), 'mangrove_log': (100, 50, 40),
       'mangrove_propagule': (100, 150, 60), 'lily_pad': (40, 120, 40), 'vine': (60, 110, 40), 'oak_leaves': (60, 120, 40),
       'brown_terracotta': (110, 75, 55), 'light_gray_terracotta': (140, 115, 105), 'orange_terracotta': (165, 85, 40),
       'white_terracotta': (210, 180, 160), 'yellow_terracotta': (185, 135, 35), 'red_terracotta': (145, 60, 45), 'dead_bush': (150, 120, 70),
       'tube_coral_block': (50, 80, 210), 'brain_coral_block': (200, 90, 160), 'bubble_coral_block': (165, 30, 160),
       'fire_coral_block': (165, 35, 40), 'horn_coral_block': (215, 200, 65),
       # 0082 火山
       'basalt': (80, 80, 88), 'blackstone': (42, 36, 44), 'magma_block': (160, 70, 25), 'lava': (235, 110, 20), 'obsidian': (25, 15, 40)}


def main():
    reg, x0, z0, n, out = sys.argv[1], int(sys.argv[2]), int(sys.argv[3]), int(sys.argv[4]), sys.argv[5]
    w = pc.World(reg)
    im = Image.new('RGB', (n, n))
    for j in range(n):
        for i in range(n):
            x, z = x0 + i, z0 + j
            try:
                s, _ = w.heights(x, z)
            except Exception:
                continue
            y = s - 1
            while y > mh.MIN_Y and pc.passable(w.block(x, y, z)):
                y -= 1
            b = w.block(x, y, z)
            if b == 'light':   # 0098 热泉/阶地的含水光源方块 = 热水
                b = 'water'
            c = COL.get(b)
            if c is None:
                c = (60, 120, 50) if b.endswith('leaves') or b.endswith('log') else (180, 0, 180)
            if b == 'water':   # 水深着色
                d = 0
                while d < 12 and w.block(x, y - d - 1, z) in pc.WET:
                    d += 1
                c = (40, 90 + 8 * (12 - d), 200)
            im.putpixel((i, j), c)
    im.save(out)


if __name__ == '__main__':
    main()
