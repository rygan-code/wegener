package com.wegener;

/**
 * 魏格纳（Wegener）NeoForge 双端配置文件定义：
 * <ul>
 *   <li>{@link Specs#COMMON_SPEC}（{@code wegener-common.toml}）：DH Turbo 加速开关、粗尺度 LOD 切换层级、火山烈焰人与高海拔水生生物刷怪控制、开局赠予地质手册；</li>
 *   <li>{@link Specs#CLIENT_SPEC}（{@code wegener-client.toml}）：F3 地质气候调试行、地质锤采样卡片 HUD、实验性世界弹窗控制与高世界云层高度。</li>
 * </ul>
 * 外层读写入口不直接引用 NeoForge {@code ModConfigSpec} 类型；配置尚未注册或离线门禁/早期 Mixin 阶段安全返回静态默认值。
 */
public final class WegenerConfig {
    private WegenerConfig() {}

    static volatile boolean specsRegistered = false;

    public static boolean enableDhTurboBridge() {
        return specsRegistered ? Specs.enableDhTurboBridge() : true;
    }

    public static int dhCoarseLodDetailLevel() {
        return specsRegistered ? Specs.dhCoarseLodDetailLevel() : 2;
    }

    public static boolean enableVolcanoBlazeSpawns() {
        return specsRegistered ? Specs.enableVolcanoBlazeSpawns() : true;
    }

    public static boolean enableHighAltitudeWaterSpawns() {
        return specsRegistered ? Specs.enableHighAltitudeWaterSpawns() : true;
    }

    public static boolean giveStarterHandbook() {
        return specsRegistered ? Specs.giveStarterHandbook() : true;
    }

    public static boolean showF3GeologyOverlay() {
        return specsRegistered ? Specs.showF3GeologyOverlay() : true;
    }

    public static boolean showSurveyHudCard() {
        return specsRegistered ? Specs.showSurveyHudCard() : true;
    }

    public static boolean suppressExperimentalWorldWarning() {
        return specsRegistered ? Specs.suppressExperimentalWorldWarning() : true;
    }

    public static int cloudHeight() {
        return specsRegistered ? Specs.cloudHeight() : 344;
    }

    public static boolean enableSeasons() {
        return specsRegistered ? Specs.enableSeasons() : true;
    }

    public static int daysPerYear() {
        return specsRegistered ? Specs.daysPerYear() : 96;
    }

    public static boolean enableCropSeasons() {
        return specsRegistered ? Specs.enableCropSeasons() : true;
    }

    public static boolean autoYieldToSeasonMods() {
        return specsRegistered ? Specs.autoYieldToSeasonMods() : true;
    }

    public static boolean seasonalFoliageTint() {
        return specsRegistered ? Specs.seasonalFoliageTint() : true;
    }

    public static boolean seasonalWinterFog() {
        return specsRegistered ? Specs.seasonalWinterFog() : true;
    }

    public static boolean seasonalLeafParticles() {
        return specsRegistered ? Specs.seasonalLeafParticles() : true;
    }

    public static boolean enableModOreCompat() {
        return specsRegistered ? Specs.enableModOreCompat() : true;
    }

    public static double modOreCompatBackgroundScale() {
        return specsRegistered ? Specs.modOreCompatBackgroundScale() : 1.0;
    }

    /** 隔离持有 NeoForge {@code ModConfigSpec} 实例，仅在 NeoForge 运行期注册配置时加载。 */
    public static final class Specs {
        private Specs() {}

        public static final class Common {
            public final net.neoforged.neoforge.common.ModConfigSpec.BooleanValue enableDhTurboBridge;
            public final net.neoforged.neoforge.common.ModConfigSpec.IntValue dhCoarseLodDetailLevel;
            public final net.neoforged.neoforge.common.ModConfigSpec.BooleanValue enableVolcanoBlazeSpawns;
            public final net.neoforged.neoforge.common.ModConfigSpec.BooleanValue enableHighAltitudeWaterSpawns;
            public final net.neoforged.neoforge.common.ModConfigSpec.BooleanValue giveStarterHandbook;
            public final net.neoforged.neoforge.common.ModConfigSpec.BooleanValue enableSeasons;
            public final net.neoforged.neoforge.common.ModConfigSpec.IntValue daysPerYear;
            public final net.neoforged.neoforge.common.ModConfigSpec.BooleanValue enableCropSeasons;
            public final net.neoforged.neoforge.common.ModConfigSpec.BooleanValue autoYieldToSeasonMods;
            public final net.neoforged.neoforge.common.ModConfigSpec.BooleanValue enableModOreCompat;
            public final net.neoforged.neoforge.common.ModConfigSpec.DoubleValue modOreCompatBackgroundScale;

            Common(net.neoforged.neoforge.common.ModConfigSpec.Builder builder) {
                builder.push("distant_horizons");
                this.enableDhTurboBridge = builder
                    .comment("Enable runtime bridge with DH Turbo (WorkerPool / HorizonFill / keep-to-itself optimization) when installed.")
                    .define("enableDhTurboBridge", true);
                this.dhCoarseLodDetailLevel = builder
                    .comment("Minimum Distant Horizons detailLevel to switch to fast coarse LOD height/water sampling (default: 2).")
                    .defineInRange("dhCoarseLodDetailLevel", 2, 0, 6);
                builder.pop();

                builder.push("spawns");
                this.enableVolcanoBlazeSpawns = builder
                    .comment("Allow rare natural Blaze spawning at erupting lava-flowing active volcano cores during clear weather.")
                    .define("enableVolcanoBlazeSpawns", true);
                this.enableHighAltitudeWaterSpawns = builder
                    .comment("Allow Squid, Salmon, and Cod to spawn naturally in deep Wegener rivers and lakes above vanilla sea level (y > 63).")
                    .define("enableHighAltitudeWaterSpawns", true);
                builder.pop();

                builder.push("gameplay");
                this.giveStarterHandbook = builder
                    .comment("Give each player a starter Geology Handbook once upon first joining a Wegener world.")
                    .define("giveStarterHandbook", true);
                builder.pop();

                builder.push("seasons");
                this.enableSeasons = builder
                    .comment("Enable Wegener's EBM 24-solar-term Four Seasons runtime (opposite hemispheres, land-sea lag, dynamic snow/ice & wet/dry precipitation).")
                    .define("enableSeasons", true);
                this.daysPerYear = builder
                    .comment("Minecraft days per full astronomical year (default: 96 = 24 days/season, 4 days/solar term; range: 24..384).")
                    .defineInRange("daysPerYear", 96, 24, 384);
                this.enableCropSeasons = builder
                    .comment("Enable mild 3-guild thermal growth rates for outdoor crops and saplings (never kills crops; glass roof + light >= 10 forms a +18C greenhouse; bonemeal always works).")
                    .define("enableCropSeasons", true);
                this.autoYieldToSeasonMods = builder
                    .comment("Automatically yield built-in seasons when third-party season mods (e.g. Serene Seasons) are detected.")
                    .define("autoYieldToSeasonMods", true);
                builder.pop();

                builder.push("ore_compat");
                this.enableModOreCompat = builder
                    .comment("Remap third-party mod ores (Create, Mekanism, Immersive Engineering, Modern Industrialization, AllTheOres & #c:ores/*) into Wegener's 14 geological metallogenic provinces.")
                    .define("enableModOreCompat", true);
                this.modOreCompatBackgroundScale = builder
                    .comment("Global multiplier on trace anti-softlock background mod ores outside their primary geological provinces (default: 1.0; set 0.0 for strict province-only spawning).")
                    .defineInRange("modOreCompatBackgroundScale", 1.0, 0.0, 2.0);
                builder.pop();
            }
        }

        public static final class Client {
            public final net.neoforged.neoforge.common.ModConfigSpec.BooleanValue showF3GeologyOverlay;
            public final net.neoforged.neoforge.common.ModConfigSpec.BooleanValue showSurveyHudCard;
            public final net.neoforged.neoforge.common.ModConfigSpec.BooleanValue suppressExperimentalWorldWarning;
            public final net.neoforged.neoforge.common.ModConfigSpec.IntValue cloudHeight;
            public final net.neoforged.neoforge.common.ModConfigSpec.BooleanValue seasonalFoliageTint;
            public final net.neoforged.neoforge.common.ModConfigSpec.BooleanValue seasonalWinterFog;
            public final net.neoforged.neoforge.common.ModConfigSpec.BooleanValue seasonalLeafParticles;

            Client(net.neoforged.neoforge.common.ModConfigSpec.Builder builder) {
                builder.push("ui");
                this.showF3GeologyOverlay = builder
                    .comment("Show local physical temperature, precipitation, and tectonic zone in the F3 debug screen.")
                    .define("showF3GeologyOverlay", true);
                this.showSurveyHudCard = builder
                    .comment("Show the animated geologist hammer survey card HUD when sampling rocks.")
                    .define("showSurveyHudCard", true);
                this.suppressExperimentalWorldWarning = builder
                    .comment("Hide vanilla experimental worldgen confirmation dialogs and list warning icons for Wegener worlds.")
                    .define("suppressExperimentalWorldWarning", true);
                builder.pop();

                builder.push("visuals");
                this.cloudHeight = builder
                    .comment("Overworld cloud layer Y level for Wegener tall worlds (default: 344, range: 192..480).")
                    .defineInRange("cloudHeight", 344, 192, 480);
                this.seasonalFoliageTint = builder
                    .comment("Enable physics-driven seasonal grass and foliage colors (golden autumn birch, amber/rust oak, dry/wet savanna & evergreen conifers).")
                    .define("seasonalFoliageTint", true);
                this.seasonalWinterFog = builder
                    .comment("Enable restrained winter frost-mist fog in cold snow-covered zones to soften transitions to static Distant Horizons LODs.")
                    .define("seasonalWinterFog", true);
                this.seasonalLeafParticles = builder
                    .comment("Enable subtle client-side autumn drifting leaf particles beneath cooling temperate deciduous canopies.")
                    .define("seasonalLeafParticles", true);
                builder.pop();
            }
        }

        public static final Common COMMON;
        public static final net.neoforged.neoforge.common.ModConfigSpec COMMON_SPEC;
        public static final Client CLIENT;
        public static final net.neoforged.neoforge.common.ModConfigSpec CLIENT_SPEC;

        static {
            var commonPair = new net.neoforged.neoforge.common.ModConfigSpec.Builder().configure(Common::new);
            COMMON = commonPair.getLeft();
            COMMON_SPEC = commonPair.getRight();

            var clientPair = new net.neoforged.neoforge.common.ModConfigSpec.Builder().configure(Client::new);
            CLIENT = clientPair.getLeft();
            CLIENT_SPEC = clientPair.getRight();
        }

        public static void register(net.neoforged.fml.ModContainer modContainer) {
            modContainer.registerConfig(net.neoforged.fml.config.ModConfig.Type.COMMON, COMMON_SPEC);
            modContainer.registerConfig(net.neoforged.fml.config.ModConfig.Type.CLIENT, CLIENT_SPEC);
            WegenerConfig.specsRegistered = true;
        }

        static boolean enableDhTurboBridge() {
            return COMMON_SPEC.isLoaded() ? COMMON.enableDhTurboBridge.get() : true;
        }

        static int dhCoarseLodDetailLevel() {
            return COMMON_SPEC.isLoaded() ? COMMON.dhCoarseLodDetailLevel.get() : 2;
        }

        static boolean enableVolcanoBlazeSpawns() {
            return COMMON_SPEC.isLoaded() ? COMMON.enableVolcanoBlazeSpawns.get() : true;
        }

        static boolean enableHighAltitudeWaterSpawns() {
            return COMMON_SPEC.isLoaded() ? COMMON.enableHighAltitudeWaterSpawns.get() : true;
        }

        static boolean giveStarterHandbook() {
            return COMMON_SPEC.isLoaded() ? COMMON.giveStarterHandbook.get() : true;
        }

        static boolean showF3GeologyOverlay() {
            return CLIENT_SPEC.isLoaded() ? CLIENT.showF3GeologyOverlay.get() : true;
        }

        static boolean showSurveyHudCard() {
            return CLIENT_SPEC.isLoaded() ? CLIENT.showSurveyHudCard.get() : true;
        }

        static boolean suppressExperimentalWorldWarning() {
            return CLIENT_SPEC.isLoaded() ? CLIENT.suppressExperimentalWorldWarning.get() : true;
        }

        static int cloudHeight() {
            return CLIENT_SPEC.isLoaded() ? CLIENT.cloudHeight.get() : 344;
        }

        static boolean enableSeasons() {
            return COMMON_SPEC.isLoaded() ? COMMON.enableSeasons.get() : true;
        }

        static int daysPerYear() {
            return COMMON_SPEC.isLoaded() ? COMMON.daysPerYear.get() : 96;
        }

        static boolean enableCropSeasons() {
            return COMMON_SPEC.isLoaded() ? COMMON.enableCropSeasons.get() : true;
        }

        static boolean autoYieldToSeasonMods() {
            return COMMON_SPEC.isLoaded() ? COMMON.autoYieldToSeasonMods.get() : true;
        }

        static boolean seasonalFoliageTint() {
            return CLIENT_SPEC.isLoaded() ? CLIENT.seasonalFoliageTint.get() : true;
        }

        static boolean seasonalWinterFog() {
            return CLIENT_SPEC.isLoaded() ? CLIENT.seasonalWinterFog.get() : true;
        }

        static boolean seasonalLeafParticles() {
            return CLIENT_SPEC.isLoaded() ? CLIENT.seasonalLeafParticles.get() : true;
        }

        static boolean enableModOreCompat() {
            return COMMON_SPEC.isLoaded() ? COMMON.enableModOreCompat.get() : true;
        }

        static double modOreCompatBackgroundScale() {
            return COMMON_SPEC.isLoaded() ? COMMON.modOreCompatBackgroundScale.get() : 1.0;
        }
    }
}
