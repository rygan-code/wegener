package com.wegener.mixin;

import java.util.List;
import java.util.Set;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;
import org.spongepowered.asm.service.MixinService;

/**
 * 魏格纳 Mixin 可选门控插件：
 * 仅通过 Mixin 字节码提供者探测目标类是否存在（绝不提前触发目标模组类加载），
 * 确保未安装 Distant Horizons 或 DH Turbo 时可安全跳过桥接 Mixin 正常启动。
 */
public final class WegenerMixinPlugin implements IMixinConfigPlugin {

    private static final String DH_TURBO_MIXIN = "com.wegener.mixin.DhTurboIntegrationMixin";

    @Override
    public void onLoad(String mixinPackage) {}

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        if (DH_TURBO_MIXIN.equals(mixinClassName)) {
            return hasDhTurboTargets();
        }
        return true;
    }

    private static boolean hasDhTurboTargets() {
        try {
            var provider = MixinService.getService().getBytecodeProvider();
            ClassNode dhInt = provider.getClassNode("com.pockyl.dhturbo.dh.DhIntegration");
            if (dhInt == null || dhInt.methods == null) return false;
            boolean hasChoose = false;
            boolean hasTilesInFlight = false;
            for (var m : dhInt.methods) {
                if ("chooseGenerator".equals(m.name)
                        && "(Lcom/seibel/distanthorizons/api/interfaces/world/IDhApiLevelWrapper;Lnet/minecraft/server/level/ServerLevel;)V".equals(m.desc)) {
                    hasChoose = true;
                } else if ("tilesInFlight".equals(m.name) && "(Ljava/lang/Object;)I".equals(m.desc)) {
                    hasTilesInFlight = true;
                }
            }
            if (!hasChoose || !hasTilesInFlight) return false;
            String[] required = {
                "com.pockyl.dhturbo.dh.HorizonFill",
                "com.pockyl.dhturbo.dh.WorkerPool",
                "com.pockyl.dhturbo.dh.TurboActivity",
                "com.pockyl.dhturbo.world.TerrainSupport",
                "com.seibel.distanthorizons.api.interfaces.world.IDhApiLevelWrapper"
            };
            for (String cls : required) {
                if (provider.getClassNode(cls) == null) return false;
            }
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {}

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}
}
