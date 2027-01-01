package com.sandrone.cs2shop;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.tree.LiteralCommandNode;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.stream.Collectors;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/** Optional campaign provider. Keep its map and entry inventory out of the wave challenge. */
final class RainportLobby {
    // Local map IDs cannot contain ':'. A local map named "rainport" remains a regular editable map.
    static final String KEY = "rainport:campaign";
    static final String NAME = "雨夜临港";
    private static final String MISSING = "雨夜临港暂不可用，请联系管理员。";
    private static final List<String> INTERFACE = List.of("check_client", "check_join", "lobby_ready", "lobby_active", "lobby_start");
    private record Launch(String difficulty, Set<UUID> players) {}
    private static final Map<MinecraftServer, Launch> STARTING = new WeakHashMap<>();

    private RainportLobby() {}

    static boolean selected(LobbyMenu.Mode mode, String submode, String key) {
        return mode == LobbyMenu.Mode.PVE && "campaign".equals(submode) && KEY.equals(key);
    }

    static boolean selected(MinecraftServer server) {
        return selected(LobbyMenu.mode(server), LobbyMenu.submode(server), LobbyMenu.configuration(server).getString("map"));
    }

    static <S> boolean installed(CommandDispatcher<S> dispatcher) {
        var node = dispatcher.getRoot().getChild("rainport");
        return node instanceof LiteralCommandNode<?> && INTERFACE.stream()
                .allMatch(name -> node.getChild(name) instanceof LiteralCommandNode<?>);
    }

    static Map<String, LobbyMaps.MapEntry> choices(Map<String, LobbyMaps.MapEntry> originals, boolean installed) {
        if (!installed) return originals;
        var result = new LinkedHashMap<>(originals);
        result.put(KEY, new LobbyMaps.MapEntry(NAME, "pve", "campaign", List.of()));
        return Map.copyOf(result);
    }

    static Map<String, LobbyMaps.MapEntry> choices(MinecraftServer server) {
        return choices(LobbyMaps.all(server), installed(server.getCommands().getDispatcher()));
    }

    static String[] difficultyDesc(String difficulty) {
        return switch (difficulty) {
            case "hard" -> new String[]{"四幕 15 波 · 共享重试 1 次", "倒地救援限时 25 秒"};
            case "hell" -> new String[]{"四幕 15 波 · 无共享重试", "倒地救援限时 20 秒"};
            default -> new String[]{"四幕 15 波 · 共享重试 2 次", "倒地救援限时 30 秒"};
        };
    }

    static boolean active(MinecraftServer server) {
        var dispatcher = server.getCommands().getDispatcher();
        if (!installed(dispatcher)) return false;
        try {
            return dispatcher.execute("rainport lobby_active", server.createCommandSourceStack().withSuppressedOutput()) == 1;
        } catch (CommandSyntaxException unavailable) {
            return false;
        }
    }

    static boolean ownsInventory(ServerPlayer player) {
        return player.getTags().contains("cs2_rainport_member")
                || player.getPersistentData().contains("cs2scorchwing:entry_inventory");
    }

    static <S> boolean inCampaign(CommandDispatcher<S> dispatcher, S source, boolean active, boolean ownsInventory) {
        var root = dispatcher.getRoot().getChild("rainport");
        if (root instanceof LiteralCommandNode<?> && root.getChild("lobby_member") instanceof LiteralCommandNode<?>) {
            try {
                return dispatcher.execute("rainport lobby_member", source) == 1;
            } catch (CommandSyntaxException ignored) {
                return false;
            }
        }
        return active && ownsInventory;
    }

    static boolean inCampaign(ServerPlayer player) {
        return inCampaign(player.server.getCommands().getDispatcher(),
                player.createCommandSourceStack().withPermission(2).withSuppressedOutput(),
                active(player.server), ownsInventory(player));
    }

    static String clientProblem(ServerPlayer p) {
        return check(p, "check_client");
    }

    static String rejection(ServerPlayer p) {
        return check(p, "check_join");
    }

    private static String check(ServerPlayer p, String action) {
        var dispatcher = p.server.getCommands().getDispatcher();
        if (!installed(dispatcher)) return MISSING;
        try {
            var src = p.createCommandSourceStack().withPermission(2).withSuppressedOutput();
            return dispatcher.execute("rainport " + action, src) == 1 ? null : "暂时无法加入雨夜临港。";
        } catch (CommandSyntaxException error) {
            return error.getRawMessage().getString();
        }
    }

    // A synchronous, read-only roster is visible only inside the dispatch below.
    static LiteralArgumentBuilder<CommandSourceStack> queries(LiteralArgumentBuilder<CommandSourceStack> root) {
        root.then(Commands.literal("rainport_size").requires(s -> s.hasPermission(2))
                .then(Commands.argument("difficulty", StringArgumentType.word()).executes(ctx -> {
                    var launch = STARTING.get(ctx.getSource().getServer());
                    return launch != null && launch.difficulty().equals(StringArgumentType.getString(ctx, "difficulty"))
                            ? launch.players().size() : 0;
                })));
        root.then(Commands.literal("rainport_member").requires(s -> s.hasPermission(2)).executes(ctx -> {
            var launch = STARTING.get(ctx.getSource().getServer());
            return launch != null && ctx.getSource().getEntity() instanceof ServerPlayer p
                    && launch.players().contains(p.getUUID()) ? 1 : 0;
        }));
        return root;
    }

    static <S> int dispatch(CommandDispatcher<S> dispatcher, S source, String difficulty) throws CommandSyntaxException {
        if (!LobbyMenu.CHALLENGE_DIFFICULTIES.contains(difficulty)) throw new IllegalArgumentException("无效难度");
        return dispatcher.execute("rainport lobby_start " + difficulty, source);
    }

    static int start(CommandSourceStack source, List<ServerPlayer> players, String difficulty) throws CommandSyntaxException {
        var server = source.getServer();
        var dispatcher = server.getCommands().getDispatcher();
        if (!source.hasPermission(2) || !selected(server) || !LobbyMenu.idle(server)
                || players.isEmpty() || players.size() > 4 || STARTING.containsKey(server)) {
            return LobbyMaps.reply(source, "大厅状态已变化，请重新确认地图和队伍。", 0);
        }
        if (!installed(dispatcher)) return LobbyMaps.reply(source, MISSING, 0);
        if (dispatcher.execute("rainport lobby_ready", source.withSuppressedOutput()) != 1)
            return LobbyMaps.reply(source, "雨夜临港尚未就绪，请联系管理员。", 0);
        for (var player : players) {
            var open = player.containerMenu;
            if ((open != player.inventoryMenu && !(open instanceof ShopMenu shop && shop.displays(LobbyMaps.id("lobby/menu"))))
                    || !open.getCarried().isEmpty() || !player.inventoryMenu.getCarried().isEmpty()
                    || !player.inventoryMenu.getCraftSlots().isEmpty() || player.isUsingItem())
                return LobbyMaps.reply(source, player.getScoreboardName() + " 请关闭其他容器，清空鼠标和合成栏并停止使用物品。", 0);
        }
        var ids = players.stream().map(ServerPlayer::getUUID).collect(Collectors.toUnmodifiableSet());
        if (ids.size() != players.size()) return LobbyMaps.reply(source, "队员列表重复，请重新组队。", 0);
        for (var player : players) {
            // ContainerClose commits map drafts. An unconfirmed selection must not replace this match.
            LobbyMenu.discardSelection(player);
            LobbyPickerAccess.forget(player);
            if (player.containerMenu instanceof ShopMenu shop && shop.displays(LobbyMaps.id("lobby/menu")))
                player.closeContainer();
        }
        if (!LobbyMenu.rainportRosterUnchanged(server, players, difficulty))
            return LobbyMaps.reply(source, "大厅席位或难度已变化，请重新确认准备状态。", 0);
        STARTING.put(server, new Launch(difficulty, ids));
        try {
            int result = dispatch(dispatcher, source, difficulty);
            if (result > 0) players.forEach(LobbyMenu::forget);
            return result;
        } finally {
            STARTING.remove(server);
        }
    }
}
