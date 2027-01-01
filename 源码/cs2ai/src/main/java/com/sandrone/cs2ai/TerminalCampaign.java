package com.sandrone.cs2ai;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.OnDatapackSyncEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** One instance per server. The staging list never owns a live player's inventory. */
final class TerminalCampaign implements TerminalAccess.CampaignProvider {
    static final String MEMBER = "cs2_terminal_member";
    static final String PLAYING = "cs2_terminal";
    private static TerminalCampaign current;
    final MinecraftServer server;
    final ServerLevel level;
    private final RaidWorld journal;
    private final Map<UUID, Seat> members = new LinkedHashMap<>();
    private final Set<ServerPlayer> viewers = new HashSet<>();
    private TerminalArsenal catalog;
    private TerminalSite site;
    private TerminalRun run;
    private boolean closing, dirty;
    int revision;

    static final class Seat {
        final UUID id;
        ServerPlayer player;
        final TerminalKit kit = new TerminalKit();
        final TerminalRations rations = new TerminalRations();
        boolean ready, equipped, fallen;
        int disconnectedUntil;
        TerminalKit.Order order;
        Seat(ServerPlayer player) {
            this.player = player;
            this.id = player.getUUID();
        }
        boolean online() { return player != null && disconnectedUntil == 0 && !player.hasDisconnected(); }
        boolean standing() { return !fallen && online() && player.isAlive() && !player.isSpectator(); }
    }

    static void register(IEventBus bus) {
        bus.addListener((ServerStartedEvent e) -> {
            try {
                current = new TerminalCampaign(e.getServer());
                current.reload();
            } catch (RuntimeException error) {
                LogUtils.getLogger().error("[cs2terminal] cannot recover campaign journal", error);
            }
        });
        bus.addListener((OnDatapackSyncEvent e) -> {
            if (current != null && e.getPlayer() == null) current.dirty = true;
        });
        bus.addListener((ServerTickEvent.Post e) -> {
            if (current != null && current.server == e.getServer()) current.tick();
        });
        bus.addListener(EventPriority.HIGHEST, (ServerStoppingEvent e) -> {
            if (current != null) current.finish(false, true, "服务器停服，出击已取消");
        });
        bus.addListener((ServerStoppedEvent e) -> current = null);
        bus.addListener(EventPriority.LOW, (PlayerEvent.PlayerLoggedInEvent e) -> {
            if (current != null && e.getEntity() instanceof ServerPlayer p) current.login(p);
        });
        bus.addListener(EventPriority.HIGHEST, (PlayerEvent.PlayerLoggedOutEvent e) -> {
            if (current != null && e.getEntity() instanceof ServerPlayer p) current.disconnect(p);
        });
        TerminalEvents.register(bus);
    }

    static TerminalCampaign get() { return current; }
    static TerminalRun match() { return current == null || current.closing ? null : current.run; }
    private TerminalCampaign(MinecraftServer server) {
        this.server = server;
        level = server.overworld();
        journal = RaidWorld.terminal(level);
        if (journal.active()) journal.reset(level);
    }

    private void reload() {
        if (run != null || closing) return;
        dirty = false;
        catalog = null;
        site = null;
        try {
            site = TerminalSite.load(server.getResourceManager());
        } catch (RuntimeException error) {
            LogUtils.getLogger().error("[cs2terminal] invalid placement", error);
        }
        TerminalAccess.registerCampaignProvider(site == null ? null : this);
        if (site == null && !members.isEmpty()) finish(false, true, "地图暂不可用，已退出小队");
        for (var seat : members.values()) {
            seat.ready = false;
            seat.kit.reconcile(arsenal());
        }
        revision++;
    }

    TerminalArsenal arsenal() {
        if (catalog == null) catalog = new TerminalArsenal(server.registryAccess());
        return catalog;
    }

    List<Seat> roster() { return List.copyOf(members.values()); }
    int size() { return members.size(); }
    Seat seat(ServerPlayer p) {
        var seat = members.get(p.getUUID());
        return seat != null && seat.player == p ? seat : null;
    }
    boolean staging() { return current == this && site != null && run == null && !closing && !journal.active(); }
    @Override public boolean active() { return run != null; }
    @Override public String mapId() { return "terminal"; }
    @Override public String lobbyStatus(ServerPlayer p) {
        if (site == null) return "终点站尚未部署";
        if (!staging()) return "港区正在行动中";
        return "小队 " + size() + "/3 · " + (seat(p) != null ? "已加入" : size() >= 3 ? "人数已满" : "可加入");
    }
    @Override public boolean isStandingMember(ServerPlayer player, UUID id) {
        var seat = seat(player);
        return run != null && run.id.equals(id) && seat != null && seat.standing() && player.level() == level;
    }
    @Override public boolean atExtraction(ServerPlayer player, UUID id) {
        return isStandingMember(player, id) && run.mission.boarding() && !run.mission.refused()
                && site.aboard(player.position());
    }

    int inspect(net.minecraft.commands.CommandSourceStack source) {
        if (!staging()) {
            source.sendFailure(Component.literal(site == null ? "终点站尚未部署" : "终点站正在使用中"));
            return 0;
        }
        try {
            var snapshots = site.snapshot(level);
            var equipment = new TerminalArsenal(server.registryAccess());
            TerminalKit.emergency(equipment);
            source.sendSuccess(() -> Component.literal("终点站 · " + site.point("spawn").toShortString()
                    + " · 机关 " + snapshots.size() + " 格 · 主武器 " + equipment.list(false).size()
                    + " · 副武器 " + equipment.list(true).size()), false);
            return 1;
        } catch (RuntimeException error) {
            LogUtils.getLogger().error("[cs2terminal] failed site check", error);
            source.sendFailure(Component.literal("终点站地图或枪械校验失败，请检查服务器日志"));
            return 0;
        }
    }

    static boolean tell(ServerPlayer p, String message) {
        p.sendSystemMessage(Component.literal(message));
        return false;
    }

    @Override public boolean openStaging(ServerPlayer player) {
        if (seat(player) != null && run != null) return tell(player, run.mission.status(player));
        if (!staging()) return tell(player, lobbyStatus(player));
        if (!InventorySnapshot.safeMenu(player)) return tell(player, "请先关闭当前容器");
        TerminalMenu.open(this, player);
        return true;
    }

    boolean join(ServerPlayer p) {
        if (!staging() || seat(p) != null || size() >= 3) return tell(p, lobbyStatus(p));
        if (journal.pending(p.getUUID()) || p.getTags().contains("cs2_raid_member")
                || p.getTags().contains("cs2_icebreaker") || p.getTags().contains(PLAYING) || p.isSpectator()
                || !RaidLoop.availableForTerminal(p) || !InventorySnapshot.safeMenu(p))
            return tell(p, "请先结束其他对局，再加入终点站");
        RaidOwnership.claim(p);
        p.addTag(MEMBER);
        members.put(p.getUUID(), new Seat(p));
        TerminalRun.weather(p, true);
        changed();
        return true;
    }

    private void changed() {
        if (run == null) members.values().forEach(m -> m.ready = false);
        revision++;
    }

    private List<TerminalAccess.SquadMember> squad() {
        return members.values().stream().map(s -> new TerminalAccess.SquadMember(s.id, s.player.getScoreboardName(), s.kit.alpha)).toList();
    }

    private String problem(Seat s) {
        if (!s.standing() || !RaidLoop.availableForTerminal(s.player) || !s.player.getTags().contains(MEMBER)
                || journal.pending(s.id) || !InventorySnapshot.safeMenu(s.player)) return "暂时不能出击";
        if (s.kit.face == TerminalKit.Face.VISION && !RaidVisionWire.supported(s.player)) return "夜视仪需要更新客户端模组";
        return s.kit.validate(arsenal());
    }

    boolean ready(ServerPlayer p) {
        var s = seat(p);
        if (!staging() || s == null) return tell(p, "请先加入终点站小队");
        if (!s.ready) {
            String error = problem(s);
            if (!error.isEmpty()) return tell(p, error);
            var check = TerminalAccess.preflightSquad(server, List.of(new TerminalAccess.SquadMember(s.id,
                    s.player.getScoreboardName(), s.kit.alpha)));
            if (!check.ok()) return tell(p, String.join("，", check.errors()));
        }
        s.ready = !s.ready;
        revision++;
        return true;
    }

    boolean start(ServerPlayer caller) {
        if (!staging() || seat(caller) == null) return tell(caller, "请先加入终点站小队");
        if (dirty || members.values().stream().anyMatch(m -> !m.ready)) return tell(caller, "请等待全员准备");
        var squad = squad();
        var check = TerminalAccess.preflightSquad(server, squad);
        if (!check.ok()) return tell(caller, String.join("，", check.errors()));
        try {
            // Re-resolve registered parts, ammunition and every player's order before charging anyone.
            catalog = new TerminalArsenal(server.registryAccess());
            var emergency = TerminalKit.emergency(catalog);
            var party = new ArrayList<ServerPlayer>();
            for (var member : members.values()) {
                var reason = problem(member);
                if (!reason.isEmpty()) {
                    member.ready = false;
                    revision++;
                    return tell(caller, member.player.getScoreboardName() + " · " + reason);
                }
                member.order = member.kit.pack(catalog);
                party.add(member.player);
            }
            var next = new TerminalRun(this, site);
            var snapshot = site.snapshot(level);
            journal.beginTerminal(level, party, snapshot);
            run = next;
            TerminalAccess.beginTerminalRun(server, run.id, squad);
            int index = 0;
            for (var s : members.values()) {
                var p = s.player;
                RaidWorldPlayer.clearForEntry(p, journal);
                p.removeAllEffects();
                p.setAbsorptionAmount(0);
                p.clearFire();
                p.setTicksFrozen(0);
                p.stopRiding();
                InventorySnapshot.setMode(p, GameType.ADVENTURE);
                p.setInvulnerable(false);
                p.setHealth(p.getMaxHealth());
                p.removeTag("cs2_raid_down");
                // Shared raid tag activates the existing input, footsteps, spectator and grenade contracts.
                p.addTag("cs2_icebreaker");
                p.addTag(PLAYING);
                RaidKitSlots.set(p, TerminalKit.SIZE);
                emergency.issue(p);
                s.rations.enter(p, s.order.provisions());
                var start = site.feet("spawn").add(index++ - (size() - 1) * .5, 0, 0);
                p.teleportTo(level, start.x, start.y, start.z, 90, 0);
                p.setDeltaMovement(0, 0, 0);
                p.resetFallDistance();
                run.enter(s);
            }
            run.begin();
            revision++;
            return true;
        } catch (RuntimeException | LinkageError error) {
            LogUtils.getLogger().error("[cs2terminal] cannot start campaign", error);
            if (run != null) finish(false, true, "出击已取消，请联系管理员检查地图与装备");
            else {
                changed();
                tell(caller, "出击前检查失败，未扣通行证，请联系管理员");
            }
            return false;
        }
    }

    static boolean ownsAtmosphere(ServerPlayer p) {
        return p != null && (p.getTags().contains(MEMBER) || p.getTags().contains(PLAYING)
                || current != null && current.watching(p));
    }

    private boolean watching(ServerPlayer p) {
        if (run == null || closing || p.level() != level || !p.isSpectator() || seat(p) != null) return false;
        if (p.getCamera() instanceof ServerPlayer target && target != p) {
            var viewed = seat(target);
            return viewed != null && viewed.online();
        }
        // The caster can briefly have no target while FairPlay finds the next survivor.
        return p.getCamera() == p && p.getTags().contains("cs2_terminal_casting");
    }

    private void syncViewers() {
        for (var viewer : server.getPlayerList().getPlayers()) {
            if (watching(viewer)) {
                if (viewers.add(viewer)) TerminalRun.weather(viewer, true);
            } else if (viewers.remove(viewer) && seat(viewer) == null && !RaidLoop.ownsAtmosphere(viewer)) {
                TerminalRun.weather(viewer, false);
            }
        }
    }

    private void tick() {
        if (run == null) {
            if (dirty) reload();
            return;
        }
        try {
            syncViewers();
            int now = server.getTickCount();
            for (var s : roster()) {
                if (s.disconnectedUntil == 0 && !s.online()) disconnect(s.player);
                if (s.disconnectedUntil > 0 && now - s.disconnectedUntil >= 0) {
                    members.remove(s.id);
                    run.broadcast(s.player.getScoreboardName() + " 已离队");
                }
            }
            if (members.values().stream().noneMatch(s -> !s.fallen)) finish(false, false, "全队阵亡");
            else if (run.mission.boarding() || run.mission.preparing() || members.values().stream().anyMatch(s -> !s.fallen && s.online())) run.tick();
        } catch (RuntimeException | LinkageError error) {
            LogUtils.getLogger().error("[cs2terminal] aborting campaign", error);
            finish(false, true, "行动中止");
        }
    }

    private void login(ServerPlayer p) {
        var member = members.get(p.getUUID());
        if (run != null && member != null && member.disconnectedUntil > server.getTickCount()
                && journal.pending(p.getUUID()) && p.getTags().contains(PLAYING)) {
            member.player = p;
            member.disconnectedUntil = 0;
            RaidOwnership.claim(p);
            p.addTag(MEMBER);
            run.enter(member);
            return;
        }
        if (member != null && (member.player != p || member.disconnectedUntil > 0)) members.remove(member.id);
        if (journal.pending(p.getUUID())) restore(List.of(p));
        else if (p.getTags().contains(MEMBER) || p.getTags().contains(PLAYING)) release(p);
    }

    private void disconnect(ServerPlayer p) {
        viewers.remove(p);
        var s = seat(p);
        if (s == null || closing) return;
        if (run == null) { leave(p); return; }
        run.detach(s);
        s.disconnectedUntil = server.getTickCount() + 1200;
        run.broadcast(p.getScoreboardName() + " 已掉线，保留席位 60 秒");
    }

    boolean leave(ServerPlayer p) {
        var member = seat(p);
        if (member == null || closing) return false;
        if (run != null) run.detach(member);
        members.remove(member.id);
        if (p.containerMenu instanceof TerminalMenu) p.closeContainer();
        if (run != null) restore(List.of(p));
        else release(p);
        changed();
        return true;
    }

    private static void release(ServerPlayer p) {
        p.removeTag(MEMBER);
        p.removeTag(PLAYING);
        RaidOwnership.release(p);
        TerminalRun.weather(p, false);
    }

    private void restore(List<ServerPlayer> players) {
        var failed = journal.restoreParty(players);
        for (var p : players) {
            if (!journal.pending(p.getUUID())) release(p);
            if (!p.hasDisconnected()) {
                RaidVisionWire.sync(p, false);
                RaidDoorWire.sync(p, false);
                if (journal.pending(p.getUUID())) TerminalRun.weather(p, false);
            }
            if (failed.containsKey(p)) {
                LogUtils.getLogger().error("[cs2terminal] recovery pending for {}", p.getUUID(), failed.get(p));
                tell(p, "战前背包已保留，请重新登录恢复");
            }
        }
    }

    void finish(boolean success, boolean refund, String reason) {
        if (closing) return;
        closing = true;
        var active = run;
        if (active != null && success && active.mission.refused()) {
            success = false;
            reason = TerminalGuard.Response.REFUSE.notice;
        }
        var party = members.values().stream().filter(Seat::online).map(s -> s.player).toList();
        try {
            if (active != null) {
                try {
                    if (refund) TerminalAccess.abortAndRefundTerminalRun(server, active.id);
                    else {
                        var result = TerminalAccess.settleTerminalRun(server, active.id, success);
                        reason = switch (result.ending()) {
                            case FAILED -> reason;
                            case SAVIOR_TRUTH -> "携证撤离 · 真相结局";
                            case NORMAL_ESCAPE -> "撤离成功";
                        };
                    }
                } catch (RuntimeException error) {
                    LogUtils.getLogger().error("[cs2terminal] settlement deferred", error);
                    reason = "结算待恢复，请联系管理员";
                } finally {
                    try { active.clear(); }
                    finally { restore(party); }
                }
            } else {
                party.forEach(TerminalCampaign::release);
            }
            for (var p : party) {
                if (p.containerMenu instanceof TerminalMenu) p.closeContainer();
                tell(p, "终点站 · " + reason);
            }
        } finally {
            members.clear();
            run = null;
            for (var viewer : viewers) {
                if (!RaidLoop.ownsAtmosphere(viewer)) TerminalRun.weather(viewer, false);
            }
            viewers.clear();
            revision++;
            try {
                if (active != null) journal.reset(level);
            } catch (RuntimeException error) {
                LogUtils.getLogger().error("[cs2terminal] failed to restore site, disabled until recovery", error);
            } finally {
                closing = false;
            }
        }
    }
}
