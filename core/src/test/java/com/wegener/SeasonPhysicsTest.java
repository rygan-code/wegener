package com.wegener;

import com.wegener.climate.ClimateZone;
import com.wegener.climate.MacroClimate;
import com.wegener.climate.WegenerSeasonColors;
import com.wegener.climate.WegenerSeasonMath;
import com.wegener.climate.WegenerSeasonMath.CropGuild;
import com.wegener.erosion.MacroErosion;
import com.wegener.hydro.MacroHydro;
import com.wegener.season.WegenerSeasonState;
import com.wegener.terrain.macro.MacroTerrain;
import java.util.Locale;

/**
 * 魏格纳四季系统纯 Java 物理、农事与季相着色回归门禁（零 MC Bootstrap 依赖，运行耗时 ~1s）。
 */
public final class SeasonPhysicsTest {
    private SeasonPhysicsTest() {}

    private static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError("SeasonPhysicsTest FAIL: " + msg);
    }

    public static void main(String[] args) {
        // 1. 24 节气与出生半球春分对齐
        check(WegenerSeasonMath.TERM_IDS.length == 24, "24 solar terms");
        check(WegenerSeasonMath.solarTermIndex(3.05 / 24.0) == 3, "chunfen = term 3");
        check(WegenerSeasonMath.solarTermIndex(WegenerSeasonMath.localYearFrac(15.05 / 24.0, false)) == 3,
            "south vernal equinox aligns with north autumn equinox");
        check(WegenerSeasonMath.parseTermIndex("chunfen") == 3, "parse chunfen");
        check(WegenerSeasonMath.parseTermIndex("dongzhi") == 21, "parse dongzhi");
        check(WegenerSeasonMath.parseTermIndex("winter") == 21, "parse winter");

        // 2. 海陆热力相位滞后（内陆 ~27.6°，海洋 ~55.9°，海岸春寒秋暖）
        double lagLandDeg = Math.toDegrees(WegenerSeasonMath.thermalPhaseLagRad(1.0));
        double lagOceanDeg = Math.toDegrees(WegenerSeasonMath.thermalPhaseLagRad(0.0));
        check(lagLandDeg > 25.0 && lagLandDeg < 30.0, "inland lag ~27.5 deg, got " + lagLandDeg);
        check(lagOceanDeg > 52.0 && lagOceanDeg < 59.0, "ocean lag ~55.9 deg, got " + lagOceanDeg);
        double tSpringCoast = WegenerSeasonMath.instantTemperature(12.0, 8.0, 3.0 / 24.0, 1.0, 0.2);
        double tAutumnCoast = WegenerSeasonMath.instantTemperature(12.0, 8.0, 15.0 / 24.0, 1.0, 0.2);
        check(tAutumnCoast - tSpringCoast > 6.0, "coastal autumn warmer than spring");

        // 3. Seed 42 真实南北半球反季、赤道连续性与 P6 世界生成绝对不变性
        MacroTerrain.clearState();
        MacroClimate.clearState();
        MacroHydro.clearState();
        MacroErosion.clearState();
        MacroTerrain.bindSeed(42L);
        MacroClimate.bindSeed(42L);
        MacroHydro.bindSeed(42L);
        MacroErosion.bindSeed(42L);
        try {
            double eqZ = MacroClimate.equatorZ();
            check(Math.abs(MacroClimate.hemisphereBlend(eqZ)) < 1e-6, "equator hemisphereBlend == 0");
            double northZ = eqZ - 3800.0;
            double southZ = eqZ + 3800.0;
            check(MacroClimate.isNorthernHemisphere(northZ), "northZ is Northern");
            check(!MacroClimate.isNorthernHemisphere(southZ), "southZ is Southern");

            double northDashu = 11.0 / 24.0;
            double[] instN = new double[6];
            double[] instS = new double[6];
            MacroClimate.instantClimateAt(512, northZ, 72.0, northDashu, instN);
            MacroClimate.instantClimateAt(512, southZ, 72.0, northDashu, instS);
            check(instN[0] > instN[3] + 3.0, "Northern mid-lat warmer at Dashu");
            check(instS[0] < instS[3] - 3.0, "Southern mid-lat colder at Northern Dashu");

            WegenerSeasonState.setServerState(false, 96, 0.0, 0L);
            double staticT1 = MacroClimate.temperatureAtHeight(1200, northZ, 90.0);
            ClimateZone staticZ1 = MacroClimate.classifyCoarse(1200, northZ, 90.0);
            WegenerSeasonState.setServerState(true, 96, 22.0 / 24.0, 88L);
            double staticT2 = MacroClimate.temperatureAtHeight(1200, northZ, 90.0);
            ClimateZone staticZ2 = MacroClimate.classifyCoarse(1200, northZ, 90.0);
            check(Double.compare(staticT1, staticT2) == 0 && staticZ1 == staticZ2, "P6 static climate invariance");
        } finally {
            WegenerSeasonState.clearServer();
        }

        // 4. 热带旱雨季与地中海夏干冬雨
        double savWet = WegenerSeasonMath.instantPrecipMm(1350.0, 90.0, 9.5 / 24.0, 1.0);
        double savDry = WegenerSeasonMath.instantPrecipMm(1350.0, 90.0, 21.5 / 24.0, 1.0);
        check(savWet >= WegenerSeasonMath.SAVANNA_WET_RAIN_MM, "savanna wet rain");
        check(WegenerSeasonMath.isDrySeason(savDry, 1350.0, 90.0), "savanna dry season");
        double medSum = WegenerSeasonMath.instantPrecipMm(140.0, 980.0, 9.5 / 24.0, 1.0);
        double medWin = WegenerSeasonMath.instantPrecipMm(140.0, 980.0, 21.5 / 24.0, 1.0);
        check(WegenerSeasonMath.isDrySeason(medSum, 140.0, 980.0), "Mediterranean summer dry");
        check(!WegenerSeasonMath.isDrySeason(medWin, 140.0, 980.0) && medWin > 800.0, "Mediterranean winter wet");

        // 5. 三组生态农业温度曲线与玻璃温室 +18°C 破冬
        check(WegenerSeasonMath.cropGrowthFactor(CropGuild.HARDY, 2.0) == 1.0, "hardy full >= 2C");
        check(WegenerSeasonMath.cropGrowthFactor(CropGuild.HARDY, -3.5) == 0.0, "hardy dormant < -3C");
        check(WegenerSeasonMath.cropGrowthFactor(CropGuild.TEMPERATE, 0.0) == 0.0, "temperate dormant <= 0C");
        check(WegenerSeasonMath.cropGrowthFactor(CropGuild.WARM, 5.5) == 0.0, "warm dormant < 6C");
        check(WegenerSeasonMath.cropGrowthFactor(CropGuild.WARM, -10.0 + WegenerSeasonMath.GREENHOUSE_WARM_BONUS_C) > 0.2,
            "glass greenhouse rescues winter");

        // 6. 物理分带季相着色与寒雾边界
        double[] phAut = new double[5];
        WegenerSeasonColors.computePhenologyWeights(11.0, 13.0, 820.0, 720.0, 0.85, 1.0, 17.5 / 24.0, phAut);
        check(phAut[WegenerSeasonColors.IDX_AUTUMN] > 0.70, "temperate autumn peak");
        int birchAut = WegenerSeasonColors.tintBirchFromWeights(0x80A755, phAut, 0.7);
        check(((birchAut >>> 16) & 0xFF) > 195 && ((birchAut >>> 8) & 0xFF) > 165 && (birchAut & 0xFF) < 80,
            "birch turns golden in autumn");
        int spruceAut = WegenerSeasonColors.tintEvergreenFromWeights(0x619961, phAut);
        check(((spruceAut >>> 8) & 0xFF) > ((spruceAut >>> 16) & 0xFF) + 25, "spruce stays evergreen");
        double[] phTrop = new double[5];
        WegenerSeasonColors.computePhenologyWeights(26.5, 1.4, 2400.0, 2100.0, 0.4, 0.2, 17.5 / 24.0, phTrop);
        check(phTrop[WegenerSeasonColors.IDX_AUTUMN] < 0.01 && phTrop[WegenerSeasonColors.IDX_WINTER] < 0.01,
            "rainforest never turns autumn");
        check(WegenerSeasonColors.winterFogTargetWeight(-10.0, 80.0) > 0.85, "winter fog active below freezing");
        check(WegenerSeasonColors.winterFogTargetWeight(-15.0, 320.0) == 0.0, "no winter fog on ultra summits");

        System.out.printf(Locale.ROOT,
            "四季物理门禁  内陆滞后=%.1f° 海洋滞后=%.1f° 秋桦=#%06X 常绿=#%06X [PASS]%n",
            lagLandDeg, lagOceanDeg, birchAut, spruceAut);
    }
}
