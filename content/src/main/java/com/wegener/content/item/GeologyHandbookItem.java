package com.wegener.content.item;

import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;

/**
 * 《魏格纳地质手册》（纯合成获取）：右击翻阅本土化地质地貌、三级矿省分布与泥炭培育指南（零客户端类直接依赖）。
 */
public final class GeologyHandbookItem extends Item {

    private static volatile Runnable clientOpener;

    public GeologyHandbookItem(Properties properties) {
        super(properties);
    }

    /** 注册客户端手册开屏回调（仅由客户端初始化绑定）。 */
    public static void setClientOpener(Runnable opener) {
        clientOpener = opener;
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (level.isClientSide()) {
            Runnable opener = clientOpener;
            if (opener != null) {
                opener.run();
            }
        }
        level.playSound(player, player.blockPosition(), SoundEvents.BOOK_PAGE_TURN, SoundSource.PLAYERS, 0.7F, 1.0F);
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide());
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable("item.wegener.geology_handbook.tooltip").withStyle(ChatFormatting.GRAY));
    }
}
