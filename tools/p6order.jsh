// 0063m 合并逻辑的查询序无关性检查（P6）：同窗格三种求解顺序，终态逐格比对
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.climate.MacroClimate;
import com.wegener.hydro.MacroHydro;

int X0 = 14, X1 = 27, Z0 = -2, Z1 = 10;   // 出流级联区
var orderA = new java.util.ArrayList<int[]>();
for (int z = Z0; z <= Z1; z++) for (int x = X0; x <= X1; x++) orderA.add(new int[]{x, z});
var orderB = new java.util.ArrayList<int[]>(orderA);
java.util.Collections.reverse(orderB);
var orderC = new java.util.ArrayList<int[]>(orderA);
java.util.Collections.shuffle(orderC, new java.util.Random(7));

java.util.function.Consumer<java.util.List<int[]>> run = (order) -> {
    MacroTerrain.bindSeed(2115L); MacroClimate.bindSeed(2115L); MacroHydro.bindSeed(2115L);
    var out = new java.util.TreeMap<Long, String>();
    for (int[] c : order) {
        double[] ci = MacroHydro.cellInfo(c[0] * 512 + 256, c[1] * 512 + 256);
        long k = ((long) c[1] << 32) ^ (c[0] & 0xFFFFFFFFL);
        out.put(k, String.format("%.2f/%d/%d/%d/%d", ci[2], (int) ci[0], (int) ci[3], (int) ci[4], (int) ci[5]));
    }
    System.out.println("P6CACHE " + out);
};
run.accept(orderA);
var a = new java.util.TreeMap<Long, String>();
{ MacroTerrain.bindSeed(2115L); MacroClimate.bindSeed(2115L); MacroHydro.bindSeed(2115L);
  for (int[] c : orderA) { double[] ci = MacroHydro.cellInfo(c[0]*512+256, c[1]*512+256);
    a.put(((long)c[1]<<32)^(c[0]&0xFFFFFFFFL), String.format("%.2f/%d/%d/%d/%d", ci[2],(int)ci[0],(int)ci[3],(int)ci[4],(int)ci[5])); } }
var b = new java.util.TreeMap<Long, String>();
{ MacroTerrain.bindSeed(2115L); MacroClimate.bindSeed(2115L); MacroHydro.bindSeed(2115L);
  for (int[] c : orderB) { double[] ci = MacroHydro.cellInfo(c[0]*512+256, c[1]*512+256);
    b.put(((long)c[1]<<32)^(c[0]&0xFFFFFFFFL), String.format("%.2f/%d/%d/%d/%d", ci[2],(int)ci[0],(int)ci[3],(int)ci[4],(int)ci[5])); } }
var cc = new java.util.TreeMap<Long, String>();
{ MacroTerrain.bindSeed(2115L); MacroClimate.bindSeed(2115L); MacroHydro.bindSeed(2115L);
  for (int[] c : orderC) { double[] ci = MacroHydro.cellInfo(c[0]*512+256, c[1]*512+256);
    cc.put(((long)c[1]<<32)^(c[0]&0xFFFFFFFFL), String.format("%.2f/%d/%d/%d/%d", ci[2],(int)ci[0],(int)ci[3],(int)ci[4],(int)ci[5])); } }
int diffAB = 0, diffAC = 0;
for (var e : a.entrySet()) {
    if (!b.get(e.getKey()).equals(e.getValue())) diffAB++;
    if (!cc.get(e.getKey()).equals(e.getValue())) diffAC++;
}
System.out.printf("序无关性: 正序vs倒序 差异格=%d, 正序vs乱序 差异格=%d（共 %d 格）%n", diffAB, diffAC, a.size());
/exit
