package com.sandrone.cs2pve.hunt;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.saveddata.SavedData;

/** An operator places the schematic once. A player can never choose where gates get written. */
final class HuntDeployment extends SavedData {
    static final String METRO = "metro_zero";
    private static final Factory<HuntDeployment> FACTORY =
            new Factory<>(HuntDeployment::new, (tag, provider) -> new HuntDeployment(tag));
    private ResourceLocation dimension;
    private BlockPos anchor;

    record Site(ServerLevel level, BlockPos anchor) {}
    private record Mark(int x, int y, int z, Block block) {}

    // Ground pattern and one or more permanent blocks in each act, including the far end.
    private static final Mark[] MARKS = {
            new Mark(0, -1, 0, Blocks.CHISELED_QUARTZ_BLOCK),
            new Mark(2, -1, 0, Blocks.WAXED_OXIDIZED_CUT_COPPER),
            new Mark(-2, -1, 0, Blocks.WAXED_OXIDIZED_CUT_COPPER),
            new Mark(0, -1, -2, Blocks.SEA_LANTERN),
            new Mark(0, -1, 2, Blocks.SEA_LANTERN),
            new Mark(112, -1, 5, Blocks.RED_NETHER_BRICKS),
            new Mark(301, -11, 24, Blocks.RED_NETHER_BRICKS),
            new Mark(374, -7, -1, Blocks.POLISHED_DIORITE),
            new Mark(219, -7, 72, Blocks.POLISHED_DEEPSLATE),
            new Mark(25, -13, 124, Blocks.POLISHED_DIORITE),
            new Mark(122, -13, 173, Blocks.WAXED_OXIDIZED_COPPER_GRATE),
            new Mark(290, -13, 176, Blocks.RED_NETHER_BRICKS),
            new Mark(356, -13, 157, Blocks.DEEPSLATE_TILES)
    };

    private HuntDeployment() {}

    private HuntDeployment(CompoundTag tag) {
        if (tag.contains("anchor")) {
            dimension = ResourceLocation.tryParse(tag.getString("dimension"));
            anchor = BlockPos.of(tag.getLong("anchor"));
        }
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider provider) {
        if (dimension != null && anchor != null) {
            tag.putString("dimension", dimension.toString());
            tag.putLong("anchor", anchor.asLong());
        }
        return tag;
    }

    private static HuntDeployment data(CommandSourceStack src) {
        return src.getServer().overworld().getDataStorage().computeIfAbsent(FACTORY, "cs2hunt_sites");
    }

    // Rendering a menu must never acquire a chunk ticket or scan the world.
    static boolean bound(CommandSourceStack src) {
        var site = data(src);
        return site.dimension != null && site.anchor != null;
    }

    static void register(LiteralArgumentBuilder<CommandSourceStack> root) {
        for (String action : new String[]{"bind", "verify", "unbind"}) {
            root.then(Commands.literal(action).requires(s -> s.hasPermission(2))
                    .then(Commands.literal(METRO).executes(ctx -> configure(ctx.getSource(), action))));
        }
    }

    private static int configure(CommandSourceStack src, String action) {
        if (HuntCommands.active() != null) return fail(src, "请在猎场结束后检查或更改部署点。");
        var data = data(src);
        if ("unbind".equals(action)) {
            data.dimension = null;
            data.anchor = null;
            data.setDirty();
            src.sendSuccess(() -> Component.literal("已解除 0 号封锁线的绑定，地图方块保留。"), true);
            return 1;
        }
        var map = HuntLoader.map(METRO);
        if (map == null) return fail(src, "缺少 metro_zero 地图配置，请检查主数据包。");
        Site site;
        if ("bind".equals(action)) {
            site = new Site(src.getLevel(), BlockPos.containing(src.getPosition()));
            String error = check(site, map);
            if (error != null) return fail(src, error);
            data.dimension = site.level.dimension().location();
            data.anchor = site.anchor;
            data.setDirty();
        } else {
            site = resolve(src, map);
            if (site == null) return 0;
        }
        String msg = ("bind".equals(action) ? "已绑定" : "已核验") + " 0 号封锁线 · "
                + site.level.dimension().location() + " · " + site.anchor.toShortString();
        src.sendSuccess(() -> Component.literal(msg), true);
        return 1;
    }

    static Site resolve(CommandSourceStack src, HuntMapDef map) {
        if (!METRO.equals(map.id())) {
            if (HuntMapDef.canSelect(map.id(), src.hasPermission(2))) return new Site(src.getLevel(), BlockPos.containing(src.getPosition()));
            fail(src, "测试地图仅允许管理员在当前位置启动。");
            return null;
        }
        var data = data(src);
        if (data.dimension == null || data.anchor == null) {
            fail(src, "地图尚未部署。管理员请在起点执行 /cs2hunt bind metro_zero。");
            return null;
        }
        ServerLevel level = src.getServer().getLevel(ResourceKey.create(Registries.DIMENSION, data.dimension));
        if (level == null) {
            fail(src, "部署维度未加载，请联系管理员。");
            return null;
        }
        var site = new Site(level, data.anchor);
        String error = check(site, map);
        if (error == null) return site;
        fail(src, error);
        return null;
    }

    private static String check(Site site, HuntMapDef map) {
        var level = site.level;
        var anchor = site.anchor;
        for (var p : new BlockPos[]{anchor.offset(-16, -24, -40), anchor.offset(383, 39, 199)}) {
            if (!level.isInWorldBounds(p) || !level.getWorldBorder().isWithinBounds(p)) {
                return "400×240×64 投影超出维度高度或世界边界 " + p.toShortString();
            }
        }
        for (Mark mark : MARKS) {
            var p = anchor.offset(mark.x, mark.y, mark.z);
            if (!level.getBlockState(p).is(mark.block)) {
                return "地标不匹配 " + p.toShortString() + "，检查起点脚部坐标、投影版本及朝向。";
            }
        }
        if (!map.anchorOrigin().equals(HuntMapDef.Vec3i.ZERO) || !map.spawnOffset().equals(HuntMapDef.Vec3i.ZERO)) {
            return "metro_zero 的地图原点或出生偏移不匹配。";
        }
        for (var safe : map.safehouses()) {
            var p = safe.pos();
            var pos = anchor.offset(p.x(), p.y(), p.z());
            if (!level.getBlockState(pos).isAir() || !level.getBlockState(pos.above()).isAir()
                    || !level.getBlockState(pos.below()).isCollisionShapeFullBlock(level, pos.below())) {
                return "补给室 " + safe.id() + " 落脚点不可用 " + pos.toShortString();
            }
        }
        return HuntGates.check(level, map, anchor);
    }

    private static int fail(CommandSourceStack src, String text) {
        if (src.getEntity() instanceof net.minecraft.server.level.ServerPlayer player && !player.hasPermissions(2)) {
            com.sandrone.cs2coopmodels.Cs2CoopModels.LOGGER.warn("Hunt deployment: {}", text);
            text = "地图暂不可用，请联系管理员。";
        }
        src.sendFailure(Component.literal("[猎场] " + text));
        return 0;
    }
}
