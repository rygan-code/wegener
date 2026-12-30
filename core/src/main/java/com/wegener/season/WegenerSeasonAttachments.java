package com.wegener.season;

import com.mojang.serialization.Codec;
import com.wegener.Wegener;
import java.util.function.Supplier;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

/**
 * 魏格纳四季区块气候时间戳附件（纯服务端磁盘持久化，经字节码核验 {@code ATTACHMENT_TYPES} 不走网络同步，100% 兼容纯原版客户端）。
 */
public final class WegenerSeasonAttachments {
    private WegenerSeasonAttachments() {}

    public static final DeferredRegister<AttachmentType<?>> ATTACHMENT_TYPES =
        DeferredRegister.create(NeoForgeRegistries.ATTACHMENT_TYPES, Wegener.MODID);

    /** 区块上次完成季节雪冰同步的北半球节气编号（0..23；-1 表示新生成或旧档尚未同步）。 */
    public static final Supplier<AttachmentType<Long>> LAST_CLIMATE_TERM =
        ATTACHMENT_TYPES.register("last_climate_term",
            () -> AttachmentType.builder(() -> -1L).serialize(Codec.LONG).build());
}
