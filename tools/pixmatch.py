# 游戏内 /wegener map 导出图 vs 离线 MacroTerrain 同窗口二值图 的像素对拍（验收工具）
# 用法: python tools/pixmatch.py <height-png> <offline-binary-png>
# 判定（显式无歧义）：游戏图"蓝通道占优"=海，否则=陆；离线图"白"=陆。
# 输出：混淆矩阵、双方陆地占比、逐像素一致率。一致率 >=99% 判 PASS。
import sys
from PIL import Image

def main():
    game_p, off_p = sys.argv[1], sys.argv[2]
    a = Image.open(game_p).convert('RGB')
    b = Image.open(off_p).convert('RGB')
    assert a.size == b.size, f'尺寸不一致: {a.size} vs {b.size}'
    both_sea = g_sea_o_land = g_land_o_sea = both_land = 0
    for j in range(a.size[1]):
        for i in range(a.size[0]):
            r, g, bl = a.getpixel((i, j))
            game_sea = bl > g and bl > r          # 蓝主=海（含岸线/等高线暗化像素）
            off_land = b.getpixel((i, j))[0] > 128  # 白=陆
            if game_sea and off_land: g_sea_o_land += 1
            elif game_sea: both_sea += 1
            elif off_land: both_land += 1
            else: g_land_o_sea += 1
    total = a.size[0] * a.size[1]
    game_land = 100.0 * (both_land + g_land_o_sea) / total
    off_land = 100.0 * (both_land + g_sea_o_land) / total
    match = 100.0 * (both_sea + both_land) / total
    print(f'游戏内陆地 {game_land:.2f}% | 离线陆地 {off_land:.2f}% | 差 {abs(game_land - off_land):.2f}pp')
    print(f'双海 {both_sea} | 双陆 {both_land} | 游戏海-离线陆 {g_sea_o_land} | 游戏陆-离线海 {g_land_o_sea}')
    print(f'像素一致率 {match:.2f}%  [{"PASS" if match >= 99.0 else "FAIL"}]')

if __name__ == '__main__':
    main()
