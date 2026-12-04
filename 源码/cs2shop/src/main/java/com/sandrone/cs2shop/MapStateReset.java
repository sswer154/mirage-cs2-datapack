package com.sandrone.cs2shop;

import com.mojang.brigadier.arguments.StringArgumentType;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

final class MapStateReset {
    private static final ResourceLocation STORAGE = ResourceLocation.fromNamespaceAndPath("cs2", "map_state_reset");
    private static final List<String> MODES = List.of("bomb", "solo_dm", "team_dm", "pve");
    private static final Map<MinecraftServer, Run> RUNS = new WeakHashMap<>();

    private record Run(String map, String mode, CompoundTag config, int phase) {}

    private MapStateReset() {}

    static void commands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("cs2mapreset").requires(source -> source.hasPermission(2))
                .then(Commands.literal("register").then(Commands.argument("map", StringArgumentType.word())
                        .then(Commands.argument("pos", BlockPosArgument.blockPos()).executes(ctx -> {
                            var player = ctx.getSource().getPlayerOrException();
                            if (!LobbyMapEditor.canEdit(player)) return 0;
                            return register(ctx.getSource(), StringArgumentType.getString(ctx, "map"),
                                    BlockPosArgument.getLoadedBlockPos(ctx, "pos"));
                        }))))
                .then(Commands.literal("policy").then(Commands.argument("map", StringArgumentType.word())
                        .then(Commands.argument("mode", StringArgumentType.word())
                                .then(Commands.argument("when", StringArgumentType.word()).executes(ctx -> {
                                    var player = ctx.getSource().getPlayerOrException();
                                    if (!LobbyMapEditor.canEdit(player)) return 0;
                                    return policy(ctx.getSource(), StringArgumentType.getString(ctx, "map"),
                                            StringArgumentType.getString(ctx, "mode"), StringArgumentType.getString(ctx, "when"));
                                }))))));
    }

    private static int register(net.minecraft.commands.CommandSourceStack source, String id, BlockPos pos) {
        var server = source.getServer();
        var map = LobbyMaps.all(server).get(id);
        var level = source.getLevel();
        String dimension = level.dimension().location().toString();
        if (map == null || !inside(map, dimension, pos)) return LobbyMaps.reply(source, "该点不在地图已登记的边界里。", 0);
        var state = level.getBlockState(pos);
        if (!(state.getBlock() instanceof DoorBlock || state.getBlock() instanceof TrapDoorBlock
                || state.getBlock() instanceof LeverBlock)) return LobbyMaps.reply(source, "首版只支持门、活板门和拉杆。", 0);
        var root = server.getCommandStorage().get(STORAGE).copy();
        var config = root.getCompound(id);
        var targets = config.getList("targets", Tag.TAG_COMPOUND);
        var positions = state.getBlock() instanceof DoorBlock
                ? List.of(pos, state.getValue(DoorBlock.HALF) == DoubleBlockHalf.LOWER ? pos.above() : pos.below()) : List.of(pos);
        if (positions.stream().anyMatch(point -> !inside(map, dimension, point) || !level.hasChunkAt(point)
                || !level.getBlockState(point).is(state.getBlock()))) {
            return LobbyMaps.reply(source, "请把整扇门登记在地图边界内。", 0);
        }
        for (var point : positions) {
            targets.removeIf(t -> {
                var row = (CompoundTag) t;
                return row.getString("dimension").equals(dimension) && row.getLong("pos") == point.asLong();
            });
            var row = new CompoundTag();
            row.putString("dimension", dimension);
            row.putLong("pos", point.asLong());
            row.put("state", NbtUtils.writeBlockState(level.getBlockState(point)));
            targets.add(row);
        }
        if (targets.size() > 256) return LobbyMaps.reply(source, "登记对象已达到数量上限。", 0);
        config.put("targets", targets);
        root.put(id, config);
        server.getCommandStorage().set(STORAGE, root);
        return LobbyMaps.reply(source, "已登记当前状态作为地图重置值。", 1);
    }

    private static boolean inside(LobbyMaps.MapEntry map, String dimension, BlockPos pos) {
        return map.regions().stream().anyMatch(r -> r.boundary() && r.dimension().equals(dimension)
                && pos.getX() >= r.minX() && pos.getX() <= r.maxX()
                && pos.getY() >= r.minY() && pos.getY() <= r.maxY()
                && pos.getZ() >= r.minZ() && pos.getZ() <= r.maxZ());
    }

    private static int policy(net.minecraft.commands.CommandSourceStack source, String id, String mode, String when) {
        var server = source.getServer();
        int flags = switch (when) { case "off" -> 0; case "round" -> 1; case "match" -> 2; case "both" -> 3; default -> -1; };
        if (!LobbyMaps.all(server).containsKey(id) || !MODES.contains(mode) || flags < 0 || (flags & 1) != 0 && !mode.equals("bomb")) {
            return LobbyMaps.reply(source, "请核对地图、模式和重置时机。只有爆破支持回合重置。", 0);
        }
        var root = server.getCommandStorage().get(STORAGE).copy();
        var config = root.getCompound(id);
        config.putInt(mode, flags);
        root.put(id, config);
        server.getCommandStorage().set(STORAGE, root);
        return LobbyMaps.reply(source, "已保存该模式的重置规则，下场生效。", 1);
    }

    static void tick(ServerTickEvent.Post event) {
        var server = event.getServer();
        int phase = LobbyMenu.state(server);
        var run = RUNS.get(server);
        if (LobbyMenu.idle(server)) {
            if (run != null) {
                RUNS.remove(server);
                if ((run.config.getInt(run.mode) & 2) != 0) restore(server, run);
            }
            return;
        }
        if (run == null) {
            String map = server.getCommandStorage().get(LobbyMaps.MAP).getString("active");
            String mode = phase == 8 ? LobbyMenu.mode(server).id : phase == 9 ? "pve" : "bomb";
            var config = server.getCommandStorage().get(STORAGE).getCompound(map).copy();
            RUNS.put(server, new Run(map, mode, config, phase));
        } else if (phase != run.phase) {
            if (phase == 5 && run.mode.equals("bomb") && (run.config.getInt(run.mode) & 1) != 0) restore(server, run);
            RUNS.put(server, new Run(run.map, run.mode, run.config, phase));
        }
    }

    private static void restore(MinecraftServer server, Run run) {
        var registry = server.registryAccess().lookupOrThrow(Registries.BLOCK);
        int skipped = 0;
        for (var datum : run.config.getList("targets", Tag.TAG_COMPOUND)) {
            var row = (CompoundTag) datum;
            var id = ResourceLocation.tryParse(row.getString("dimension"));
            ServerLevel level = id == null ? null : server.getLevel(ResourceKey.create(Registries.DIMENSION, id));
            var pos = BlockPos.of(row.getLong("pos"));
            var saved = NbtUtils.readBlockState(registry, row.getCompound("state"));
            if (level == null || !level.hasChunkAt(pos) || !level.getBlockState(pos).is(saved.getBlock())
                    || !(saved.getBlock() instanceof DoorBlock || saved.getBlock() instanceof TrapDoorBlock
                    || saved.getBlock() instanceof LeverBlock)) {
                skipped++;
                continue;
            }
            if (level.getBlockState(pos) != saved && !level.setBlock(pos, saved, 3)) skipped++;
        }
        if (skipped > 0) Cs2Shop.LOGGER.warn("Map {} reset skipped {} unavailable or modified blocks", run.map, skipped);
    }
}
