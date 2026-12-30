package com.sandrone.cs2ai;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.util.TriState;
import net.neoforged.neoforge.event.entity.player.ItemEntityPickupEvent;
import net.neoforged.neoforge.event.entity.player.PlayerContainerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;

/** Exactly one live run per ship. Nothing is awarded during staging or crash recovery. */
final class RaidRecap {
    private static RaidRecap current;
    private final UUID match;
    private final UUID ticketSerial;
    private final Set<UUID> credited = new HashSet<>();
    private final java.util.Map<UUID, RaidLoop.Member> players = new java.util.HashMap<>();
    private final Set<BlockPos> searched = new HashSet<>();
    private final ServerLevel level;
    private final RaidRules rules;
    private final int party;
    private int retiredRescues;

    private RaidRecap(RaidRules rules, ServerLevel level, Collection<RaidLoop.Member> members) {
        this.level = level;
        var world = RaidWorld.get(level);
        this.match = world.lootRun();
        this.ticketSerial = world.ticketSerial();
        this.rules = rules;
        this.party = members.size();
        members.forEach(m -> players.put(m.id, m));
    }

    static void register(IEventBus bus) {
        bus.addListener((net.neoforged.neoforge.event.server.ServerStoppedEvent event) -> current = null);
        bus.addListener((PlayerInteractEvent.RightClickBlock event) -> {
            var run = current;
            if (run != null && event.getLevel() == run.level && run.rules.caches.contains(event.getPos())
                    && !run.players.containsKey(event.getEntity().getUUID())) event.setCanceled(true);
        });
        bus.addListener((ItemEntityPickupEvent.Pre event) -> {
            var run = current;
            var stack = event.getItemEntity().getItem();
            if (!RaidCollectibles.marked(stack) && !TerminalItems.isTerminalMissionItem(stack)) return;
            if (TerminalItems.isAlpha1Case(stack)) {
                if (!(event.getPlayer() instanceof ServerPlayer player) || !TerminalAccess.mayPickUpCase(player, stack))
                    event.setCanPickup(TriState.FALSE);
                return;
            }
            var member = run == null ? null : run.players.get(event.getPlayer().getUUID());
            if (member == null || event.getPlayer() != member.player || !member.up()
                    || event.getPlayer().level() != run.level || !event.getPlayer().isAlive() || event.getPlayer().isSpectator()
                    || (TerminalItems.isRaidTicket(stack) && !TerminalItems.matchesRaidTicket(stack, run.match, run.ticketSerial)))
                event.setCanPickup(TriState.FALSE);
        });
        bus.addListener((PlayerContainerEvent.Open event) -> {
            var run = current;
            if (run == null || !(event.getEntity() instanceof ServerPlayer player) || player.level() != run.level
                    || !run.players.containsKey(player.getUUID()) || !(event.getContainer() instanceof ChestMenu menu)
                    || !(menu.getContainer() instanceof RandomizableContainerBlockEntity box)) return;
            var pos = box.getBlockPos();
            var member = run.players.get(player.getUUID());
            if (member.player == player && member.up() && run.rules.caches.contains(pos)
                    && RaidCache.owned(run.level, pos, run.match) == box) run.searched.add(pos.immutable());
        });
    }

    static void begin(RaidRules rules, ServerLevel level, Collection<RaidLoop.Member> members) {
        current = new RaidRecap(rules, level, members);
    }

    static void leave(RaidRules rules, RaidLoop.Member member) {
        var run = current;
        if (run == null || rules != run.rules || run.players.remove(member.id) == null) return;
        run.retiredRescues += member.rescues;
        run.record(List.of(member), "退出或重连超时", false, false, false, run.retiredRescues
                + run.players.values().stream().mapToInt(m -> m.rescues).sum());
    }

    private boolean atPad(RaidLoop.Member member) {
        var p = member.player;
        return p != null && !p.hasDisconnected() && p.level() == level && member.up() && p.isAlive() && !p.isSpectator()
                && rules.pad.has(p.blockPosition());
    }

    private boolean arrivedWithTicket(RaidLoop.Member member) {
        if (players.get(member.id) != member || !atPad(member)) return false;
        try {
            var player = member.player;
            return TerminalItems.hasValidRaidTicket(player.getInventory(), RaidKit.available(player), match, ticketSerial);
        } catch (IllegalStateException failure) {
            LogUtils.getLogger().error("[cs2raid] cannot verify ticket slots for {}", member.id, failure);
            return false;
        }
    }

    static void finish(RaidRules rules, ServerLevel level, Collection<RaidLoop.Member> members,
                       String result, boolean success) {
        var run = current;
        if (run == null || rules != run.rules || level != run.level) return;
        current = null;
        // Calculate everyone at the same physical instant. The extraction trigger is only one teammate.
        boolean everyone = success && members.size() == run.party && members.stream().allMatch(run::atPad);
        boolean squadHasTicket = success && members.stream().anyMatch(run::arrivedWithTicket);
        int rescues = run.retiredRescues + members.stream().mapToInt(m -> m.rescues).sum();
        var roster = members.stream().filter(m -> run.players.remove(m.id, m)).toList();
        run.record(roster, result, success, everyone, squadHasTicket, rescues);
    }

    // Commit the entire squad's history and balances together, before reporting success.
    private void record(List<RaidLoop.Member> roster, String reason, boolean success, boolean everyone,
                        boolean squadHasTicket, int rescues) {
        var notices = new ArrayList<Runnable>();
        for (var member : roster) {
            try {
                var notice = stage(member, reason, success, success && atPad(member), everyone, squadHasTicket, rescues);
                if (notice != null) notices.add(notice);
            } catch (RuntimeException failure) {
                LogUtils.getLogger().error("[cs2raid] cannot calculate result for {}", member.id, failure);
                unconfirmed(member);
            }
        }
        if (notices.isEmpty()) return;
        try {
            TerminalAccess.flush(level.getServer());
        } catch (RuntimeException failure) {
            LogUtils.getLogger().error("[cs2raid] cannot commit result for match {}", match, failure);
            roster.forEach(RaidRecap::unconfirmed);
            return;
        }
        for (var notice : notices) {
            try {
                notice.run();
            } catch (RuntimeException failure) {
                LogUtils.getLogger().warn("[cs2raid] cannot show result for match {}", match, failure);
            }
        }
    }

    private static void unconfirmed(RaidLoop.Member member) {
        if (member.player != null && !member.player.hasDisconnected())
            member.tell("§e本次战绩暂未确认，请稍后查询或联系管理员。");
    }

    private Runnable stage(RaidLoop.Member m, String reason, boolean success, boolean arrived, boolean everyone,
                           boolean squadHasTicket, int rescues) {
        var server = level.getServer();
        int ticks = Math.clamp(RaidRules.LIMIT - rules.left, 0, RaidRules.LIMIT);
        var cargo = arrived ? RaidCollectibles.carried(m.player.getInventory(), RaidKit.available(m.player),
                match, credited) : RaidCollectibles.Tally.EMPTY;
        TerminalAccess.ensureLegacySynced(server, m.id);
        var result = new RaidRecords.Result(match, rules.mapVersion, party, rules.stage, ticks,
                reason, success, arrived, everyone, rescues, m.rescues, m.downs, searched.size(), rules.caches.size(), cargo);
        var row = RaidRecords.get(server).record(m.id, result);
        if (row == null) return null;
        var progression = TerminalProgression.get(server);
        if (arrived && cargo.points() > 0) progression.addExchangePoints(m.id, match, cargo.points());
        var ticketGrant = success && arrived && squadHasTicket
                ? progression.grantIcebreakerTicket(m.id, match) : null;
        return () -> {
            if (m.player == null || m.player.hasDisconnected()) return;
            m.tell("§b破冰船 · 用时 §f" + RaidRecords.duration(ticks) + "  阶段 " + rules.stage + "/7");
            m.tell("§7小队救援 " + rescues + " 次（你 " + m.rescues + " 次） · 个人倒地 " + m.downs
                    + " 次 · 已搜物资点 " + searched.size() + "/" + rules.caches.size());
            if (arrived) {
                m.tell("§e带出收藏品 " + cargo.count() + " 件 · 个人撤离得分 +" + cargo.points()
                        + "（当前可兑换积分 " + progression.exchangePoints(m.id) + "）");
            }
            if (ticketGrant == TerminalProgression.TicketGrant.GRANTED) {
                m.tell("§6[终点站] 小队成功带出港口通行证，已发放门票 +1（当前 "
                        + progression.tickets(m.id) + "/" + TerminalProgression.MAX_TICKETS + "）");
            } else if (ticketGrant == TerminalProgression.TicketGrant.ALREADY_AT_CAP) {
                m.tell("§e[终点站] 小队带出港口通行证，你的门票已达上限"
                        + (progression.reserved(m.id) > 0 ? "（含预扣门票）" : ""));
            }
            if (success) m.tell(arrived ? "§6" + result.awards() + " · " + row.getString("Comparison")
                    : "§7小队撤离成功 · 你未在 H 区站立撤离，不计个人最佳");
        };
    }
}
