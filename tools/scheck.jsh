import com.wegener.terrain.macro.MacroTerrain;
import java.lang.reflect.*;
MacroTerrain.bindSeed(2115L);
Method m = MacroTerrain.class.getDeclaredMethod("plateAt", long.class, double.class, double.class);
m.setAccessible(true);
Method w = MacroTerrain.class.getDeclaredMethod("warpPlateSmooth", long.class, double.class, double.class);
w.setAccessible(true);
// 测几个远板内点
double[][] tests = {{8000, 8000}, {12000, 5000}, {-8000, -8000}, {500, 500}};
for (double[] t : tests) {
    double[] pw = (double[]) w.invoke(null, 2115L, t[0], t[1]);
    Object hit = m.invoke(null, 2115L, pw[0], pw[1]);
    Field fd = hit.getClass().getDeclaredField("faultDist"); fd.setAccessible(true);
    Field pass = hit.getClass().getDeclaredField("passive"); pass.setAccessible(true);
    Field tm = hit.getClass().getDeclaredField("tm"); tm.setAccessible(true);
    double h = MacroTerrain.height(t[0], t[1]);
    System.out.printf("(%.0f,%.0f): faultDist=%.0f tm=%.3f passive=%s h=%.1f%n",
        t[0], t[1], fd.getDouble(hit), tm.getDouble(hit), pass.getBoolean(hit), h);
}
/exit
