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
 for(int j=0;j<N;j++) for(int i=0;i<N;i++){ double x=x0+(i+0.5)*bpp, z=z0+(j+0.5)*bpp; if(h[j][i]>=63){ if(bpp<16){ double wl=MacroHydro.waterLevel(x,z); if(!Double.isFinite(wl)) wl=MacroErosion.creekWater(x,z); lake[j][i]=Double.isFinite(wl)&&wl>=63&&Math.floor(wl)>=Math.ceil(h[j][i]); } else { double lw=MacroHydro.lakeWaterLevel(x,z); lake[j][i]=!Double.isNaN(lw); } } }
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
 if(bpp>=8) for(int ccz=c0z;ccz<=c1z;ccz++)for(int ccx=c0x;ccx<=c1x;ccx++){ MacroHydro.HCell c=MacroHydro.cell(ccx,ccz); if(!c.river || c.dir<0 || c.dir>7) continue;
  double ccX=MacroHydro.cellCenter(ccx), ccZ=MacroHydro.cellCenter(ccz); int dnx=ccx+MacroHydro.NEIGHBORS[c.dir][0], dnz=ccz+MacroHydro.NEIGHBORS[c.dir][1];
  MacroHydro.HCell dn=MacroHydro.cell(dnx,dnz); double ox=0.5*(ccX+MacroHydro.cellCenter(dnx)), oz=0.5*(ccZ+MacroHydro.cellCenter(dnz));
  if(!dn.river && !dn.lake && dn.dir<0){ ox=MacroHydro.cellCenter(dnx)+0.5*(MacroHydro.cellCenter(dnx)-ccX); oz=MacroHydro.cellCenter(dnz)+0.5*(MacroHydro.cellCenter(dnz)-ccZ); }
  java.util.List<double[]> ins=new java.util.ArrayList<>(); int mask=MacroHydro.d8InMask(ccx,ccz);
  for(int u=0;u<8;u++){ if((mask&(1<<u))==0) continue; int ux=ccx-MacroHydro.NEIGHBORS[u][0], uz=ccz-MacroHydro.NEIGHBORS[u][1]; MacroHydro.HCell up=MacroHydro.cell(ux,uz); if(!up.river||up.dir!=u) continue; ins.add(new double[]{0.5*(ccX+MacroHydro.cellCenter(ux)),0.5*(ccZ+MacroHydro.cellCenter(uz)),up.q}); }
  if(ins.isEmpty()) ins.add(new double[]{ccX,ccZ,0});
  ins.sort((p1,p2)->Double.compare(p2[2],p1[2]));
  // 0080i 与游戏同规则：流量最大者为主干（上游中点→格心→下游中点）；其余支流起点切线指向格心、终点并入主干不同位置
  java.util.List<double[]> segs3=new java.util.ArrayList<>(); double[] mn=ins.get(0); segs3.add(new double[]{mn[0],mn[1],ccX,ccZ,ox,oz});
  double[] joins=new double[ins.size()]; double[] tmp=new double[2];
  for(int k=1;k<ins.size();k++){ double[] tr=ins.get(k); double p1x=tr[0]+0.5*(ccX-tr[0]), p1z=tr[1]+0.5*(ccZ-tr[1]);
   MacroHydro.closestOnQuad(p1x,p1z,mn[0],mn[1],ccX,ccZ,ox,oz,tmp); double tj=Math.max(MacroHydro.JOIN_MIN,Math.min(MacroHydro.JOIN_MAX,tmp[1]+MacroHydro.JOIN_LEAD));
   for(int gd=0;gd<8;gd++){ boolean clash=false; for(int j=1;j<k;j++) if(Math.abs(joins[j]-tj)<MacroHydro.JOIN_SEP){clash=true;break;} if(!clash) break; tj=tj+MacroHydro.JOIN_SEP<=MacroHydro.JOIN_MAX?tj+MacroHydro.JOIN_SEP:MacroHydro.JOIN_MIN+(tj+MacroHydro.JOIN_SEP-MacroHydro.JOIN_MAX); }
   joins[k]=tj; double a0=(1-tj)*(1-tj),a1=2*tj*(1-tj),a2=tj*tj; segs3.add(new double[]{tr[0],tr[1],p1x,p1z,a0*mn[0]+a1*ccX+a2*ox,a0*mn[1]+a1*ccZ+a2*oz}); }
  float wpx=(float)Math.max(1.0, Math.min(6.0, (MacroHydro.WIDTH_BASE+MacroHydro.WIDTH_PER_Q*Math.sqrt(Math.max(0,c.q)))/bpp*6));
  g.setStroke(new BasicStroke(wpx, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
  for(double[] sg: segs3){ Path2D p=new Path2D.Double(); for(int k=0;k<=24;k++){ double t=k/24.0; double wx=(1-t)*(1-t)*sg[0]+2*t*(1-t)*sg[2]+t*t*sg[4], wz=(1-t)*(1-t)*sg[1]+2*t*(1-t)*sg[3]+t*t*sg[5];
    double px=wx, pz=wz; for(int it=0;it<8;it++){ double nx=wx+MacroHydro.meander(px,pz+7.3), nz=wz+MacroHydro.meander(px+11.1,pz); px=nx; pz=nz; }   // 反解 w = p − meander(p)
    if(MacroErosion.finalHeight(px,pz)<62.5 && k>0){ break; }
    double sx=(px-x0)/bpp, sz=(pz-z0)/bpp; if(k==0) p.moveTo(sx,sz); else p.lineTo(sx,sz); } g.draw(p); segs++; } }
 // 0080j 小溪（≥8 格/像素时画线；更细时上面已按真实水面上色）
 int creeks=0; if(bpp>=8){ g.setColor(new Color(0x3C7FD0)); g.setStroke(new BasicStroke((float)Math.max(0.6,Math.min(1.2,16/bpp)), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
  for(int ccz=c0z-1;ccz<=c1z+1;ccz++)for(int ccx=c0x-1;ccx<=c1x+1;ccx++) for(double[][] ln: MacroErosion.creekLines(ccx,ccz)){ Path2D p=new Path2D.Double(); for(int k=0;k<ln[0].length;k++){ double sx=(ln[0][k]-x0)/bpp, sz=(ln[1][k]-z0)/bpp; if(k==0) p.moveTo(sx,sz); else p.lineTo(sx,sz);} g.draw(p); creeks++; } }
 System.out.println("小溪 "+creeks);
 g.dispose(); javax.imageio.ImageIO.write(im,"png",new java.io.File(a[5])); System.out.println("河段 "+segs); }}
