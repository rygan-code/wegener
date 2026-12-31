package com.wegener.content.item;

import com.wegener.content.WegenerContentMod;
import com.wegener.erosion.GeologySurveyService;
import com.wegener.erosion.MacroErosion;
import com.wegener.worldgen.WegenerChunkGenerator;
import com.wegener.worldgen.WegenerClimateSync;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.EquipmentSlotGroup;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

/**
 * 生存模式地质勘探工具：右击采样地表/基岩层位并触发挥手、岩石碎屑与矿省色粒子环、音高鸣响、
 * 右上角动画勘探卡片同步及成就触发，不向聊天框刷屏（零客户端依赖）；
 * 同时具备重锤握持造型、可附魔与等同石镐的近战/耐久特性。
 */
public final class GeologistHammerItem extends Item {

    public GeologistHammerItem(Properties properties) {
        super(properties);
    }

    /** 与石镐一致的基础攻防属性（总计 3.0 攻击伤害、1.2 攻击速度）。 */
    public static ItemAttributeModifiers createAttributes() {
        return ItemAttributeModifiers.builder()
            .add(
                Attributes.ATTACK_DAMAGE,
                new AttributeModifier(BASE_ATTACK_DAMAGE_ID, 2.0, AttributeModifier.Operation.ADD_VALUE),
                EquipmentSlotGroup.MAINHAND
            )
            .add(
                Attributes.ATTACK_SPEED,
                new AttributeModifier(BASE_ATTACK_SPEED_ID, -2.8, AttributeModifier.Operation.ADD_VALUE),
                EquipmentSlotGroup.MAINHAND
            )
            .build();
    }

    @Override
    public int getEnchantmentValue() {
        return 14;
    }

    @Override
    public boolean canAttackBlock(BlockState state, Level level, BlockPos pos, Player player) {
        return !player.isCreative();
    }

    @Override
    public boolean hurtEnemy(ItemStack stack, LivingEntity target, LivingEntity attacker) {
        return true;
    }

    @Override
    public void postHurtEnemy(ItemStack stack, LivingEntity target, LivingEntity attacker) {
        stack.hurtAndBreak(1, attacker, EquipmentSlot.MAINHAND);
    }

    @Override
    public boolean mineBlock(ItemStack stack, Level level, BlockState state, BlockPos pos, LivingEntity miningEntity) {
        if (!level.isClientSide && state.getDestroySpeed(level, pos) != 0.0F) {
            stack.hurtAndBreak(2, miningEntity, EquipmentSlot.MAINHAND);
        }
        return true;
    }

    @Override
    public boolean isValidRepairItem(ItemStack toRepair, ItemStack repair) {
        return repair.is(Items.IRON_INGOT);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable("item.wegener.geologist_hammer.tooltip").withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("item.wegener.geologist_hammer.tooltip_sneak").withStyle(ChatFormatting.DARK_GRAY));
    }

    @Override
    public InteractionResult useOn(UseOnContext ctx) {
        Level level = ctx.getLevel();
        if (level.isClientSide()) {
            return WegenerClimateSync.isClientClimateReady() ? InteractionResult.CONSUME : InteractionResult.PASS;
        }
        if (!(level instanceof ServerLevel sl) || !(ctx.getPlayer() instanceof ServerPlayer sp)) {
            return InteractionResult.PASS;
        }
        if (!(sl.getChunkSource().getGenerator() instanceof WegenerChunkGenerator)) {
            sp.displayClientMessage(
                Component.translatable("item.wegener.geologist_hammer.wrong_dimension").withStyle(ChatFormatting.YELLOW),
                true
            );
            return InteractionResult.FAIL;
        }
        if (sp.getCooldowns().isOnCooldown(this)) {
            return InteractionResult.PASS;
        }

        BlockPos pos = ctx.getClickedPos();
        BlockState state = sl.getBlockState(pos);
        Vec3 hit = Vec3.atCenterOf(pos).add(Vec3.atLowerCornerOf(ctx.getClickedFace().getNormal()).scale(0.55));

        if (sp.isShiftKeyDown()) {
            return performDirectionalProspecting(sl, sp, ctx, pos, state, hit);
        }

        MacroErosion.GeologySurvey survey = MacroErosion.geologySurvey(pos.getX(), pos.getY(), pos.getZ());

        sp.getCooldowns().addCooldown(this, 15);
        ctx.getItemInHand().hurtAndBreak(1, sp, LivingEntity.getSlotForHand(ctx.getHand()));
        sp.swing(ctx.getHand(), true);

        sl.playSound(null, pos, SoundEvents.STONE_HIT, SoundSource.PLAYERS, 0.85F, 1.15F + sl.random.nextFloat() * 0.2F);
        sl.sendParticles(new BlockParticleOption(ParticleTypes.BLOCK, state), hit.x, hit.y, hit.z, 12, 0.22, 0.16, 0.22, 0.08);

        int rgb = survey.oreAccentRgb();
        DustParticleOptions dust = new DustParticleOptions(
            new Vector3f(((rgb >> 16) & 0xFF) / 255.0F, ((rgb >> 8) & 0xFF) / 255.0F, (rgb & 0xFF) / 255.0F),
            0.9F
        );
        for (int i = 0; i < 14; i++) {
            double ang = i * (2.0 * Math.PI / 14.0);
            sl.sendParticles(dust, hit.x + 0.55 * Math.cos(ang), hit.y + 0.10, hit.z + 0.55 * Math.sin(ang), 1, 0.02, 0.03, 0.02, 0.01);
        }

        if (survey.oreTier() >= 1) {
            float pitch = survey.oreTier() >= 2 ? 1.35F : 1.05F;
            float vol = survey.oreTier() >= 2 ? 0.95F : 0.65F;
            sl.playSound(null, pos, SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, vol, pitch);
            sl.sendParticles(ParticleTypes.END_ROD, hit.x, hit.y + 0.20, hit.z,
                survey.oreTier() >= 2 ? 10 : 5, 0.28, 0.25, 0.28, 0.03);
        }

        WegenerClimateSync.sendSurvey(sp, survey);
        WegenerContentMod.GEOLOGY_EVENT_TRIGGER.get().trigger(sp, "geologist_hammer");
        if (survey.oreTier() >= 1) {
            WegenerContentMod.GEOLOGY_EVENT_TRIGGER.get().trigger(sp, "ore_province");
        }
        return InteractionResult.CONSUME;
    }

    private InteractionResult performDirectionalProspecting(
            ServerLevel sl, ServerPlayer sp, UseOnContext ctx, BlockPos pos, BlockState state, Vec3 hit) {
        WegenerChunkGenerator.ensureAllBound(sl.getSeed());
        GeologySurveyService.ProspectResult res = GeologySurveyService.prospectDirection(
            pos.getX(), pos.getY(), pos.getZ());

        sp.getCooldowns().addCooldown(this, 40);
        ctx.getItemInHand().hurtAndBreak(2, sp, LivingEntity.getSlotForHand(ctx.getHand()));
        sp.swing(ctx.getHand(), true);

        sl.playSound(null, pos, SoundEvents.STONE_HIT, SoundSource.PLAYERS, 0.85F, 0.95F + sl.random.nextFloat() * 0.15F);
        sl.sendParticles(new BlockParticleOption(ParticleTypes.BLOCK, state), hit.x, hit.y, hit.z, 8, 0.20, 0.14, 0.20, 0.06);

        int rgb = GeologySurveyService.oreAccentRgb(res.oreCode());
        DustParticleOptions dust = new DustParticleOptions(
            new Vector3f(((rgb >> 16) & 0xFF) / 255.0F, ((rgb >> 8) & 0xFF) / 255.0F, (rgb & 0xFF) / 255.0F),
            1.05F
        );

        if (res.weakBackground()) {
            sl.playSound(null, pos, SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 0.45F, 0.72F);
            sl.sendParticles(dust, hit.x, hit.y + 0.15, hit.z, 6, 0.28, 0.15, 0.28, 0.01);
            sp.displayClientMessage(
                Component.translatable("item.wegener.geologist_hammer.prospect_weak").withStyle(ChatFormatting.GRAY),
                true
            );
        } else if (res.atPeak()) {
            sl.playSound(null, pos, SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 1.0F, 1.45F);
            for (int i = 0; i < 16; i++) {
                double ang = i * (2.0 * Math.PI / 16.0);
                sl.sendParticles(dust, hit.x + 0.85 * Math.cos(ang), hit.y + 0.18, hit.z + 0.85 * Math.sin(ang),
                    1, 0.02, 0.04, 0.02, 0.01);
            }
            sl.sendParticles(ParticleTypes.END_ROD, hit.x, hit.y + 0.25, hit.z, 8, 0.32, 0.25, 0.32, 0.03);
            sp.displayClientMessage(
                Component.translatable(
                    "item.wegener.geologist_hammer.prospect_peak",
                    Component.translatable("wegener.ore." + res.oreCode()),
                    Component.translatable("wegener.ore_depth." + res.oreCode())
                ).withStyle(ChatFormatting.AQUA),
                true
            );
            WegenerContentMod.GEOLOGY_EVENT_TRIGGER.get().trigger(sp, "ore_province");
        } else {
            sl.playSound(null, pos, SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 0.85F, 1.15F);
            int dir = Math.max(0, Math.min(7, res.dirIndex()));
            double dx = GeologySurveyService.DIR8_X[dir];
            double dz = GeologySurveyService.DIR8_Z[dir];
            for (int i = 1; i <= 8; i++) {
                double dist = 0.45 * i;
                sl.sendParticles(dust,
                    hit.x + dx * dist, hit.y + 0.18 + 0.04 * i, hit.z + dz * dist,
                    1, 0.02, 0.02, 0.02, 0.0);
            }
            sl.sendParticles(ParticleTypes.END_ROD,
                hit.x + dx * 3.60, hit.y + 0.52, hit.z + dz * 3.60,
                2, 0.05, 0.05, 0.05, 0.01);
            sp.displayClientMessage(
                Component.translatable(
                    "item.wegener.geologist_hammer.prospect_dir",
                    Component.translatable("wegener.ore." + res.oreCode()),
                    Component.translatable("wegener.dir." + GeologySurveyService.directionCode(dir)),
                    String.valueOf(Math.round(res.bestScore() * 100.0))
                ).withStyle(ChatFormatting.GOLD),
                true
            );
        }

        WegenerContentMod.GEOLOGY_EVENT_TRIGGER.get().trigger(sp, "geologist_hammer");
        return InteractionResult.CONSUME;
    }
}
