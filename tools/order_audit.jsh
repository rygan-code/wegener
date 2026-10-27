// 0065 W5 跨序审计：级联窗全精度双序（栅格序 vs 区块序）比对 + 同序重放（缓存淘汰）
// 用法: jshell --class-path build/classes/java/main tools/order_audit.jsh
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.climate.MacroClimate;
import com.wegener.hydro.MacroHydro;
import com.wegener.erosion.MacroErosion;

long SEED = 2115L;
int X0 = 14, X1 = 27, Z0 = -2, Z1 = 10;   // 出流级联区（0063m 已知序脆弱簇）
java.util.function.BiFunction<java.util.List<int[]>, String, java.util.Map<Long,String>> run = (order, tag) -> {
    MacroTerrain.bindSeed(SEED); MacroClimate.bindSeed(SEED); MacroHydro.bindSeed(SEED); MacroErosion.bindSeed(SEED);
    var out = new java.util.TreeMap<Long,String>();
    for (int[] c : order) {
        double[] ci = MacroHydro.cellInfo(c[0] * 512 + 256, c[1] * 512 + 256);
        out.put(((long) c[1] << 32) ^ (c[0] & 0xFFFFFFFFL),
            String.format("%.2f/%d/%d/%d/%d/%d", ci[2], (int) ci[0], (int) ci[3], (int) ci[4], (int) ci[5], (int) ci[6]));
        // 全精度地形（列级，4 步采样每格内 4×4）
        for (int sz = 0; sz < 4; sz++) for (int sx = 0; sx < 4; sx++)
            MacroErosion.finalHeight(c[0] * 512 + sx * 128 + 64, c[1] * 512 + sz * 128 + 64);
    }
    return out;
};
var raster = new java.util.ArrayList<int[]>();
for (int z = Z0; z <= Z1; z++) for (int x = X0; x <= X1; x++) raster.add(new int[]{x, z});
// 区块序：16×16 区块小方格内栅格、方块间行优先（模拟游戏区块生成序）
var chunkOrder = new java.util.ArrayList<int[]>();
for (int cz = Z0; cz <= Z1; cz++) for (int cx = X0; cx <= X1; cx++) chunkOrder.add(new int[]{cx, cz});
chunkOrder.sort((a, b) -> {
    int ax = (a[0] + 64) / 8, az = (a[1] + 64) / 8, bx = (b[0] + 64) / 8, bz = (b[1] + 64) / 8;
    if (ax != bx) return ax - bx;   // 8 格小方格（≈区块簇）行优先
    if (az != bz) return az - bz;
    return (a[1] - b[1]) != 0 ? a[1] - b[1] : a[0] - b[0];
});
var A = run.apply(raster, "raster");
var B = run.apply(chunkOrder, "chunk");
int cellDiff = 0, terDiff = 0;
for (var e : A.entrySet()) if (!B.get(e.getKey()).equals(e.getValue())) cellDiff++;
// 地形全精度：重跑两序采地形值
java.util.function.Function<java.util.List<int[]>, java.util.Map<Long,Double>> ter = (order) -> {
    MacroTerrain.bindSeed(SEED); MacroClimate.bindSeed(SEED); MacroHydro.bindSeed(SEED); MacroErosion.bindSeed(SEED);
    var m = new java.util.TreeMap<Long,Double>();
    for (int[] c : order) for (int sz = 0; sz < 4; sz++) for (int sx = 0; sx < 4; sx++) {
        double x = c[0] * 512 + sx * 128 + 64, z = c[1] * 512 + sz * 128 + 64;
        m.put(((long)(int)(z * 4) << 32) ^ ((long)(int)(x * 4) & 0xFFFFFFFFL), MacroErosion.finalHeight(x, z));
    }
    return m;
};
var TA = ter.apply(raster);
var TB = ter.apply(chunkOrder);
double maxDelta = 0; int terN = 0;
for (var e : TA.entrySet()) {
    Double o = TB.get(e.getKey());
    if (o == null) { terDiff++; continue; }
    double d = Math.abs(o - e.getValue());
    if (d > 1e-9) { terDiff++; maxDelta = Math.max(maxDelta, d); }
}
// 同序重放（淘汰后）：再跑一次栅格序，逐值等于首跑
var A2 = run.apply(raster, "replay");
int replayDiff = 0;
for (var e : A.entrySet()) if (!A2.get(e.getKey()).equals(e.getValue())) replayDiff++;
// 0065 补强：倒序/随机序（0063m 曾测 20/182 差异的两个序）
var oRev = new java.util.ArrayList<int[]>(raster); java.util.Collections.reverse(oRev);
var oRnd = new java.util.ArrayList<int[]>(raster); java.util.Collections.shuffle(oRnd, new java.util.Random(7));
var C = run.apply(oRev, "rev");
var D = run.apply(oRnd, "rnd");
int revDiff = 0, rndDiff = 0;
for (var e : A.entrySet()) {
    if (!C.get(e.getKey()).equals(e.getValue())) revDiff++;
    if (!D.get(e.getKey()).equals(e.getValue())) rndDiff++;
}
System.out.printf("跨序审计（级联簇 %d 格 + %d 地形采样）: 区块序格差=%d 地形差=%d 最大地形差=%.2f%n",
    A.size(), TA.size(), cellDiff, terDiff, maxDelta);
System.out.printf("  倒序格差=%d 随机序格差=%d（0063m 基线 20/182）%n", revDiff, rndDiff);
System.out.printf("同序重放（含缓存全清重建）: 差异格=%d（须=0）%n", replayDiff);
/exit
