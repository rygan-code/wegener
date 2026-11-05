// 热路径性能基准（0080s）：游戏同取样点（方块角）、每块 256 列最终地形 + 灌水 + 16 次群系分类。
// ① 稳态探索：32×32 区块按螺旋向外逐块生成（模拟玩家边走边加载），报热身后 768 块；② 完全热：棋盘格先算一半、计时另一半。
// 编译运行：javac -cp build/classes/java/main -d <out> tools/HotPerf.java && java -cp build/classes/java/main:<out> com.wegener.hydro.HotPerf
package com.wegener.hydro;
import com.wegener.terrain.macro.MacroTerrain; import com.wegener.climate.MacroClimate; import com.wegener.erosion.MacroErosion; import com.wegener.worldgen.WaterFill;
import java.util.*;
public class HotPerf {
 static void chunk(int cx,int cz){ int bx=cx*16, bz=cz*16; for(int lz=0;lz<16;lz++)for(int lx=0;lx<16;lx++){ int x=bx+lx, z=bz+lz; MacroErosion.finalHeight(x,z); WaterFill.top(x,z);} for(int qz=0;qz<4;qz++)for(int qx=0;qx<4;qx++) MacroClimate.classify(bx+qx*4,bz+qz*4); }
 static void bind(long s){ MacroTerrain.bindSeed(s); MacroClimate.bindSeed(s); MacroHydro.bindSeed(s); MacroErosion.bindSeed(s); }
 static String stats(List<Double> t){ List<Double> s=new ArrayList<>(t); Collections.sort(s); double m=0; for(double v:s) m+=v; return String.format("均值 %.2f  中位 %.2f  P95 %.2f ms/chunk（%d 块）", m/s.size(), s.get(s.size()/2), s.get((int)(s.size()*0.95)), s.size()); }
 public static void main(String[] a){ long seed=2115; int N=32; String[] names={"平原河网","内陆山区","海岸湖区"}; int[][] centers={{1200,4400},{-1792,5888},{3200,6272}};
  // JIT 预热：别处一片
  bind(seed); for(int i=0;i<200;i++) chunk(400+i%20, -400+i/20);
  for(int r=0;r<3;r++){ int ccx=centers[r][0]>>4, ccz=centers[r][1]>>4;
   // ① 稳态探索：螺旋向外
   bind(seed); List<int[]> order=new ArrayList<>(); for(int dz=-N/2;dz<N/2;dz++)for(int dx=-N/2;dx<N/2;dx++) order.add(new int[]{dx,dz}); order.sort(Comparator.comparingDouble(p->Math.max(Math.abs(p[0]+.5),Math.abs(p[1]+.5))*1000+Math.atan2(p[1],p[0])));
   List<Double> t=new ArrayList<>(); for(int[] p:order){ long t0=System.nanoTime(); chunk(ccx+p[0],ccz+p[1]); t.add((System.nanoTime()-t0)/1e6); }
   System.out.println(names[r]+" ① 稳态探索 前 64 块："+stats(t.subList(0,64)));
   System.out.println(names[r]+" ① 稳态探索 后 768 块："+stats(t.subList(t.size()-768,t.size())));
   // ② 完全热：棋盘格先算一半，计时另一半
   bind(seed); for(int dz=-N/2;dz<N/2;dz++)for(int dx=-N/2;dx<N/2;dx++) if(((dx+dz)&1)==0) chunk(ccx+dx+N,ccz+dz);
   List<Double> h=new ArrayList<>(); for(int dz=-N/2+2;dz<N/2-2;dz++)for(int dx=-N/2+2;dx<N/2-2;dx++) if(((dx+dz)&1)==1){ long t0=System.nanoTime(); chunk(ccx+dx+N,ccz+dz); h.add((System.nanoTime()-t0)/1e6); }
   System.out.println(names[r]+" ② 完全热（邻块已算）："+stats(h)); } } }
