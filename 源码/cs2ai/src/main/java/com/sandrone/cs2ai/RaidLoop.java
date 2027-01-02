package com.sandrone.cs2ai;

import com.mojang.logging.LogUtils;
import com.tacz.guns.api.event.common.GunFireEvent;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ClientboundGameEventPacket;
import net.minecraft.network.protocol.game.ClientboundSetTimePacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.ScoreHolder;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.ICancellableEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.item.ItemTossEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingEntityUseItemEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.payload.ClientboundCustomSetTimePayload;

/** One physical ship per overworld. All transitions, including menu callbacks, run on its server thread. */
public final class RaidLoop {
    private static final String MASK = "cs2_gasmask_active", DOWN = "cs2_raid_down", TOKEN = "cs2ai_raid_item";
    private static final String STOCK = "cs2ai_raid_station";
    private static final Map<UUID, Member> squad = new LinkedHashMap<>();
    // Outlives a spectator leaving the squad. The next raid must never inherit these boxes.
    private static final Map<UUID, CorpseLoot.PlayerBox> fallen = new LinkedHashMap<>();
    private static final java.util.Map<UUID, RaidSceneWire.State> scenes = new java.util.HashMap<>();
    private static final Set<UUID> atmosphereViewers = new HashSet<>();
    private static final ReconnectWindow reconnect = new ReconnectWindow();
    private static ServerLevel level;
    private static RaidWorld world;
    private static RaidRules run;
    private static RaidZones zones;
    private static boolean closing;
    private static ServerPlayer sendingAtmosphere;

    // A null hand denotes the free bench. The exact held stack must survive the entire kit action.
    record Repair(Vec3 origin, InteractionHand hand, ItemStack kit) {
        boolean bench() { return hand == null; }
    }

    private static RaidBallot ballot = new RaidBallot();

    static final class Member {
        final UUID id;
        final String name;
        ServerPlayer player;
        InventorySnapshot.Menu detached;
        List<ItemStack> offlineGear = List.of();
        Vec3 offlinePosition;
        int rescues, downs;
        final RaidKit.Cart cart = new RaidKit.Cart();
        boolean supplied, repaired, dead, visionGranted;
        int bleed, stay, progress, slot, noticeTicks;
        long benchClick = Long.MIN_VALUE, doorClick = Long.MIN_VALUE;
        Vec3 anchor;
        RaidRules.Gate gate;
        RaidDoors.Action door;
        Repair repair;
        BlockPos signal;
        Vec3 signalFrom;
        Member target;
        Member(ServerPlayer player) {
            this.player = player;
            id = player == null ? null : player.getUUID();
            name = player == null ? "" : player.getScoreboardName();
        }
        boolean up() { return !dead && bleed == 0; }
        void syncVision(boolean force) {
            if (player == null || !RaidKit.nightVision(cart)) return;
            boolean permitted = up() && player.isAlive() && !player.isSpectator() && player.level() == level;
            if (force || permitted != visionGranted) {
                RaidVisionWire.sync(player, permitted);
                visionGranted = permitted;
            }
        }
        boolean usingDoor(long tick) { return doorClick == tick || gate != null || door != null || signal != null; }
        void cancel() {
            var active = repair;
            progress = 0;
            signal = null;
            signalFrom = null;
            gate = null;
            door = null;
            target = null;
            repair = null;
            if (active != null && !active.bench() && player != null && player.getUseItem() == active.kit()) {
                player.stopUsingItem();
            }
        }
        void tell(String text) { if (player != null) player.sendSystemMessage(Component.literal(text)); }

        void notice(String text) {
            noticeTicks = 40;
            player.displayClientMessage(Component.literal(text), true);
        }

        // The member survives disconnects. Consume the rescue opportunity only on entry to bleed.
        void startBleed(Vec3 position, Consumer<Pose> forcePose) {
            if (!up()) return;
            cancel();
            if (downs >= RaidRules.MAX_DOWNS) {
                dead = true;
                anchor = null;
                stay = noticeTicks = 0;
                forcePose.accept(null);
                return;
            }
            ++downs;
            noticeTicks = 0;
            bleed = RaidRules.BLEED;
            anchor = position;
            stay = 0;
            forcePose.accept(Pose.SWIMMING);
        }

        boolean beingRescued(Iterable<Member> team) {
            for (var h : team) if (h.up() && h.target == this) return true;
            return false;
        }

        boolean stepBleed(Iterable<Member> team, Consumer<Pose> forcePose) {
            if (bleed <= 0) return false;
            if (!beingRescued(team) && --bleed == 0) {
                dead = true;
                forcePose.accept(null);
                return true;
            }
            forcePose.accept(Pose.SWIMMING);
            return false;
        }

        boolean stepRescue(Iterable<Member> team, Consumer<Pose> forceTargetPose) {
            if (++progress < RaidRules.RESCUE) return false;
            ++rescues;
            var rescued = target;
            rescued.bleed = 0;
            forceTargetPose.accept(null);
            // A second helper must not carry progress into the next knockdown.
            for (var h : team) if (h.target == rescued) h.cancel();
            return true;
        }

        String bleedStatus(Iterable<Member> team) {
            return "§c倒地 " + Math.ceilDiv(bleed, 20) + "s"
                    + (beingRescued(team) ? " §a救援中 · 流血倒计时已锁定" : "");
        }

        String startRepair(RaidRules rules, Repair action, int selected, Function<EquipmentSlot, ItemStack> equipped) {
            if (!up()) return "倒地时无法修补";
            if (action.bench()) {
                if (rules.stage < 2) return "尚未到达此阶段";
                if (!rules.nearRepairBench(action.origin())) return "请靠近护甲检修台";
                if (repaired) return "本局已使用免费护甲检修台";
            } else if (!RaidKit.isRepairKit(action.kit())) return "请手持护甲维修套件";
            if (!RaidArmor.damaged(equipped)) return "§7当前护甲完好，无需修补";
            cancel();
            noticeTicks = 0;
            slot = selected;
            repair = action;
            return null;
        }

        boolean stepRepair(RaidRules rules, int selected, Vec3 position, ItemStack using,
                           Function<EquipmentSlot, ItemStack> equipped) {
            if (repair == null) return false;
            boolean valid = repair.bench() ? !repaired && rules.stage >= 2 && rules.nearRepairBench(position)
                    : using == repair.kit() && RaidKit.isRepairKit(using) && position.distanceToSqr(repair.origin()) <= 4;
            if (!valid || !up() || slot != selected) {
                cancel();
                return false;
            }
            if (++progress < RaidRules.REPAIR_TICKS) return false;
            boolean free = repair.bench();
            cancel();
            if (!RaidArmor.damaged(equipped)) return false;
            RaidArmor.repair(equipped);
            if (free) repaired = true;
            else using.shrink(1);
            return true;
        }

        void startDoor(RaidRules rules, BlockPos lower, BlockState state, int selected) {
            if (!up() || !RaidDoors.handOpenable(state) || state.getValue(DoorBlock.HALF) != DoubleBlockHalf.LOWER
                    || door != null && door.pos().equals(lower)) return;
            cancel();
            slot = selected;
            boolean open = !state.getValue(DoorBlock.OPEN);
            door = new RaidDoors.Action(lower.immutable(), open,
                    open ? rules.normalDoorOpenTicks : rules.normalDoorCloseTicks);
        }

        RaidDoors.Action stepDoor(int selected, Vec3 from, BlockState state, double reach) {
            if (door == null) return null;
            if (!up() || slot != selected || !door.valid(state, from, reach)) {
                cancel();
                return null;
            }
            if (++progress < door.ticks()) return null;
            var completed = door;
            cancel();
            return completed;
        }
    }

    static void interrupt(Member m, ICancellableEvent e) {
        if (m == null) return;
        m.cancel();
        if (!m.up()) e.setCanceled(true);
    }

    static void register() {
        var bus = NeoForge.EVENT_BUS;
        RaidRecap.register(bus);
        bus.addListener((ServerStartedEvent e) -> {
            level = e.getServer().overworld();
            try {
                world = RaidWorld.get(level);
            } catch (RuntimeException failure) {
                world = null;
                LogUtils.getLogger().error("[cs2raid] Cannot load original journal. Raids disabled until restart", failure);
                return;
            }
            if (world.active()) {
                try {
                    RaidZones.recover(level);
                } finally {
                    world.reset(level);
                }
                if (!world.active()) LogUtils.getLogger().info("[cs2raid] restored interrupted raid");
            }
        });
        bus.addListener(EventPriority.HIGHEST, (ServerStoppingEvent e) -> finish("停服，已结束对局"));
        // A crashed integrated server can skip ServerStoppingEvent. Never resume its in-memory
        // squad in another world. The next start replays only that world's recovery journal.
        bus.addListener((ServerStoppedEvent e) -> {
            resetSession();
            level = null;
            world = null;
        });
        bus.addListener((PlayerEvent.PlayerLoggedInEvent e) -> {
            if (e.getEntity() instanceof ServerPlayer p && level != null) login(p);
        });
        bus.addListener(EventPriority.HIGHEST, (PlayerEvent.PlayerLoggedOutEvent e) -> {
            if (e.getEntity() instanceof ServerPlayer p) disconnect(p);
        });
        bus.addListener((EntityTickEvent.Pre e) -> {
            var entity = e.getEntity();
            if (entity.level() != level || !reconnect.paused() || entity.getTags().contains(TerminalCampaign.PLAYING)) return;
            if (entity instanceof TrainingBot bot && bot.raidMatch == zones
                    || entity.getTags().contains(RaidZones.SHOT)) e.setCanceled(true);
        });
        bus.addListener((RegisterCommandsEvent e) -> {
            var root = Commands.literal("cs2raid").executes(c -> command(c.getSource().getPlayerOrException(), "lobby"));
            for (String action : List.of("lobby", "join", "shop", "ready", "leave", "status", "guide", "mask", "use",
                    "rescue", "cancel", "extract", "forfeit")) {
                root.then(Commands.literal(action).executes(c -> command(c.getSource().getPlayerOrException(), action)));
            }
            root.then(Commands.literal("ticket").executes(c -> TerminalCommands.showStatus(c.getSource().getPlayerOrException())));
            root.then(Commands.literal("exchange").executes(c -> TerminalCommands.exchange(c.getSource().getPlayerOrException())));
            root.then(Commands.literal("preflight").requires(c -> c.hasPermission(2))
                    .executes(c -> preflight(c.getSource(), 1))
                    .then(Commands.argument("page", com.mojang.brigadier.arguments.IntegerArgumentType.integer(1))
                            .executes(c -> preflight(c.getSource(), c.getArgument("page", Integer.class)))));
            root.then(Commands.literal("encounter").requires(c -> c.hasPermission(2)).executes(c -> {
                if (zones == null) return 0;
                String report = zones.deployment.describe() + " " + zones.events.status();
                c.getSource().sendSuccess(() -> Component.literal(report), false);
                return 1;
            }));
            root.then(Commands.literal("vote")
                    .then(Commands.argument("round", net.minecraft.commands.arguments.UuidArgument.uuid())
                            .then(Commands.argument("choice", com.mojang.brigadier.arguments.StringArgumentType.word())
                                    .executes(c -> vote(c.getSource().getPlayerOrException(),
                                            net.minecraft.commands.arguments.UuidArgument.getUuid(c, "round"),
                                            com.mojang.brigadier.arguments.StringArgumentType.getString(c, "choice"))))));
            root.then(Commands.literal("stop").requires(c -> c.hasPermission(2)).executes(c -> {
                finish("管理终止，撤离失败");
                return 1;
            }));
            e.getDispatcher().register(root);
        });
        bus.addListener((ServerTickEvent.Post e) -> {
            if (run == null) return;
            try { tick(); }
            catch (RuntimeException failure) {
                LogUtils.getLogger().error("[cs2raid] aborting raid", failure);
                finish("运行异常，撤离失败");
            }
        });
        bus.addListener(EventPriority.HIGHEST, RaidLoop::block);
        // Carry On also fires BreakEvent before moving a block entity.
        bus.addListener(EventPriority.HIGHEST, (net.neoforged.neoforge.event.level.BlockEvent.BreakEvent event) -> {
            if (run != null && event.getLevel() == level && run.caches.contains(event.getPos())
                    && RaidCache.owned(level, event.getPos(), world.lootRun()) != null) event.setCanceled(true);
        });
        bus.addListener((net.neoforged.neoforge.event.level.ExplosionEvent.Detonate event) -> {
            if (run != null && event.getLevel() == level)
                event.getAffectedBlocks().removeIf(pos -> run.caches.contains(pos)
                        && RaidCache.owned(level, pos, world.lootRun()) != null);
        });
        // Iron ingots have no built-in use timer. Keep vanilla's use/release packets
        // and stop using explicitly on completion, before the item timer can expire.
        bus.addListener((LivingEntityUseItemEvent.Start e) -> {
            Member m = member(e.getEntity());
            if (m != null && m.repair != null && e.getItem() == m.repair.kit() && !m.repair.bench())
                e.setDuration(RaidRules.REPAIR_TICKS + 2);
        });
        bus.addListener(EventPriority.HIGHEST, (PlayerInteractEvent.RightClickItem e) -> {
            Member m = member(e.getEntity());
            if (m == null) return;
            // A vanilla iron block can produce both use-on and use-item for the same click.
            // Never turn a rejected free repair into a paid repair or a flare launch.
            boolean bench = m.benchClick == level.getGameTime();
            // A single click on an inert panel may issue use-on followed by use-item. Neither
            // the duplicate nor an off-hand packet should cancel the timed door interaction.
            if (m.usingDoor(level.getGameTime())) {
                e.setCanceled(true);
                e.setCancellationResult(InteractionResult.SUCCESS);
                return;
            }
            boolean kit = RaidKit.isRepairKit(e.getItemStack());
            if (!m.up() || bench || kit || "green_flare".equals(token(e.getItemStack()))) {
                e.setCanceled(true);
                e.setCancellationResult(InteractionResult.SUCCESS);
                if (!m.up() || bench) return;
                if (kit) startRepair(m, e.getHand());
                else extract(m);
            } else if (m.repair == null) m.cancel();
        });
        bus.addListener(EventPriority.HIGHEST, (PlayerInteractEvent.EntityInteractSpecific e) -> {
            Member m = member(e.getEntity());
            if (m != null && !m.up()) e.setCanceled(true);
        });
        bus.addListener(EventPriority.HIGHEST, (PlayerInteractEvent.EntityInteract e) -> {
            Member m = member(e.getEntity()), other = member(e.getTarget());
            if (m == null) return;
            if (!m.up() || other != null && other.bleed > 0) {
                e.setCanceled(true);
                e.setCancellationResult(InteractionResult.SUCCESS);
                if (m.up() && other != null && e.getHand() == InteractionHand.MAIN_HAND) rescue(m, other);
            }
        });
        bus.addListener(EventPriority.HIGHEST, (GunFireEvent e) -> interrupt(member(e.getShooter()), e));
        bus.addListener(EventPriority.HIGHEST, (AttackEntityEvent e) -> interrupt(member(e.getEntity()), e));
        bus.addListener(EventPriority.HIGHEST, (LivingIncomingDamageEvent e) -> interrupt(member(e.getEntity()), e));
        bus.addListener(EventPriority.HIGHEST, (LivingDeathEvent e) -> {
            Member m = member(e.getEntity());
            if (m == null) return;
            e.setCanceled(true);
            down(m, RaidDamage.cause(m.player, e.getSource()));
        });
        bus.addListener((net.neoforged.neoforge.event.entity.EntityJoinLevelEvent e) -> {
            if (e.loadedFromDisk() && e.getEntity().getTags().contains("cs2_raid_drop")) e.setCanceled(true);
        });
        bus.addListener(EventPriority.HIGHEST, (ItemTossEvent e) -> {
            Member m = member(e.getPlayer());
            if (m == null) return;
            ItemStack stack = e.getEntity().getItem();
            if (!token(stack).isEmpty() || !m.up()) {
                e.setCanceled(true);
                if (!RaidKit.give(m.player, stack.copy())) {
                    // No re-toss recursion when a mod has locked the originating slot mid-click.
                    e.setCanceled(false);
                    e.getEntity().addTag("cs2_raid_drop");
                }
            } else e.getEntity().addTag("cs2_raid_drop");
        });
    }

    static boolean canLoot(ServerPlayer p, RaidRules raid) {
        var m = member(p);
        return run == raid && m != null && m.up() && !p.hasDisconnected() && RaidZones.standing(p);
    }

    private static Member member(Object entity) {
        if (run == null || closing || !(entity instanceof ServerPlayer p)) return null;
        var m = squad.get(p.getUUID());
        return m != null && m.player == p ? m : null;
    }

    static void lowArmor(ServerPlayer player) {
        var m = member(player);
        if (m != null) m.notice("§c护甲耐久低于 25%，请维修或换甲");
    }

    private static int score(ScoreHolder holder, String name) {
        var board = level.getServer().getScoreboard();
        var objective = board.getObjective(name);
        if (objective == null) return 0;
        var s = board.getPlayerScoreInfo(holder, objective);
        return s == null ? 0 : s.value();
    }

    private static boolean eligible(ServerPlayer p) {
        if (p.getTeam() != null && List.of("cs2_t", "cs2_ct", "cs2_cast").contains(p.getTeam().getName())) return false;
        return p.isAlive() && p.level() == level && !p.hasDisconnected()
                && score(p, "cs2_inmatch") == 0 && score(p, "cs2_dm") == 0 && score(p, "cs2_pve") == 0
                && idle(score(ScoreHolder.forNameOnly("#state"), "cs2_state")) && RaidOwnership.available(p);
    }

    static boolean availableForTerminal(ServerPlayer p) {
        return level != null && world != null && !world.pending(p.getUUID()) && !squad.containsKey(p.getUUID())
                && eligible(p);
    }

    static boolean idle(int phase) { return phase == 0 || phase == 7; }

    static String lobbyStatus(ServerPlayer p) {
        return RaidStatus.describe(p, level, world, run, squad, closing, level != null && eligible(p));
    }

    static boolean paused() { return reconnect.paused(); }

    private static int command(ServerPlayer p, String action) {
        if (p.getTags().contains(TerminalCampaign.MEMBER) || p.getTags().contains(TerminalCampaign.PLAYING)) {
            p.sendSystemMessage(Component.literal("请先用 /cs2terminal leave 退出终点站"));
            return 0;
        }
        if (action.equals("guide")) { RaidGuide.show(p); return 1; }
        if (action.equals("leave")) { leave(p); return 1; }
        var m = squad.get(p.getUUID());
        if (action.equals("lobby") && run == null && !closing) {
            if (m == null) RaidKitMenu.preview(p);
            else RaidKit.open(p, m.cart, RaidRules.budget(squad.size()));
            return 1;
        }
        if (run == null && !closing && (action.equals("join") || action.equals("shop"))) {
            if (m == null) {
                if (world == null || squad.size() >= 4 || !eligible(p) || world.active() || world.pending(p.getUUID())) {
                    p.sendSystemMessage(Component.literal(lobbyStatus(p)));
                    return 0;
                }
                try {
                    if (squad.isEmpty()) RaidKit.load(level.getServer());
                } catch (RuntimeException ex) {
                    LogUtils.getLogger().warn("[cs2raid] loadout unavailable", ex);
                    p.sendSystemMessage(Component.literal("破冰船配装暂不可用，请联系管理员。"));
                    return 0;
                }
                squad.put(p.getUUID(), new Member(p));
                try {
                    resize();
                    RaidOwnership.claim(p);
                } catch (RuntimeException failure) {
                    squad.remove(p.getUUID());
                    RaidOwnership.release(p);
                    LogUtils.getLogger().warn("[cs2raid] failed to join", failure);
                    p.sendSystemMessage(Component.literal("无法进入战备配装，请稍后重试。"));
                    return 0;
                }
            } else RaidKit.open(p, m.cart, RaidRules.budget(squad.size()));
            return 1;
        }
        if (m == null) {
            p.sendSystemMessage(Component.literal(run != null ? "对局进行中" : "使用 /cs2raid join 加入战前配装"));
            return 0;
        }
        if (run == null) {
            if (action.equals("ready")) ready(p);
            else {
                m.tell("准备中 " + squad.size() + " 人 · 每人 " + RaidRules.budget(squad.size()) + " 分");
                if (action.equals("status")) {
                    for (var line : RaidKitMenu.withBuyers(seats())) m.tell(line);
                }
            }
            return 1;
        }
        if (action.equals("forfeit")) return openVote(p);
        if (action.equals("status")) {
            RaidSupplies.describe(run, p, squad.values(), fallen.values());
            String optional = zones.events.status();
            if (!optional.isEmpty()) m.tell("§b" + optional);
            if (ballot.id != null && !m.dead) votePrompt(p);
        }
        if (!m.up() || action.equals("status")) m.tell(status(m));
        else switch (action) {
            case "cancel" -> m.cancel();
            case "mask" -> {
                if (!RaidKit.mask(m.cart)) m.tell("未购买防毒面具");
                else {
                    if (!p.removeTag(MASK)) p.addTag(MASK);
                    m.tell(p.getTags().contains(MASK) ? "已佩戴防毒面具" : "已摘下面具");
                }
            }
            case "extract" -> extract(m);
            case "rescue" -> {
                var other = squad.values().stream().filter(t -> canRescue(m, t))
                        .min(java.util.Comparator.comparingDouble(t -> t.player.distanceToSqr(p))).orElse(null);
                if (other == null) m.tell("请靠近倒地队友"); else rescue(m, other);
            }
            case "use" -> nearest(m);
            default -> m.tell(status(m));
        }
        return 1;
    }

    private static Component button(String text, String action) {
        return Component.literal("§e" + text).withStyle(style ->
                style.withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/cs2raid " + action)));
    }

    static List<RaidKitMenu.Seat> seats() {
        return squad.values().stream().map(m -> RaidKitMenu.Seat.from(m.name, m.cart)).toList();
    }

    static boolean staging() { return run == null && !closing; }

    static void joinFromPreview(ServerPlayer player) {
        if (staging() && !squad.containsKey(player.getUUID())) command(player, "join");
    }

    static void leaveStaging(ServerPlayer player, RaidKit.Cart cart) {
        var m = squad.get(player.getUUID());
        if (run != null || closing || m == null || m.player != player || m.cart != cart) return;
        leave(player);
        player.sendSystemMessage(Component.literal("已退出破冰船小队。"));
    }

    private static void resize() {
        for (var m : squad.values()) {
            m.cart.warned = m.cart.ready = false;
        }
        for (var m : squad.values()) {
            RaidKit.open(m.player, m.cart, RaidRules.budget(squad.size()));
        }
    }

    static void changed(ServerPlayer p) {
        if (run != null || !squad.containsKey(p.getUUID())) return;
        for (var m : squad.values()) {
            m.cart.warned = false;
            if (m.player == p || squad.values().stream().noneMatch(t -> RaidKit.c4(t.cart))) {
                if (m.cart.ready && m.player != p) m.tell("队伍配装变更，请重新准备");
                m.cart.ready = false;
            }
        }
    }

    static void ready(ServerPlayer p) {
        var m = squad.get(p.getUUID());
        if (run != null || m == null || m.player != p) return;
        int budget = RaidRules.budget(squad.size());
        if (!valid(m, budget)) return;
        if (!m.cart.warned && squad.values().stream().noneMatch(t -> RaidKit.c4(t.cart))) {
            m.cart.warned = true;
            if (p.containerMenu instanceof RaidKitMenu) {
                p.displayClientMessage(Component.literal("§c全队无 C4，再次确认出击"), true);
            } else {
                m.tell("§c全队无 C4，无法挑战 Wedge 或进入舰桥。只能用信号棒和留存积分从停机坪撤离。再次确认出击。");
            }
            return;
        }
        m.cart.ready = true;
        if (squad.values().stream().anyMatch(t -> !t.cart.ready || !valid(t, budget))) {
            m.tell("已准备，等待队友");
            return;
        }
        var party = squad.values().stream().map(t -> t.player).toList();
        int reserve = squad.values().stream().mapToInt(t -> budget - RaidKit.cost(t.cart)).sum();
        try {
            if (!RaidWorldPlayer.preflight(party)) {
                squad.values().forEach(t -> t.cart.ready = false);
                return;
            }
            var supply = new RaidThrowables(RaidKit.limit(party.size()));
            world.begin(level, party, supply);
            run = new RaidRules(world.map, reserve);
            zones = new RaidZones(level, world.map, party.size(), supply);
            com.sandrone.cs2grenade.GrenadeManager.smokeListener(zones::nearMiss);
            var spawn = world.map.getAsJsonObject("spawn");
            int i = 0;
            for (var t : squad.values()) {
                ServerPlayer player = t.player;
                RaidWorldPlayer.clearForEntry(player);
                player.removeAllEffects();
                player.setAbsorptionAmount(0);
                player.clearFire();
                player.stopRiding();
                player.setGameMode(GameType.ADVENTURE);
                player.setHealth(player.getMaxHealth());
                saturate(player);
                player.removeTag(MASK);
                player.removeTag(DOWN);
                player.addTag("cs2_icebreaker");
                RaidDoorWire.sync(player, true);
                player.sendSystemMessage(Component.literal("§b破冰船 · ")
                        .append(Component.keybind("key.cs2ai.raid.vote"))
                        .append(" 放弃投票 · /cs2raid status 任务 · /cs2raid leave 离队"));
                RaidKit.equip(player, t.cart);
                var v = spawn.getAsJsonArray("party").get(i++).getAsJsonArray();
                player.teleportTo(level, v.get(0).getAsDouble(), v.get(1).getAsDouble(), v.get(2).getAsDouble(),
                        spawn.get("yaw").getAsFloat(), spawn.get("pitch").getAsFloat());
                syncRaidAtmosphere(player, true, false);
                player.fallDistance = 0;
                player.inventoryMenu.broadcastChanges();
                if (RaidKit.mask(t.cart)) player.sendSystemMessage(button("[切换防毒面具]", "mask"));
                if (RaidKit.nightVision(t.cart)) {
                    t.syncVision(true);
                    player.sendSystemMessage(Component.keybind("key.cs2ai.raid.vision").copy().append(" 切换夜视仪"));
                }
            }
            stage(1);
            announce("B1 轮机舱东入口有弹药柜，每人免费一次");
            RaidRecap.begin(run, level, squad.values());
        } catch (Exception error) {
            LogUtils.getLogger().warn("[cs2raid] rejected start", error);
            finish(error instanceof RaidGateLayout.Mismatch || error instanceof IllegalArgumentException ? "破冰船地图校验失败，已取消出击，请联系管理员"
                    : "出击失败，请联系管理员");
        }
    }

    private static boolean valid(Member m, int budget) {
        String reason = !eligible(m.player) ? "当前无法出击" : RaidKit.cost(m.cart) > budget ? "超出预算"
                : RaidKit.nightVision(m.cart) && !RaidVisionWire.supported(m.player) ? "使用夜视仪需要更新破冰船客户端模组"
                : RaidKit.used(m.cart) > RaidKit.capacity(m.player, m.cart) ? "格数不足，请升级背包或减少道具" : null;
        if (reason == null) return true;
        m.cart.ready = false;
        m.tell(reason);
        return false;
    }

    static ItemStack item(String id) {
        var stack = new ItemStack(switch (id) {
            case "green_flare" -> Items.LIME_CANDLE;
            case "engine_keycard" -> Items.PAPER;
            case "blowtorch" -> Items.BLAZE_ROD;
            case "c4" -> Items.BRICK;
            default -> throw new IllegalArgumentException(id);
        });
        var data = new CompoundTag();
        data.putString(TOKEN, id);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(data));
        stack.set(DataComponents.CUSTOM_MODEL_DATA,
                new net.minecraft.world.item.component.CustomModelData(RaidSupplies.model(id)));
        stack.set(DataComponents.ITEM_NAME, Component.literal(switch (id) {
            case "green_flare" -> "§a绿色信号棒 · H 区右键撤离";
            case "engine_keycard" -> run != null && run.gates.containsKey("locker") ? "更衣室门卡" : "轮机舱钥匙卡";
            case "blowtorch" -> "酒精喷灯";
            default -> "C4 爆破装药";
        }));
        return stack;
    }

    // Both torches unlock the same gate, but a failed handoff must reopen only the source station.
    static ItemStack item(RaidRules.Station station) {
        var stack = item(station.item());
        if (!station.id().equals(station.item()))
            CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.putString(STOCK, station.id()));
        return stack;
    }

    static String stockId(ItemStack stack) {
        var data = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        return data.contains(STOCK) ? data.getString(STOCK) : data.getString(TOKEN);
    }

    static String token(ItemStack stack) {
        var data = stack.get(DataComponents.CUSTOM_DATA);
        return stack.isEmpty() || data == null ? "" : data.copyTag().getString(TOKEN);
    }

    private static ItemStack find(Member m, String id) {
        var inv = m.player.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            var item = inv.getItem(i);
            if (id.equals(token(item))) return item;
        }
        return ItemStack.EMPTY;
    }

    static boolean managedSupply(TrainingBot bot, BlockPos pos) {
        return run != null && bot.raidMatch == zones && bot.level() == level && run.caches.contains(pos)
                && !zones.throwables.locked(pos, run.stage) && RaidCache.owned(level, pos, world.lootRun()) != null;
    }

    static boolean isGateBlock(Level source, BlockPos pos) {
        return run != null && source == level && world.isGateBlock(pos);
    }

    private static RaidRules.Gate gateAt(BlockPos pos) {
        for (var gate : run.gates.values()) if (!run.manual(gate) && gate.matches(pos)) return gate;
        return null;
    }

    static boolean reservedDoor(Level source, BlockPos lower) {
        if (run == null || source != level) return false;
        var upper = lower.above();
        return run.stations.containsKey(lower) || run.stations.containsKey(upper)
                || gateAt(lower) != null || gateAt(upper) != null;
    }

    static void onBotDoorOpened(ServerLevel source, BlockPos lowerPos, boolean initialOpen) {
        if (run != null && source == level) world.recordDoor(source, lowerPos, initialOpen);
    }

    private static int preflight(net.minecraft.commands.CommandSourceStack source, int page) {
        try {
            var ship = source.getServer().overworld();
            var rows = RaidWorld.get(ship).preflight(ship);
            int pages = Math.ceilDiv(rows.size(), 10);
            if (page > pages) throw new IllegalArgumentException("页码超出范围，共 " + pages + " 页");
            source.sendSuccess(() -> Component.literal("破冰船只读预检通过 · 共 " + rows.size() + " 项 · 第 "
                    + page + "/" + pages + " 页 · /cs2raid preflight <页码>"), false);
            rows.stream().skip((page - 1) * 10L).limit(10).forEach(s -> source.sendSuccess(() -> Component.literal(s), false));
            return 1;
        } catch (RuntimeException problem) {
            source.sendFailure(Component.literal("破冰船预检失败 · " + problem.getMessage()));
            return 0;
        }
    }

    private static void block(PlayerInteractEvent.RightClickBlock e) {
        Member m = member(e.getEntity());
        if (m == null && run != null && e.getLevel() == level
                && (world.isStageBlock(e.getPos()) || run.caches.contains(e.getPos())
                || run.gates.values().stream().anyMatch(g -> g.matches(e.getPos())))) {
            e.setCanceled(true);
            e.setCancellationResult(InteractionResult.SUCCESS);
            return;
        }
        if (m == null || m.player.level() != level) return;
        var pos = e.getPos();
        var state = level.getBlockState(pos);
        var station = run.stations.get(pos);
        if (station == null && zones.events.terminal(pos)) {
            e.setCanceled(true);
            e.setCancellationResult(InteractionResult.SUCCESS);
            m.doorClick = level.getGameTime();
            if (e.getHand() == InteractionHand.MAIN_HAND) zones.events.use(m, pos);
            return;
        }
        boolean bench = station != null && station.id().equals("repair_bench");
        if (bench || RaidKit.isRepairKit(e.getItemStack())) {
            if (bench) m.benchClick = level.getGameTime();
            e.setCanceled(true);
            e.setCancellationResult(InteractionResult.SUCCESS);
            if (m.up()) startRepair(m, bench ? null : e.getHand());
            return;
        }
        var gate = gateAt(pos);
        boolean normal = RaidDoors.handOpenable(state);
        String locked = RaidDoors.lockedMessage(state);
        BlockPos lower = null;
        if (normal || locked != null) {
            lower = RaidDoors.lowerPos(pos, state);
            var otherHalf = pos.equals(lower) ? lower.above() : lower;
            if (station == null) station = run.stations.get(otherHalf);
            if (gate == null) gate = gateAt(otherHalf);
        }
        boolean flare = "green_flare".equals(token(e.getItemStack()));
        if (m.up() && station == null && gate == null && lower == null && !flare) {
            if (run.caches.contains(pos)) {
                // Consume the click before item-on-block and carrying handlers, then open
                // exactly this run's native container. Never refill on a second interaction.
                e.setCanceled(true);
                e.setCancellationResult(InteractionResult.SUCCESS);
                if (e.getHand() != InteractionHand.MAIN_HAND) return;
                if (zones.throwables.locked(pos, run.stage)) {
                    m.notice("炸开锁链门后才能搜刮此处");
                    return;
                }
                var box = RaidCache.owned(level, pos, world.lootRun());
                if (box == null || !RaidZones.standing(m.player)
                        || !box.stillValid(m.player) || !m.player.canInteractWithBlock(pos, 1)) return;
                m.cancel();
                m.player.openMenu(box);
                return;
            }
            if (level.getBlockEntity(pos) == null && token(e.getItemStack()).isEmpty()) return;
        }
        e.setCanceled(true);
        e.setCancellationResult(InteractionResult.SUCCESS);
        if (!m.up() || e.getHand() != InteractionHand.MAIN_HAND) return;
        if (m.target != null) m.cancel();
        if (station == null && gate == null && locked != null) {
            m.tell(locked);
            return;
        }
        if (m.player.position().distanceToSqr(Vec3.atCenterOf(lower == null ? pos : lower))
                > run.interactReach * run.interactReach) return;
        if (station != null) {
            if (RaidSupplies.canUse(m.player, pos, station)) collect(m, station);
        } else if (gate != null || normal) {
            m.doorClick = level.getGameTime();
            if (gate != null) startGate(m, gate);
            else startDoor(m, lower);
        }
        else if (flare) extract(m);
    }

    private static void startDoor(Member m, BlockPos lower) {
        m.startDoor(run, lower, level.getBlockState(lower), m.player.getInventory().selected);
        if (m.door != null) m.player.displayClientMessage(Component.literal(status(m)), true);
    }

    // Accessible alternative when a mod intercepts use or a marker is in air.
    private static void nearest(Member m) {
        var p = m.player;
        if (run.pad.has(p.blockPosition())) { extract(m); return; }
        double best = Math.nextUp(run.interactReach * run.interactReach);
        RaidRules.Station station = null;
        RaidRules.Gate gate = null;
        for (var e : run.stations.entrySet()) {
            double d = p.position().distanceToSqr(Vec3.atCenterOf(e.getKey()));
            if (d < best && RaidSupplies.canUse(p, e.getKey(), e.getValue())) {
                best = d;
                station = e.getValue();
            }
        }
        for (var g : run.gates.values()) {
            if (run.manual(g) || run.opened.contains(g.id())) continue;
            double d = g.distanceToSqr(p.position());
            if (d < best) { best = d; gate = g; }
        }
        if (gate != null) startGate(m, gate);
        else if (station != null) collect(m, station);
        else if (zones.events.use(m, null)) return;
        else {
            // Only scan on explicit /use. Never load chunks or search beyond the player's use range.
            double reach = Math.min(run.interactReach, p.blockInteractionRange() + 1);
            int radius = (int) Math.ceil(reach);
            best = Math.nextUp(reach * reach);
            var here = p.blockPosition();
            BlockPos door = null;
            for (var pos : BlockPos.betweenClosed(here.offset(-radius, -radius, -radius),
                    here.offset(radius, radius, radius))) {
                double d = p.position().distanceToSqr(Vec3.atCenterOf(pos));
                if (d >= best || !level.hasChunkAt(pos)) continue;
                var state = level.getBlockState(pos);
                if (RaidDoors.handOpenable(state) && state.getValue(DoorBlock.HALF) == DoubleBlockHalf.LOWER
                        && !reservedDoor(level, pos)) {
                    var hit = level.clip(new ClipContext(p.getEyePosition(), Vec3.atCenterOf(pos).add(0, .5, 0),
                            ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p));
                    if (hit.getType() != HitResult.Type.MISS && !hit.getBlockPos().equals(pos)
                            && !hit.getBlockPos().equals(pos.above())) continue;
                    best = d;
                    door = pos.immutable();
                }
            }
            if (door == null) m.tell("请靠近交互点");
            else startDoor(m, door);
        }
    }

    private static void collect(Member m, RaidRules.Station s) {
        if (s.id().equals("repair_bench")) {
            startRepair(m, null);
            return;
        }
        m.cancel();
        if (run.stage < s.stage()) { m.tell("尚未到达此阶段"); return; }
        if (s.id().equals("armory")) {
            if (m.supplied) m.tell("本局已使用补给柜");
            else {
                var result = RaidKit.refill(m.player);
                m.supplied = result.supplied();
                m.tell(result.message());
            }
        } else if (run.taken.contains(s.id())) m.tell("本局已领取");
        else if (RaidKit.give(m.player, item(s))) {
            run.taken.add(s.id());
            announce(m.name + " 已领取 " + s.name());
        } else m.tell("请腾出一个背包格");
    }

    private static void startRepair(Member m, InteractionHand hand) {
        // Repeated block/item packets from one held click must not restart the timer.
        if (m.repair != null) return;
        var p = m.player;
        var action = new Repair(p.position(), hand, hand == null ? ItemStack.EMPTY : p.getItemInHand(hand));
        String error = m.startRepair(run, action, p.getInventory().selected, p::getItemBySlot);
        if (error != null) {
            m.notice(error);
            return;
        }
        if (!action.bench()) p.startUsingItem(hand);
        p.displayClientMessage(Component.literal(status(m)), true);
    }

    private static String denied(Member m, RaidRules.Gate g) {
        if (g.distanceToSqr(m.player.position()) > run.interactReach * run.interactReach) return "请靠近门禁";
        return run.denied(g, m.player.blockPosition(), !find(m, "engine_keycard").isEmpty(),
                !find(m, "c4").isEmpty(), !find(m, "blowtorch").isEmpty(), zones.roomsClear());
    }

    private static void startGate(Member m, RaidRules.Gate g) {
        String error = denied(m, g);
        if (error != null) { m.tell(error); return; }
        if (g.equals(m.gate)) return;
        m.cancel();
        if (g.id().equals("chain")) {
            find(m, "c4").shrink(1);
            run.blast = g.ticks();
            announce("§cC4 已安放，" + Math.ceilDiv(run.blast, 20) + " 秒后爆炸！退到 5 格以外！");
        } else {
            m.gate = g;
            m.slot = m.player.getInventory().selected;
            m.tell(g.name() + " · 保持靠近，切换物品或 /cs2raid cancel 中止");
        }
    }

    static List<Integer> stagesToSpawn(int stage) {
        return switch (stage) {
            case 1, 4, 5, 6 -> List.of(stage);
            case 2 -> List.of();
            case 3 -> List.of(3, 4);
            default -> List.of();
        };
    }

    private static void cleanBlood() {
        if (level == null) return;
        try {
            Class.forName("com.sandrone.cs2fairplay.RoundBloodDecals")
                    .getMethod("boundary", net.minecraft.server.MinecraftServer.class, String.class, java.util.Collection.class)
                    .invoke(null, level.getServer(), "RAID", squad.values().stream().map(m -> m.player).filter(java.util.Objects::nonNull).toList());
        } catch (ClassNotFoundException | NoSuchMethodException ignored) {
            // Optional older fairplay installations do not expose the boundary hook.
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            com.mojang.logging.LogUtils.getLogger().warn("Could not clean RAID decals", failure);
        }
    }

    private static void stage(int n) {
        cleanBlood();
        int previous = run.stage;
        for (int s : stagesToSpawn(n)) zones.spawn(s);
        run.stage = n;
        zones.activateStage(n);
        if (shouldSnow(n) && !shouldSnow(previous)) {
            for (var m : squad.values()) {
                if (m.player != null) syncRaidAtmosphere(m.player, true, true);
            }
            for (var id : atmosphereViewers) {
                var viewer = level.getServer().getPlayerList().getPlayer(id);
                if (viewer != null && viewer.level() == level) syncRaidAtmosphere(viewer, true, true);
            }
        }
        announce("阶段 " + n + " · " + run.objective(crewCleared()));
        zones.enterStage(n, world);
    }

    private static void open(String id) {
        if (!run.opened.add(id)) return;
        world.open(level, id);
        announce(run.gates.get(id).name() + " 已开启");
        switch (id) {
            case "engine" -> { if (run.stage == 1) stage(2); }
            case "chain" -> stage(5);
            case "code_1" -> zones.archiveOpened = true;
            case "code_2" -> stage(6);
            case "return" -> stage(7);
        }
    }

    private static void countdown() {
        var center = run.gates.get("chain").center();
        BlockPos pos = BlockPos.containing(center);
        int ticks = --run.blast;
        if (ticks > 0) {
            if (ticks % (ticks > 80 ? 20 : ticks > 40 ? 10 : ticks > 20 ? 5 : 2) == 0)
                level.playSound(null, pos, SoundEvents.NOTE_BLOCK_HAT.value(), SoundSource.BLOCKS, 2, 1.8f);
            return;
        }
        level.playSound(null, pos, SoundEvents.GENERIC_EXPLODE.value(), SoundSource.BLOCKS, 3, 1);
        level.sendParticles(ParticleTypes.EXPLOSION_EMITTER, center.x, center.y, center.z, 1, 0, 0, 0, 0);
        open("chain");
        for (var m : squad.values()) {
            if (m.player == null || !m.up()) continue;
            var p = m.player;
            float damage = RaidRules.blastDamage(p.getBoundingBox().getCenter().distanceTo(center));
            if (damage <= 0) continue;
            m.cancel();
            if (damage >= p.getHealth()) down(m, Component.literal("锁链门爆炸"));
            else p.setHealth(p.getHealth() - damage);
            m.tell("§c锁链门爆炸，受到 " + Math.round(damage) + " 点伤害");
        }
    }

    private static void extract(Member m) {
        if (!run.pad.has(m.player.blockPosition())) { m.tell("请到停机坪 H 区"); return; }
        var flare = find(m, "green_flare");
        if (run.paid) { m.tell("已呼叫撤离，请留在 H 区"); return; }
        if (!run.signal(true, !flare.isEmpty())) {
            m.tell("需要绿色信号棒和 " + run.fee + " 共享积分");
            return;
        }
        flare.shrink(1);
        var v = m.player.position();
        level.sendParticles(ParticleTypes.HAPPY_VILLAGER, v.x, v.y + 3, v.z, 60, .5, 1.8, .5, .1);
        announce("已发射绿色信号棒，扣除 " + run.fee + " 分。留在 H 区 "
                + Math.ceilDiv(run.extractTicks, 20) + " 秒，离开将重新计时。");
    }

    private static void down(Member m, Component cause) {
        var p = m.player;
        p.setHealth(1);
        if (!m.up()) return;
        m.startBleed(p.position(), pose -> applyDownedPose(p, pose));
        p.setSprinting(false);
        p.stopUsingItem();
        p.stopRiding();
        zones.onDown(p);
        if (m.dead) {
            onCasualty(m);
        } else {
            // Closing a menu with a full pack can otherwise toss the cursor stack on the floor.
            var menu = InventorySnapshot.detachMenu(p);
            p.closeContainer();
            menu.apply(p);
            InventorySnapshot.sync(p);
            p.addTag(DOWN);
        }
        zones.update(p, run.stage);
        Component message = casualty(m.name, cause, m.dead);
        for (var member : squad.values()) {
            if (member.player != null) member.player.sendSystemMessage(message);
        }
    }

    static Component casualty(String victim, Component cause, boolean dead) {
        var line = Component.literal("§c" + victim);
        if (cause != null) line.append(" 被 ").append(cause).append(dead ? " 击杀" : " 击倒");
        else line.append(dead ? " 阵亡" : " 倒地");
        return line.append(dead ? " · 本局救援机会已用完" : " · 靠近右键持续救援 20 秒，本局仅此一次");
    }

    private static boolean canRescue(Member m, Member t) {
        return t != m && t.player != null && t.bleed > 0 && squad.get(t.id) == t
                && m.player.distanceToSqr(t.player) <= 9 && m.player.hasLineOfSight(t.player);
    }

    private static void rescue(Member m, Member t) {
        if (m.target == t || !canRescue(m, t)) return;
        m.cancel();
        m.noticeTicks = 0;
        m.target = t;
        m.slot = m.player.getInventory().selected;
        m.tell("开始救援，保持 3 格内且视线畅通");
    }

    private static void channel(Member m) {
        if (m.signal != null) {
            zones.events.channel(m);
            return;
        }
        if (m.repair != null) {
            var p = m.player;
            var action = m.repair;
            var using = !action.bench() && p.isUsingItem() && p.getUsedItemHand() == action.hand()
                    && p.getUseItem() == p.getItemInHand(action.hand()) ? p.getUseItem() : ItemStack.EMPTY;
            if (m.stepRepair(run, p.getInventory().selected, p.position(), using, p::getItemBySlot)) {
                p.getInventory().setChanged();
                p.containerMenu.broadcastChanges();
                level.playSound(null, p.blockPosition(), SoundEvents.ANVIL_USE, SoundSource.PLAYERS, 1, 1);
                m.notice("§a全身护甲已修补至满耐久");
            } else if (m.repair == null) m.notice("§7修补中断，未消耗套件或免费次数");
            return;
        }
        if (m.door != null) {
            var action = m.stepDoor(m.player.getInventory().selected, m.player.position(),
                    level.getBlockState(m.door.pos()), run.interactReach);
            if (action != null) {
                RaidDoors.setOpen(level, action.pos(), action.targetOpen(),
                        (pos, initial) -> world.recordDoor(level, pos, initial));
                // Until a player successfully opens either side, bots cannot open the way for them.
                var state = level.getBlockState(action.pos());
                if (action.targetOpen() && RaidDoors.handOpenable(state) && state.getValue(DoorBlock.OPEN)
                        && run.archiveOpened(action.pos())) {
                    world.releaseArchive(run.gates.get("code_1"));
                    zones.archiveOpened = true;
                }
                Cs2Ai.raidDoor(m.player, action.pos());
            } else if (m.door == null) m.tell("交互中断，进度已清零");
            return;
        }
        if (m.gate == null && m.target == null) return;
        if (m.slot != m.player.getInventory().selected || m.gate != null && denied(m, m.gate) != null
                || m.target != null && !canRescue(m, m.target)) {
            m.cancel();
            m.tell("交互中断，进度已清零");
        } else if (m.gate != null) {
            if (++m.progress >= m.gate.ticks()) {
                open(m.gate.id());
                m.cancel();
            }
        } else {
            var t = m.target;
            if (!m.stepRescue(squad.values(), pose -> applyDownedPose(t.player, pose))) return;
            t.player.removeTag(DOWN);
            t.player.setHealth(Math.min(8, t.player.getMaxHealth()));
            t.player.invulnerableTime = 20;
            announce(t.player.getScoreboardName() + " 已被救起，本局再次受到致命伤将直接阵亡。");
        }
    }

    private static void bleed(Member m) {
        var p = m.player;
        p.setDeltaMovement(Vec3.ZERO);
        if (m.anchor.distanceToSqr(p.position()) > .01) p.teleportTo(m.anchor.x, m.anchor.y, m.anchor.z);
        p.setHealth(1);
        if (m.stepBleed(squad.values(), pose -> applyDownedPose(p, pose))) onCasualty(m);
    }

    // Only the transition to permanent death transfers ownership. Login can re-enter spectate().
    private static void onCasualty(Member m) {
        var p = m.player;
        Vec3 position = p == null ? m.anchor : p.position();
        var gear = p == null ? m.offlineGear : handoffGear(p, true).stream().map(ItemStack::copy).toList();
        m.offlineGear = List.of();
        m.offlinePosition = null;
        m.detached = null;
        if (p != null) spectate(m);
        if (gear.isEmpty() || fallen.containsKey(m.id)) return;
        String c4 = gear.stream().anyMatch(item -> token(item).equals("c4")) ? " §6· 含 C4" : "";
        String ticket = gear.stream().anyMatch(TerminalItems::isRaidTicket) ? " §6· 含港口通行证" : "";
        String alpha1 = gear.stream().anyMatch(TerminalItems::isAlpha1Case) ? " §d· 含 Alpha-1 罪证箱" : "";
        var box = new CorpseLoot.PlayerBox(run, m.name, position, gear);
        fallen.put(m.id, box);
        box.show(level);
        announce("§e" + m.name + " 的遗物箱 · " + BlockPos.containing(position).toShortString()
                + c4 + ticket + alpha1 + " §f· 右键搜刮");
    }

    private static void spectate(Member m) {
        var p = m.player;
        // A reconnect after offline bleed-out still has the old vanilla inventory on disk.
        // Discard only the raid inventory. RaidWorld owns the separate pre-entry snapshot.
        InventorySnapshot.detachMenu(p);
        p.closeContainer();
        p.getInventory().clearContent();
        p.getInventory().setChanged();
        p.removeTag(DOWN);
        p.removeTag(MASK);
        p.setGameMode(GameType.SPECTATOR);
        InventorySnapshot.sync(p);
        p.sendSystemMessage(button("阵亡 [退出返回大厅]", "leave"));
    }

    // Inventory includes worn armor and offhand. Never take the contents of a chest being viewed.
    private static List<ItemStack> carried(ServerPlayer p) {
        var items = new ArrayList<ItemStack>();
        var inv = p.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            var stack = inv.getItem(i);
            if (!stack.isEmpty()) items.add(stack);
        }
        var carried = p.containerMenu.getCarried();
        if (!carried.isEmpty()) items.add(carried);
        var grid = p.inventoryMenu.getCraftSlots();
        for (int i = 0; i < grid.getContainerSize(); i++) {
            var stack = grid.getItem(i);
            if (!stack.isEmpty()) items.add(stack);
        }
        return items;
    }

    // Select one issued ticket, including a cursor held across logout. A copied tag,
    // an Alpha-1 case from another mode or an old match must not create another handoff.
    private static List<ItemStack> handoffGear(ServerPlayer player, boolean all) {
        var result = new ArrayList<ItemStack>();
        boolean savedTicket = false;
        for (var item : carried(player)) {
            if (TerminalItems.isTerminalMissionItem(item)) {
                if (savedTicket || !TerminalItems.matchesRaidTicket(item, world.lootRun(), world.ticketSerial())) continue;
                savedTicket = true;
            } else if (!all && token(item).isEmpty()) continue;
            result.add(item);
        }
        return List.copyOf(result);
    }

    // Leaving alive retains the previous mission-only handoff. A death box is never handed off again.
    private static void transfer(Member m, ItemStack item) {
        String id = token(item);
        boolean terminal = TerminalItems.matchesRaidTicket(item, world.lootRun(), world.ticketSerial());
        if (m.dead || (id.isEmpty() && !terminal)) return;
        for (var other : squad.values()) {
            var recipient = other.player;
            if (other == m || recipient == null || !other.up() || recipient.hasDisconnected()
                    || recipient.level() != level || recipient.isSpectator() || !recipient.isAlive()) continue;
            try {
                if (!RaidKit.give(recipient, item.copy())) continue;
            } catch (IllegalStateException error) {
                LogUtils.getLogger().warn("[cs2raid] could not transfer to {}", other.id, error);
                if (!terminal || !TerminalItems.hasValidRaidTicket(recipient.getInventory(), Inventory.INVENTORY_SIZE,
                        world.lootRun(), world.ticketSerial())) continue;
            }
            String label = item.getHoverName().getString();
            item.setCount(0);
            other.tell("收到队友移交的 " + label);
            return;
        }
        if (terminal) {
            var position = m.player != null ? m.player.position() : m.offlinePosition;
            if (position != null) {
                var box = new CorpseLoot.PlayerBox(run, m.name, position, List.of(item.copy()));
                fallen.put(UUID.randomUUID(), box);
                box.show(level);
                announce("§e" + m.name + " 离队遗留任务物 · " + BlockPos.containing(position).toShortString()
                        + " §6· 含 " + item.getHoverName().getString() + " §f· 右键拾取");
                item.setCount(0);
            }
            return;
        }
        if (!id.equals("c4")) {
            run.taken.remove(stockId(item));
            item.setCount(0);
        }
    }

    // Saturation is instantaneous. Do not leave a ticking effect on the player after a round.
    static void saturate(ServerPlayer player) {
        if (!player.isAlive() || player.isSpectator() || player.hasDisconnected()) return;
        var food = player.getFoodData();
        if (food.getFoodLevel() < 20 || food.getSaturationLevel() < 20)
            net.minecraft.world.effect.MobEffects.SATURATION.value().applyEffectTick(player, 19);
    }

    static void applyDownedPose(ServerPlayer player, Pose pose) {
        player.setForcedPose(pose);
        if (pose != null) player.setPose(pose);
        else if (!player.isInWater()) player.setPose(Pose.STANDING);
    }

    public static ClientboundSetTimePacket midnightPacket(long gameTime) {
        return new ClientboundSetTimePacket(gameTime, 18000L, false);
    }

    // NeoForge's negotiated clock bypasses the vanilla time packet on join
    // and on regular world synchronizations. One packet may be shared by
    // several viewers, so only replace it for the player in this encounter.
    private static ClientboundCustomSetTimePayload customTime(Packet<?> packet) {
        return packet instanceof ClientboundCustomPayloadPacket custom
                && custom.payload() instanceof ClientboundCustomSetTimePayload time ? time : null;
    }

    public static Packet<?> midnightPacket(Packet<?> packet) {
        if (packet instanceof ClientboundSetTimePacket time) return midnightPacket(time.getGameTime());
        var time = customTime(packet);
        if (time == null) return packet;
        // Unlike the signed vanilla encoding, the custom payload has an explicit daylight flag.
        return new ClientboundCustomPayloadPacket(new ClientboundCustomSetTimePayload(
                time.gameTime(), 18000L, false, 0f, time.dayTimePerTick()));
    }

    private static Packet<?> worldTime(ServerPlayer player, ServerLevel level) {
        boolean daylight = level.getGameRules().getBoolean(GameRules.RULE_DAYLIGHT);
        if (player.connection.hasChannel(ClientboundCustomSetTimePayload.TYPE)) {
            return new ClientboundCustomPayloadPacket(new ClientboundCustomSetTimePayload(
                    level.getGameTime(), level.getDayTime(), daylight,
                    level.getDayTimeFraction(), level.getDayTimePerTick()));
        }
        return new ClientboundSetTimePacket(level.getGameTime(), level.getDayTime(), daylight);
    }

    static boolean rescuing(ServerPlayer player) {
        var m = squad.get(player.getUUID());
        return run != null && m != null && m.player == player && m.up() && m.target != null && m.target.bleed > 0;
    }

    static int weatherTick() {
        return run == null ? 0 : RaidRules.LIMIT - run.left;
    }

    static boolean snowingForRun() {
        return run != null && shouldSnow(run.stage);
    }

    static boolean snowing(RaidZones match) {
        return zones == match && snowingForRun();
    }

    static void fired(ServerPlayer player, int now) {
        var terminal = TerminalCampaign.match();
        var match = terminal != null && terminal.campaign.seat(player) != null ? terminal.encounters.zones : zones;
        if (match == null || match.paused() || !match.participating(player)) return;
        var cache = com.tacz.guns.api.entity.IGunOperator.fromLivingEntity(player).getCacheProperty();
        if (!suppressed(cache)) match.recordFlash(player.getUUID(), now);
    }

    static boolean suppressed(com.tacz.guns.resource.modifier.AttachmentCacheProperty cache) {
        if (cache == null) return false;
        try {
            var silence = cache.getCache(com.tacz.guns.api.GunProperties.SILENCE);
            return silence != null && Boolean.TRUE.equals(silence.right());
        } catch (NullPointerException | ClassCastException missingModifier) {
            // TaCZ 1.1.8 dereferences a missing modifier on a not-yet-evaluated cache.
            // A missing or incompatible property must not break the gun event.
            return false;
        }
    }

    static boolean shouldSnow(int stage) {
        return stage >= 2;
    }

    static boolean isAtmospherePacket(Packet<?> packet) {
        if (packet instanceof ClientboundSetTimePacket || customTime(packet) != null) return true;
        if (packet instanceof ClientboundGameEventPacket gameEvent) {
            var type = gameEvent.getEvent();
            return type == ClientboundGameEventPacket.START_RAINING
                    || type == ClientboundGameEventPacket.STOP_RAINING
                    || type == ClientboundGameEventPacket.RAIN_LEVEL_CHANGE
                    || type == ClientboundGameEventPacket.THUNDER_LEVEL_CHANGE;
        }
        return false;
    }

    static boolean ownsAtmosphere(ServerPlayer player) {
        return run != null && player != null && player.level() == level
                && (squad.containsKey(player.getUUID()) || atmosphereViewers.contains(player.getUUID()));
    }

    public static boolean interceptAtmospherePacket(ServerPlayer player, Packet<?> packet) {
        return sendingAtmosphere != player && isAtmospherePacket(packet)
                && (ownsAtmosphere(player) || TerminalCampaign.ownsAtmosphere(player));
    }

    static void syncRaidAtmosphere(ServerPlayer player, boolean active, boolean snow) {
        syncAtmosphere(player, active, snow, snow);
    }

    static void syncAtmosphere(ServerPlayer player, boolean active, boolean rain, boolean snow) {
        if (player == null || player.connection == null || player.hasDisconnected()) return;
        var lvl = player.serverLevel();
        var prev = sendingAtmosphere;
        sendingAtmosphere = player;
        try {
            var time = worldTime(player, lvl);
            player.connection.send(active ? midnightPacket(time) : time);
            if (active) {
                player.connection.send(new ClientboundGameEventPacket(
                        rain ? ClientboundGameEventPacket.START_RAINING : ClientboundGameEventPacket.STOP_RAINING, 0.0F));
                player.connection.send(new ClientboundGameEventPacket(
                        ClientboundGameEventPacket.RAIN_LEVEL_CHANGE, rain ? 1.0F : 0.0F));
                player.connection.send(new ClientboundGameEventPacket(
                        ClientboundGameEventPacket.THUNDER_LEVEL_CHANGE, 0.0F));
                RaidAtmosphereWire.sync(player, snow);
            } else {
                boolean raining = lvl.isRaining();
                player.connection.send(new ClientboundGameEventPacket(
                        raining ? ClientboundGameEventPacket.START_RAINING : ClientboundGameEventPacket.STOP_RAINING, 0.0F));
                player.connection.send(new ClientboundGameEventPacket(
                        ClientboundGameEventPacket.RAIN_LEVEL_CHANGE, lvl.getRainLevel(1.0F)));
                player.connection.send(new ClientboundGameEventPacket(
                        ClientboundGameEventPacket.THUNDER_LEVEL_CHANGE, lvl.getThunderLevel(1.0F)));
                RaidAtmosphereWire.sync(player, false);
                scenes.remove(player.getUUID());
                RaidSceneWire.send(player, new net.minecraft.nbt.CompoundTag());
            }
        } finally {
            sendingAtmosphere = prev;
        }
    }

    private static void tick() {
        expire(level.getServer().getTickCount());
        if (run == null) return;
        if (reconnect.paused()) {
            syncViewers(false);
            if (ballot.id != null && ballot.remaining(level.getServer().getTickCount()) == 0) ballot.close();
            return;
        }
        if (--run.left <= 0) { finish("50 分钟超时，撤离失败"); return; }
        zones.events.tick();
        if (run.left % 20 == 0) for (var box : fallen.values()) box.show(level);
        if (run.blast > 0) countdown();
        if (!run.reward && run.award(zones.wedgeDead())) {
            // Predeploy once. Only the second gate advances the stage and starts stage events.
            zones.spawn(6);
            announce("Wedge 已击败，全队 +2000 积分");
        }
        int stageAtStart = run.stage;
        for (var m : squad.values()) {
            var p = m.player;
            if (p == null) continue;
            if (p.level() != level) { finish("队员离开地图，撤离失败"); return; }
            if (!m.dead && run.left % 10 == 0) saturate(p);
            if (!m.up()) {
                m.stay = 0;
            } else {
                // A second player already farther ahead cannot skip the new objective in this tick.
                if (run.stage == stageAtStart && RaidZones.standing(p)) {
                    int next = run.walk(p.blockPosition());
                    if (next == 2 && run.stage == 1) open("engine");
                    else if (next != run.stage) stage(next);
                }
                zones.update(p, run.stage);
                channel(m);
                if (run.left % 8 == 0) {
                    markDoor(p);
                    zones.events.mark(p);
                }
                if (run.paid && run.pad.has(p.blockPosition())) {
                    if (++m.stay >= run.extractTicks) { finish("撤离成功，破冰船通关！", true); return; }
                } else m.stay = 0;
            }
        }
        // Resolve every helper's channel first, independent of squad insertion order.
        for (var m : squad.values()) {
            if (m.player == null) {
                if (m.stepBleed(squad.values(), ignored -> {})) onCasualty(m);
                continue;
            }
            if (m.bleed > 0) bleed(m);
            if (m.noticeTicks > 0) m.noticeTicks--;
            if (run.stage != stageAtStart || m.signal != null || m.door != null || m.repair != null || m.target != null || m.bleed > 0
                    || run.left % 5 == 0 && (m.noticeTicks == 0 || !m.up() || run.blast > 0))
                m.player.displayClientMessage(Component.literal(status(m)), true);
        }
        syncViewers(run.stage != stageAtStart || run.left % 5 == 0);
        checkTeam();
    }

    private static void syncScene(ServerPlayer p, boolean participant, boolean snow) {
        var lights = world.lighting();
        if (lights == null || lights.offset == null || p == null || p.level() != level || p.hasDisconnected()) return;
        int elapsed = zones.events.outageAge();
        var now = new RaidSceneWire.State(participant && p.isAlive() && !p.isSpectator(), snow,
                elapsed >= 0, reconnect.paused());
        var prev = scenes.get(p.getUUID());
        // Correct visual drift once per gust cycle, even after prolonged low server TPS.
        if (now.equals(prev) && (!snow || now.paused() || weatherTick() % 240 != 0
                || elapsed >= 0 && elapsed < 14)) return;
        scenes.put(p.getUUID(), now);
        RaidSceneWire.send(p, RaidSceneWire.describe(lights, prev, now, elapsed));
    }

    private static void syncViewers(boolean showStatus) {
        boolean snow = shouldSnow(run.stage);
        for (var member : squad.values()) {
            member.syncVision(false);
            syncScene(member.player, !member.dead, snow);
        }
        var currentViewers = new HashSet<UUID>();
        for (var p : level.getServer().getPlayerList().getPlayers()) {
            if (p.level() != level || squad.containsKey(p.getUUID()) || !p.isSpectator()) continue;
            Member followed = p.getCamera() instanceof ServerPlayer cam ? squad.get(cam.getUUID()) : null;
            boolean castingRaid = followed != null
                    || p.getTags().contains("cs2_raid_casting");
            if (!castingRaid || TerminalCampaign.ownsAtmosphere(p)) continue;
            currentViewers.add(p.getUUID());
            syncScene(p, false, snow);
            if (atmosphereViewers.add(p.getUUID())) {
                syncRaidAtmosphere(p, true, snow);
            }
            if (showStatus) {
                p.displayClientMessage(Component.literal(followed != null ? status(followed) : casterStatus()), true);
            }
        }
        var viewerIt = atmosphereViewers.iterator();
        while (viewerIt.hasNext()) {
            UUID id = viewerIt.next();
            if (currentViewers.contains(id)) continue;
            viewerIt.remove();
            var departed = level.getServer().getPlayerList().getPlayer(id);
            if (departed != null && !TerminalCampaign.ownsAtmosphere(departed))
                syncRaidAtmosphere(departed, false, false);
        }
    }

    private static String bar(String label, int elapsed, int ticks) {
        int filled = (int) (10L * elapsed / ticks);
        int remaining = ticks - elapsed;
        String time = remaining <= 18 ? "0." + Math.ceilDiv(remaining, 2)
                : Integer.toString(Math.ceilDiv(remaining, 20));
        return label + " §a" + "▰".repeat(filled) + "§7" + "▱".repeat(10 - filled)
                + " §f" + time + "s";
    }

    private static String status(Member m) {
        int sec = (run.left + 19) / 20;
        String goal = m.dead ? "观战 · /cs2raid leave"
                : m.bleed > 0 ? m.bleedStatus(squad.values())
                : m.door != null ? bar(m.door.label(), m.progress, m.door.ticks())
                : m.repair != null ? bar("修补护甲", m.progress, RaidRules.REPAIR_TICKS)
                : run.blast > 0 ? "§c立即后退！" + Math.ceilDiv(run.blast, 20) + "s"
                : m.signal != null ? bar(zones.events.action(), m.progress, RaidEvents.CHANNEL)
                : m.target != null ? bar("救援 · 流血倒计时已锁定", m.progress, RaidRules.RESCUE)
                : m.gate != null ? bar(m.gate.name(), m.progress, m.gate.ticks())
                : m.stay > 0 ? bar("撤离", m.stay, run.extractTicks) : gateHint(m);
        return "%02d:%02d · 共享 %d 分 · %s".formatted(sec / 60, sec % 60, run.points, goal);
    }

    private static boolean crewCleared() {
        return run.stage == 6 && !run.opened.contains("frozen") && zones.roomsClear();
    }

    private static String casterStatus() {
        int sec = (run.left + 19) / 20;
        String goal = run.blast > 0 ? "§cC4 倒计时 " + Math.ceilDiv(run.blast, 20) + "s" : run.objective(crewCleared());
        return "%02d:%02d · 阶段 %d/7 · 共享 %d 分 · %s".formatted(sec / 60, sec % 60, run.stage, run.points, goal);
    }

    private static int openVote(ServerPlayer p) {
        var m = member(p);
        if (m == null || m.dead) return 0;
        int now = p.server.getTickCount();
        if (ballot.id != null && ballot.remaining(now) == 0) checkTeam();
        if (run == null) return 0;
        if (ballot.id != null) {
            votePrompt(p);
            return 1;
        }
        if (!ballot.open(m.name, now)) {
            m.notice("放弃投票冷却中 · " + Math.ceilDiv(ballot.cooldown(now), 20) + " 秒");
            return 0;
        }
        for (var other : squad.values()) if (!other.dead && other.player != null) votePrompt(other.player);
        syncVote(now);
        return 1;
    }

    private static void votePrompt(ServerPlayer p) {
        String cmd = "vote " + ballot.id + " ";
        p.sendSystemMessage(Component.literal("§6" + ballot.proposer + " 发起放弃投票 · 全票即判负，个人退出请用 /cs2raid leave ")
                .append(button("[同意]", cmd + "yes")).append(" ")
                .append(button("[反对]", cmd + "no")).append(" ")
                .append(button("[撤票]", cmd + "undo")));
    }

    private static int vote(ServerPlayer p, UUID round, String value) {
        var m = member(p);
        if (m == null || m.dead) return 0;
        var choice = switch (value) {
            case "yes" -> RaidBallot.Choice.YES;
            case "no" -> RaidBallot.Choice.NO;
            case "undo" -> RaidBallot.Choice.UNDO;
            default -> null;
        };
        int now = p.server.getTickCount();
        if (choice == null || !ballot.cast(round, m.id, choice, now)) {
            m.notice("投票已过期或选择未改变");
            return 0;
        }
        syncVote(now);
        checkTeam();
        return 1;
    }

    private static void syncVote(int now) {
        int total = (int) squad.values().stream().filter(m -> !m.dead).count();
        for (var m : squad.values()) {
            if (m.player == null) continue;
            var data = new CompoundTag();
            if (!m.dead && ballot.id != null) {
                data.putUUID("id", ballot.id);
                data.putString("by", ballot.proposer);
                data.putInt("left", ballot.remaining(now));
                data.putInt("total", total);
                data.putInt("yes", ballot.count(RaidBallot.Choice.YES));
                data.putInt("no", ballot.count(RaidBallot.Choice.NO));
                data.putString("mine", ballot.votes.getOrDefault(m.id, RaidBallot.Choice.UNDO).name());
            }
            RaidVoteWire.send(m.player, data);
        }
    }

    private static void markDoor(ServerPlayer p) {
        // A small reader light on the visible side of the nearest panel. No labels through walls.
        var eye = p.getEyePosition();
        var look = p.getLookAngle();
        for (var gate : run.gates.values()) {
            if (run.manual(gate) || run.opened.contains(gate.id())) continue;
            for (var button : gate.buttons()) {
                var delta = Vec3.atCenterOf(button).subtract(eye);
                if (delta.lengthSqr() > run.interactReach * run.interactReach || delta.dot(look) <= 0) continue;
                var hit = level.clip(new ClipContext(eye, eye.add(delta.scale(1.4)),
                        ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, p));
                if (hit.getType() != HitResult.Type.BLOCK || !button.equals(hit.getBlockPos())) continue;
                var v = hit.getLocation().subtract(delta.normalize().scale(.08));
                level.sendParticles(p, ParticleTypes.END_ROD, false, v.x, v.y, v.z, 2, .035, .06, .035, .001);
            }
        }
    }

    private static String gateHint(Member m) {
        var p = m.player;
        var hit = level.clip(new ClipContext(p.getEyePosition(), p.getEyePosition().add(
                p.getLookAngle().scale(run.interactReach)), ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, p));
        if (hit.getType() == HitResult.Type.BLOCK) {
            var pos = hit.getBlockPos();
            var gate = gateAt(pos);
            if (gate != null) {
                if (run.opened.contains(gate.id())) return "§a✓ " + gate.name() + " · 已开启";
                String reason = denied(m, gate);
                return reason == null ? "§e▶ " + gate.name() + " · 右键" + (gate.id().equals("locker") ? "刷卡" : "开启")
                        : "§c× " + gate.name() + " · " + reason;
            }
            var state = level.getBlockState(pos);
            if (RaidDoors.handOpenable(state)) return state.getValue(DoorBlock.OPEN)
                    ? "§a✓ 舱门已开 · 右键关闭" : "§e▶ 普通舱门 · 右键开启";
            if (RaidDoors.lockedMessage(state) != null) return "§c× 刷卡门 · 暂未开放";
        }
        return RaidSupplies.objective(run, p, squad.values(), crewCleared());
    }

    private static void checkTeam() {
        if (squad.values().stream().noneMatch(Member::up)) finish("小队团灭，撤离失败");
        else if (ballot.id != null) {
            int now = level.getServer().getTickCount();
            if (ballot.remaining(now) == 0) {
                ballot.close();
                syncVote(now);
                announce("放弃投票到期，继续突袭。");
                return;
            }
            var eligible = squad.values().stream().filter(m -> !m.dead).map(m -> m.id).toList();
            boolean online = squad.values().stream().allMatch(m -> m.dead || m.player != null && !m.player.hasDisconnected());
            if (ballot.votes.keySet().retainAll(eligible) || now % 10 == 0) syncVote(now);
            if (ballot.passed(eligible, online, now)) finish("全队同意放弃，团灭失败");
        }
    }

    static void radio(net.minecraft.sounds.SoundEvent sound) {
        for (var m : squad.values()) if (m.player != null && m.player.level() == level)
            m.player.playNotifySound(sound, SoundSource.PLAYERS, .65f, 1);
    }

    static void announce(String message) {
        for (var m : squad.values()) m.tell(message);
    }

    private static void disconnect(ServerPlayer p) {
        atmosphereViewers.remove(p.getUUID());
        scenes.remove(p.getUUID());
        var m = squad.get(p.getUUID());
        if (closing || m == null || m.player != p) return;
        if (run == null) {
            leave(p);
            return;
        }
        m.cancel();
        for (var other : squad.values()) if (other.target == m) other.cancel();
        ballot.votes.remove(m.id);
        zones.disconnect(p);
        // A disconnected downed member can bleed out while teammates are still fighting.
        // These copies are only for that death or a timeout, never for restoring a live player.
        m.offlinePosition = p.position();
        m.offlineGear = handoffGear(p, m.bleed > 0).stream().map(ItemStack::copy).toList();
        m.detached = InventorySnapshot.detachMenu(p);
        m.player = null;
        reconnect.disconnect(m.id, squad.size(), p.server.getTickCount());
        announce(m.name + " 暂时离线，保留席位 120 秒。");
    }

    private static void expire(int tick) {
        if (reconnect.teamExpired(tick)) {
            finish("全队离线超过 60 秒，突袭中止");
            return;
        }
        var expired = reconnect.expired(tick);
        if (expired.isEmpty()) return;
        for (var id : expired) {
            reconnect.remove(id, tick);
            var m = squad.remove(id);
            if (m == null) continue;
            // The personal reconnect and bleed timers can both end on this tick.
            if (!reconnect.paused() && m.bleed == 1 && m.stepBleed(squad.values(), ignored -> {})) onCasualty(m);
            RaidRecap.leave(run, m);
            for (var item : m.offlineGear) transfer(m, item);
            m.offlineGear = List.of();
            m.offlinePosition = null;
            m.detached = null;
            announce(m.name + " 重连超时，已离队。");
        }
        if (squad.isEmpty()) finish("重连超时，突袭中止");
        else if (!reconnect.paused()) checkTeam();
    }

    private static void login(ServerPlayer p) {
        try {
            RaidReturn.login(p);
        } catch (RuntimeException error) {
            LogUtils.getLogger().error("[cs2raid] Failed to recover menu for {}", p.getUUID(), error);
            p.sendSystemMessage(Component.literal("背包恢复未完成，请联系管理员。"));
            return;
        }
        if (world == null) return;
        int tick = p.server.getTickCount();
        if (run != null) expire(tick);
        var m = squad.get(p.getUUID());
        if (m == null) {
            if (world.pending(p.getUUID())) restore(p);
            else RaidOwnership.release(p);
            return;
        }
        if (run == null || !reconnect.reconnect(m.id, tick)) return;
        m.player = p;
        m.offlineGear = List.of();
        m.offlinePosition = null;
        if (ballot.remaining(tick) > 0 && !m.dead) {
            votePrompt(p);
            syncVote(tick);
        }
        RaidOwnership.claim(p);
        p.addTag("cs2_icebreaker");
        if (m.detached != null) {
            m.detached.apply(p);
            m.detached = null;
            InventorySnapshot.sync(p);
        }
        if (m.dead) {
            applyDownedPose(p, null);
            spectate(m);
        } else if (m.bleed > 0) {
            p.addTag(DOWN);
            applyDownedPose(p, Pose.SWIMMING);
            p.setHealth(1);
        }
        if (!m.dead) saturate(p);
        zones.update(p, run.stage);
        RaidDoorWire.sync(p, true);
        m.syncVision(true);
        syncRaidAtmosphere(p, true, shouldSnow(run.stage));
        announce(m.name + " 已重连，继续突袭。");
        if (!zones.events.status().isEmpty()) m.tell("§b" + zones.events.status());
        if (!m.dead && m.downs >= RaidRules.MAX_DOWNS && m.bleed == 0)
            m.tell("§e救援已用完，下次致命伤将直接阵亡。");
        m.tell(status(m));
    }

    private static void leave(ServerPlayer p) {
        if (closing) return;
        var m = squad.remove(p.getUUID());
        if (m == null) return;
        reconnect.remove(m.id, p.server.getTickCount());
        m.cancel();
        if (run == null) {
            RaidOwnership.release(p);
            if (p.containerMenu instanceof RaidKitMenu) p.closeContainer();
            resize();
        } else {
            zones.disconnect(p);
            RaidRecap.leave(run, m);
            try {
                for (var item : handoffGear(p, false)) transfer(m, item);
            } finally {
                restore(p);
                reconnect.checkRoster(squad.size(), p.server.getTickCount());
                checkTeam();
            }
        }
    }

    private static void restore(ServerPlayer p) {
        restoreParty(List.of(p));
    }

    private static void restoreParty(List<ServerPlayer> players) {
        var failed = world.restoreParty(players);
        for (var p : players) {
            var error = failed.get(p);
            if (error != null) {
                LogUtils.getLogger().error("[cs2raid] pending login recovery for {}", p.getUUID(), error);
                p.sendSystemMessage(Component.literal("恢复未完成，原包记录已保留，请重新登录重试或联系管理员。"));
            }
            if (!world.pending(p.getUUID())) RaidOwnership.release(p);
            if (!p.hasDisconnected()) {
                RaidDoorWire.sync(p, false);
                atmosphereViewers.remove(p.getUUID());
                syncRaidAtmosphere(p, false, false);
            }
        }
    }

    private static void finish(String result) {
        finish(result, false);
    }

    private static void finish(String result, boolean success) {
        if (closing || squad.isEmpty() && run == null && (world == null || !world.active())) return;
        closing = true;
        try {
            try {
                LogUtils.getLogger().info("[cs2raid] {} | stage={} points={}", result, run == null ? 0 : run.stage,
                        run == null ? 0 : run.points);
                announce(result);
                cleanBlood();
                RaidRecap.finish(run, level, squad.values(), result, success);
                var returning = new ArrayList<ServerPlayer>();
                for (var m : squad.values()) {
                    if (m.player == null) continue;
                    m.cancel();
                    if (run != null && !level.getServer().isRunning() && world.pending(m.id)) {
                        InventorySnapshot.detachMenu(m.player);
                        continue;
                    }
                    returning.add(m.player);
                }
                restoreParty(returning);
                for (var id : new ArrayList<>(atmosphereViewers)) {
                    var viewer = level.getServer().getPlayerList().getPlayer(id);
                    if (viewer != null && !TerminalCampaign.ownsAtmosphere(viewer)) {
                        syncRaidAtmosphere(viewer, false, false);
                        viewer.displayClientMessage(Component.empty(), true);
                    }
                }
                atmosphereViewers.clear();
                if (zones != null) zones.clear();
                var drops = new java.util.ArrayList<net.minecraft.world.entity.Entity>();
                for (var entity : level.getAllEntities()) if (entity.getTags().contains("cs2_raid_drop")) drops.add(entity);
                drops.forEach(net.minecraft.world.entity.Entity::discard);
            } finally {
                for (var box : fallen.values()) box.clear();
                if (world.active()) world.reset(level);
            }
        } finally {
            resetSession();
        }
    }

    private static void resetSession() {
        fallen.clear();
        squad.clear();
        atmosphereViewers.clear();
        scenes.clear();
        sendingAtmosphere = null;
        ballot = new RaidBallot();
        reconnect.clear();
        run = null;
        com.sandrone.cs2grenade.GrenadeManager.smokeListener(null);
        zones = null;
        closing = false;
    }
}
