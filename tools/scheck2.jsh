import com.wegener.terrain.macro.MacroTerrain;
MacroTerrain.bindSeed(2115L);
// 找大陆内 h>63 且远离边界的点
for (int x = -20000; x < 20000; x += 500) {
    for (int z = -20000; z < 20000; z += 500) {
        double h = MacroTerrain.height(x, z);
        if (h > 63 && h < 90) {  // 低地=大陆内部
            System.out.printf("大陆内部点(%.0f,%.0f): h=%.1f%n", (double)x, (double)z, h);
            // 对比：如果这个点靠近一条碰撞边界，应力穿透应该抬高它
            // 沿方向找最近的边界
            for (int d = 500; d < 6000; d += 500) {
                double h2 = MacroTerrain.height(x + d, z);
                if (h2 > 150) {
                    System.out.printf("  距 %d 格处有高山 h=%.0f → 应力穿透 %d 格外高度 %.1f (=%.0f%%山高)%n",
                        d, h2, d, h, h * 100 / h2);
                    break;
                }
            }
            x = 99999; z = 99999;  // 只找一个
        }
    }
}
/exit
