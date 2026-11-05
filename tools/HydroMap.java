// 水文图（0080h）：地形晕渲 + 海 + 湖 + 河网。用法见类注释；编译：javac -cp build/classes/java/main -d <out> tools/HydroMap.java
// 例：java -cp build/classes/java/main:<out> com.wegener.hydro.HydroMap 2115 0 0 1200 64 overview.png（bpp<16 时按真实水位上色、不画河线）
package com.wegener.hydro;
import com.wegener.terrain.macro.MacroTerrain; import com.wegener.climate.MacroClimate; import com.wegener.erosion.MacroErosion;
import java.awt.*; import java.awt.geom.*; import java.awt.image.BufferedImage;
/** 水文总览：地形晕渲 + 海 + 湖（湖水位采样）+ 河网（按水文模型几何：分段二次贝塞尔，反解蜿蜒扭曲回真实位置）。
 *  用法: seed cx cz size(px) bpp out.png */
public class HydroMap { public static void main(String[] a) throws Exception { long sd=Long.parseLong(a[0]); double cx=Double.parseDouble(a[1]), cz=Double.parseDouble(a[2]); int N=Integer.parseInt(a[3]); double bpp=Double.parseDouble(a[4]);
 MacroTerrain.bindSeed(sd); MacroClimate.bindSeed(sd); MacroHydro.bindSeed(sd); MacroErosion.bindSeed(sd);
 double x0=cx-N*bpp/2, z0=cz-N*bpp/2; double[][] h=new double[N][N]; boolean[][] lake=new boolean[N][N];
 java.util.stream.IntStream.range(0,N).parallel().forEach(j->{ for(int i=0;i<N;i++){ double x=x0+(i+0.5)*bpp, z=z0+(j+0.5)*bpp; h[j][i]= bpp>=16? MacroTerrain.height(x,z) : MacroErosion.finalHeight(x,z); } });
 for(int j=0;j<N;j++) for(int i=0;i<N;i++){ double x=x0+(i+0.5)*bpp, z=z0+(j+0.5)*bpp; if(h[j][i]>=63){ if(bpp<16){ double wl=MacroHydro.waterLevel(x,z); if(!Double.isFinite(wl)) wl=MacroErosion.pondWater(x,z); if(!Double.isFinite(wl)) wl=MacroErosion.creekWater(x,z); lake[j][i]=Double.isFinite(wl)&&wl>=63&&Math.floor(wl)>=Math.ceil(h[j][i]); } else { double lw=MacroHydro.lakeWaterLevel(x,z); lake[j][i]=!Double.isNaN(lw); } } }
 BufferedImage im=new BufferedImage(N,N,BufferedImage.TYPE_INT_RGB);
 for(int j=0;j<N;j++)for(int i=0;i<N;i++){ double v=h[j][i]; int c;
  if(v<63){ double d=Math.min(1,(63-v)/90.0); c=((int)(30+30*(1-d)))<<16|((int)(70+80*(1-d)))<<8|(int)(130+80*(1-d)); }
  else if(lake[j][i]) c=0x3E8FD0;
  else { double sx=(i+1<N?h[j][i+1]:v)-v, sz=(j+1<N?h[j+1][i]:v)-v; double sh=Math.max(0.55,Math.min(1.3,1-(sx+sz)/bpp*1.6)); double e=(v-63)*30; int r,g,b;
   if(e<200){r=150;g=185;b=120;} else if(e<500){r=175;g=195;b=130;} else if(e<1000){r=205;g=200;b=150;} else if(e<2000){r=190;g=165;b=125;} else if(e<4000){r=160;g=135;b=115;} else {r=240;g=240;b=240;}
   c=((int)Math.min(255,r*sh))<<16|((int)Math.min(255,g*sh))<<8|(int)Math.min(255,b*sh); }
  im.setRGB(i,j,c); }
 Graphics2D g=im.createGraphics(); g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON); g.setColor(new Color(0x1F5FB0));
 int c0x=(int)Math.floor(x0/512)-1, c1x=(int)Math.floor((x0+N*bpp)/512)+1, c0z=(int)Math.floor(z0/512)-1, c1z=(int)Math.floor((z0+N*bpp)/512)+1; int segs=0;
 // 0080o：河线按游戏同一几何画——经 MacroHydro.pieceSink 收集每格查询窗内的真实河段折线（含蜿蜒、并入点、流量台阶、三角洲汊道），
 // 反解扭曲回真实位置；原地形入海才停笔（原按最终地面 < 62.5 停，河口段河床本就刻到海平面下 → 干流在河口前断开）。原示意几何不含蜿蜒、并入点用旧规则，与游戏对不上
 if(bpp>=8){ java.util.Map<MacroHydro.Poly,Object[]> pcs=new java.util.IdentityHashMap<>(); MacroHydro.pieceSink=o->pcs.putIfAbsent((MacroHydro.Poly)o[0],o);
  for(int ccz=c0z;ccz<=c1z;ccz++)for(int ccx=c0x;ccx<=c1x;ccx++) for(int k=0;k<4;k++) MacroHydro.channelAtUncached(MacroHydro.cellCenter(ccx)+(k%2)*256-128, MacroHydro.cellCenter(ccz)+(k/2)*256-128);
  MacroHydro.pieceSink=null;
  for(Object[] o: pcs.values()){ if((Boolean)o[1]) continue; MacroHydro.Poly pl=(MacroHydro.Poly)o[0]; double[] q=(double[])o[2]; double[] jn=(double[])o[3];
   double lx=Double.NaN, lz=0;
   for(int k=0;k<pl.xs.length;k++){ double wx=pl.xs[k], wz=pl.zs[k], px=wx, pz=wz; for(int it=0;it<8;it++){ double nx=wx+MacroHydro.meander(px,pz+7.3), nz=wz+MacroHydro.meander(px+11.1,pz); px=nx; pz=nz; }
    boolean sea=MacroTerrain.height(px,pz)<62;
    double sx=(px-x0)/bpp, sz=(pz-z0)/bpp;
    if(!Double.isNaN(lx)){ double t=pl.ts[k]; double W=(MacroHydro.WIDTH_BASE+MacroHydro.WIDTH_PER_Q*Math.sqrt(Math.max(0,MacroHydro.qAt(t,q[0],q[1],q[2],jn))))*(1+q[3]*t*t);
     g.setStroke(new BasicStroke((float)Math.max(1.0,Math.min(6.0,W/bpp*6)),BasicStroke.CAP_ROUND,BasicStroke.JOIN_ROUND)); g.draw(new Line2D.Double(lx,lz,sx,sz)); segs++; }
    if(sea){ break; } lx=sx; lz=sz; } } }
 // 0080p 小湖：≥16 格/像素时地形按宏观面取样、不逐列查小湖，按湖心与半径画实心圆（至少 1 像素）
 if(bpp>=16){ g.setColor(new Color(0x3E8FD0)); int g0x=(int)Math.floor(x0/256)-1, g1x=(int)Math.floor((x0+N*bpp)/256)+1, g0z=(int)Math.floor(z0/256)-1, g1z=(int)Math.floor((z0+N*bpp)/256)+1;
  java.util.List<double[]> pl=java.util.Collections.synchronizedList(new java.util.ArrayList<>()); final int fz0=g0z, fx0=g0x, fx1=g1x;
  java.util.stream.IntStream.rangeClosed(g0z,g1z).parallel().forEach(gz->{ for(int gx=fx0;gx<=fx1;gx++) pl.addAll(MacroErosion.ponds(gx,gz)); });
  // 按面积如实画：不足 1 像素的湖按其面积占像素的比例取透明度（原一律画成 1 像素实点 → 把 ~20 km² 的小湖放大成 64² 格，湖面看着夸大上百倍）
  for(double[] p: pl){ double rp=p[2]/bpp; if(rp>=0.56){ g.setColor(new Color(0x3E8FD0)); g.fill(new Ellipse2D.Double((p[0]-x0)/bpp-rp,(p[1]-z0)/bpp-rp,2*rp,2*rp)); }
   else { int al=(int)Math.round(255*Math.min(1,Math.PI*rp*rp)); if(al<1) continue; g.setColor(new Color(0x3E,0x8F,0xD0,al)); g.fill(new Rectangle2D.Double(Math.floor((p[0]-x0)/bpp),Math.floor((p[1]-z0)/bpp),1,1)); } } }
 // 0080j 小溪（≥8 格/像素时画线；更细时上面已按真实水面上色）
 int creeks=0; if(bpp>=8){ g.setColor(new Color(0x3C7FD0)); g.setStroke(new BasicStroke((float)Math.max(0.6,Math.min(1.2,16/bpp)), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
  for(int ccz=c0z-1;ccz<=c1z+1;ccz++)for(int ccx=c0x-1;ccx<=c1x+1;ccx++) for(double[][] ln: MacroErosion.creekLines(ccx,ccz)){ Path2D p=new Path2D.Double(); for(int k=0;k<ln[0].length;k++){ double sx=(ln[0][k]-x0)/bpp, sz=(ln[1][k]-z0)/bpp; if(k==0) p.moveTo(sx,sz); else p.lineTo(sx,sz);} g.draw(p); creeks++; } }
 System.out.println("小溪 "+creeks);
 g.dispose(); javax.imageio.ImageIO.write(im,"png",new java.io.File(a[5])); System.out.println("河段 "+segs); }}
