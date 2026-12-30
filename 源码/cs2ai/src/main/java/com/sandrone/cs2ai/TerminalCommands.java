package com.sandrone.cs2ai;

import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import java.util.List;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

/** Player & admin commands plus startup crash-recovery ticket refund for Terminal. */
final class TerminalCommands {
    private TerminalCommands() {}

    static void register(IEventBus bus) {
        TerminalLedger.register(bus);
        TerminalCampaign.register(bus);
        bus.addListener(TerminalCommands::registerCommands);
    }

    private static void registerCommands(RegisterCommandsEvent event) {
        var admin = Commands.literal("admin").requires(src -> src.hasPermission(2))
                .then(Commands.literal("status")
                        .then(Commands.argument("player", StringArgumentType.word())
                                .executes(ctx -> adminStatus(ctx.getSource(), StringArgumentType.getString(ctx, "player")))))
                .then(Commands.literal("ticket")
                        .then(Commands.literal("give")
                                .then(Commands.argument("player", StringArgumentType.word())
                                        .then(Commands.argument("amount", IntegerArgumentType.integer(1, 5))
                                                .executes(ctx -> adminTicket(ctx.getSource(),
                                                        StringArgumentType.getString(ctx, "player"), "give",
                                                        IntegerArgumentType.getInteger(ctx, "amount"))))))
                        .then(Commands.literal("set")
                                .then(Commands.argument("player", StringArgumentType.word())
                                        .then(Commands.argument("amount", IntegerArgumentType.integer(0, 5))
                                                .executes(ctx -> adminTicket(ctx.getSource(),
                                                        StringArgumentType.getString(ctx, "player"), "set",
                                                        IntegerArgumentType.getInteger(ctx, "amount"))))))
                        .then(Commands.literal("take")
                                .then(Commands.argument("player", StringArgumentType.word())
                                        .then(Commands.argument("amount", IntegerArgumentType.integer(1, 5))
                                                .executes(ctx -> adminTicket(ctx.getSource(),
                                                        StringArgumentType.getString(ctx, "player"), "take",
                                                        IntegerArgumentType.getInteger(ctx, "amount")))))))
                .then(Commands.literal("points")
                        .then(Commands.literal("add")
                                .then(Commands.argument("player", StringArgumentType.word())
                                        .then(Commands.argument("amount", IntegerArgumentType.integer(1, 1000000))
                                                .executes(ctx -> adminPoints(ctx.getSource(),
                                                        StringArgumentType.getString(ctx, "player"),
                                                        IntegerArgumentType.getInteger(ctx, "amount")))))))
                .then(Commands.literal("unlock")
                        .then(Commands.literal("grant")
                                .then(Commands.argument("player", StringArgumentType.word())
                                        .then(Commands.argument("source", StringArgumentType.word())
                                                .suggests((c, b) -> {
                                                    for (var s : List.of("tidal", "rainport", "hunt", "all")) b.suggest(s);
                                                    return b.buildFuture();
                                                })
                                                .executes(ctx -> adminUnlock(ctx.getSource(),
                                                        StringArgumentType.getString(ctx, "player"),
                                                        StringArgumentType.getString(ctx, "source"), true)))))
                        .then(Commands.literal("revoke")
                                .then(Commands.argument("player", StringArgumentType.word())
                                        .then(Commands.argument("source", StringArgumentType.word())
                                                .suggests((c, b) -> {
                                                    for (var s : List.of("tidal", "rainport", "hunt", "all")) b.suggest(s);
                                                    return b.buildFuture();
                                                })
                                                .executes(ctx -> adminUnlock(ctx.getSource(),
                                                        StringArgumentType.getString(ctx, "player"),
                                                        StringArgumentType.getString(ctx, "source"), false))))))
                .then(Commands.literal("refund").executes(ctx -> adminRefund(ctx.getSource())));

        admin.then(Commands.literal("stop").executes(ctx -> {
            var campaign = TerminalCampaign.get();
            if (campaign == null || !campaign.active()) return 0;
            campaign.finish(false, true, "管理员已中止行动");
            return 1;
        }));
        admin.then(Commands.literal("check").executes(ctx -> {
            var campaign = TerminalCampaign.get();
            if (campaign == null) return 0;
            return campaign.inspect(ctx.getSource());
        }));
        var root = Commands.literal("cs2terminal")
                .executes(ctx -> showStatus(ctx.getSource().getPlayerOrException()))
                .then(Commands.literal("status").executes(ctx -> showStatus(ctx.getSource().getPlayerOrException())))
                .then(Commands.literal("exchange").executes(ctx -> exchange(ctx.getSource().getPlayerOrException())))
                .then(Commands.literal("preflight")
                        .executes(ctx -> preflightSelf(ctx.getSource().getPlayerOrException(), false))
                        .then(Commands.argument("carryAlpha1", BoolArgumentType.bool())
                                .executes(ctx -> preflightSelf(ctx.getSource().getPlayerOrException(),
                                        BoolArgumentType.getBool(ctx, "carryAlpha1")))))
                .then(admin);
        for (String action : List.of("lobby", "join", "kit", "ready", "start", "leave", "task", "watch", "use")) {
            root.then(Commands.literal(action).executes(ctx -> {
                var campaign = TerminalCampaign.get();
                if (campaign == null) return 0;
                var p = ctx.getSource().getPlayerOrException();
                var run = TerminalCampaign.match();
                boolean ok = switch (action) {
                    case "join" -> campaign.join(p) && campaign.openStaging(p);
                    case "ready" -> campaign.ready(p);
                    case "start" -> campaign.start(p);
                    case "leave" -> campaign.leave(p);
                    case "watch", "task", "use" -> run != null && run.command(p, action);
                    default -> campaign.openStaging(p);
                };
                return ok ? 1 : 0;
            }));
        }
        event.getDispatcher().register(root);
    }

    static int showStatus(ServerPlayer player) {
        return printSummary(player.createCommandSourceStack(), player.getUUID(), player.getScoreboardName(), true);
    }

    static int exchange(ServerPlayer player) {
        var result = TerminalAccess.exchangeTicket(player.server, player.getUUID());
        String color = result.getBoolean("Success") ? "§a" : "§c";
        player.sendSystemMessage(Component.literal(color + "[终点站] " + result.getString("Message")));
        return result.getBoolean("Success") ? 1 : 0;
    }

    private static int preflightSelf(ServerPlayer player, boolean carryAlpha1) {
        var check = TerminalAccess.preflightSquad(player.server,
                List.of(new TerminalAccess.SquadMember(player.getUUID(), player.getScoreboardName(), carryAlpha1)));
        if (check.ok()) {
            player.sendSystemMessage(Component.literal("§a[终点站] 预检通过 · 路线："
                    + (check.truthRoute() ? "§d真相线（携 Alpha-1 罪证箱）" : "§f常规撤离线")));
            return 1;
        }
        for (var err : check.errors()) player.sendSystemMessage(Component.literal("§c[终点站] " + err));
        return 0;
    }

    private static int printSummary(CommandSourceStack source, UUID targetId, String name, boolean self) {
        var data = TerminalAccess.summary(source.getServer(), targetId);
        if (data.getBoolean("Unavailable")) {
            source.sendFailure(Component.literal(data.getString("Message")));
            return 0;
        }
        int reserved = data.getInt("Reserved");
        int tickets = data.getInt("Tickets");
        int max = data.getInt("MaxTickets");
        long balance = data.getLong("ExchangePoints");
        int cost = data.getInt("ExchangeCost");
        long lifetime = data.getLong("LifetimePoints");
        String t = data.getBoolean("TidalCleared") ? "§a✓" : "§7○";
        String r = data.getBoolean("RainportCleared") ? "§a✓" : "§7○";
        String h = data.getBoolean("HuntCleared") ? "§a✓" : "§7○";
        source.sendSuccess(() -> Component.literal("§6§l[终点站] §f" + name
                + " · 港口通行证 §e" + tickets + "/" + max
                + (reserved > 0 ? " §7· 对局预扣 " + reserved : "")), false);
        if (data.getInt("DeferredReturns") > 0)
            source.sendSuccess(() -> Component.literal("§e另有待退还门票 " + data.getInt("DeferredReturns")
                    + " 张，空出名额后自动补回"), false);
        source.sendSuccess(() -> Component.literal("§7可兑换藏品积分 §f" + balance
                + " §7/ 单价 §e" + cost + " §7（历史累计 " + lifetime + "）"), false);
        source.sendSuccess(() -> Component.literal("§7Alpha-1 罪证箱 " + data.getInt("ClearedCount") + "/3 · "
                + t + " §f潮汐研究站  " + r + " §f雨夜临港  " + h + " §f僵尸猎场"), false);
        source.sendSuccess(() -> Component.literal("§7终点站战绩：出击 " + data.getInt("TerminalRuns")
                + " · 普通撤离 " + data.getInt("NormalClears")
                + " · 救世主撤离 " + data.getInt("TruthClears")), false);
        if (self && tickets + reserved < max && balance >= cost) {
            source.sendSuccess(() -> Component.literal("§e[花费 " + cost + " 积分兑换 1 张门票]")
                    .withStyle(style -> style.withClickEvent(
                            new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/cs2terminal exchange"))), false);
        }
        return 1;
    }

    private record Target(UUID id, String name) {}

    private static Target resolveTarget(MinecraftServer server, String raw) {
        var online = server.getPlayerList().getPlayerByName(raw);
        if (online != null) return new Target(online.getUUID(), online.getScoreboardName());
        try {
            var id = UUID.fromString(raw);
            return new Target(id, id.toString());
        } catch (IllegalArgumentException ignored) {
            return server.getProfileCache().get(raw).map(profile -> new Target(profile.getId(), profile.getName()))
                    .orElse(null);
        }
    }

    private static int unavailable(CommandSourceStack source) {
        source.sendFailure(Component.literal(TerminalLedger.UNAVAILABLE));
        return 0;
    }

    private static int adminStatus(CommandSourceStack source, String raw) {
        var target = resolveTarget(source.getServer(), raw);
        if (target == null) {
            source.sendFailure(Component.literal("找不到玩家：" + raw));
            return 0;
        }
        return printSummary(source, target.id, target.name, false);
    }

    private static int adminTicket(CommandSourceStack source, String raw, String op, int amount) {
        var target = resolveTarget(source.getServer(), raw);
        if (target == null) {
            source.sendFailure(Component.literal("找不到玩家：" + raw));
            return 0;
        }
        int after;
        try {
            after = TerminalLedger.get(source.getServer()).transact(data -> switch (op) {
                case "give" -> data.giveTickets(target.id, amount);
                case "set" -> data.setTickets(target.id, amount);
                case "take" -> data.takeTickets(target.id, amount);
                default -> data.tickets(target.id);
            });
        } catch (TerminalLedger.Unavailable failure) {
            return unavailable(source);
        }
        source.sendSuccess(() -> Component.literal("§a[终点站] " + target.name + " 当前港口通行证："
                + after + "/" + TerminalProgression.MAX_TICKETS), true);
        return 1;
    }

    private static int adminPoints(CommandSourceStack source, String raw, int amount) {
        var target = resolveTarget(source.getServer(), raw);
        if (target == null) {
            source.sendFailure(Component.literal("找不到玩家：" + raw));
            return 0;
        }
        long balance;
        try {
            balance = TerminalLedger.get(source.getServer()).transact(data -> {
                TerminalAccess.ensureLegacySynced(source.getServer(), target.id);
                data.addPointsManual(target.id, amount);
                return data.exchangePoints(target.id);
            });
        } catch (TerminalLedger.Unavailable failure) {
            return unavailable(source);
        }
        source.sendSuccess(() -> Component.literal("§a[终点站] " + target.name + " 可兑换积分已增至 " + balance), true);
        return 1;
    }

    private static int adminUnlock(CommandSourceStack source, String raw, String flag, boolean value) {
        var target = resolveTarget(source.getServer(), raw);
        if (target == null) {
            source.sendFailure(Component.literal("找不到玩家：" + raw));
            return 0;
        }
        boolean ok;
        try {
            ok = TerminalLedger.get(source.getServer()).transact(data -> data.setClearFlag(target.id, flag, value));
        } catch (TerminalLedger.Unavailable failure) {
            return unavailable(source);
        }
        if (!ok) {
            source.sendFailure(Component.literal("无效来源，可选：tidal / rainport / hunt / all"));
            return 0;
        }
        boolean unlocked = TerminalProgression.get(source.getServer()).alpha1Unlocked(target.id);
        source.sendSuccess(() -> Component.literal("§a[终点站] 已" + (value ? "授予 " : "撤销 ") + target.name
                + " 的 " + flag + " 解锁标记（Alpha-1：" + (unlocked ? "已解锁" : "未解锁") + "）"), true);
        return 1;
    }

    private static int adminRefund(CommandSourceStack source) {
        if (TerminalCampaign.match() != null) {
            source.sendFailure(Component.literal("请先中止当前行动"));
            return 0;
        }
        List<TerminalProgression.RefundReport> reports;
        try {
            reports = TerminalProgression.get(source.getServer()).refundAllEscrows();
            TerminalAccess.flush(source.getServer());
        } catch (TerminalLedger.Unavailable failure) {
            return unavailable(source);
        }
        if (reports.isEmpty()) {
            source.sendSuccess(() -> Component.literal("§7[终点站] 当前没有待退还的托管对局"), false);
            return 0;
        }
        int count = reports.stream().mapToInt(r -> r.refundedMembers().size()).sum();
        source.sendSuccess(() -> Component.literal("§a[终点站] 已退还 " + reports.size()
                + " 场托管对局，共返还 " + count + " 人次门票"), true);
        return count;
    }
}
