package com.sandrone.cs2ai;

import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Optional, one-shot side objectives owned by this raid. Never advance a main objective. */
final class RaidEvents {
    static final int CHANNEL = 60, WINDOW = 120 * 20, SUPPORT = 6 * 20;
    enum Event {
        RESCUE(1, 1, "rescue", "失联小队", "接通救援电台"),
        BLACKOUT(2, 2, "blackout", "局部停电", "恢复备用电源"),
        CONVOY(3, 4, "convoy", "黑狐运输队", "截获货物");
        final int start, last;
        final String key, name, action;
        Event(int start, int last, String key, String name, String action) {
            this.start = start;
            this.last = last;
            this.key = key;
            this.name = name;
            this.action = action;
        }
    }

    private final ServerLevel level;
    private final RaidDeployment.Signals plan;
    private List<BlockPos> terminals = List.of();
    private RaidLighting power;
    private TrainingBot courier, escort;
    private Event active;
    private int remaining, entered;
    private boolean support;

    RaidEvents(ServerLevel level, RaidDeployment.Signals plan) {
        this.level = level;
        this.plan = plan;
    }

    void enter(int stage, RaidWorld world, List<TrainingBot> units) {
        if (stage <= entered) return;
        entered = stage;
        if (active != null && stage > active.last) end("已略过，主线照常推进");
        if (stage > 2) support = false;
        for (var event : Event.values()) {
            if (event.start != stage || !plan.selected().contains(event.key)) continue;
            String clue;
            switch (event) {
                case RESCUE -> {
                    if (!level.getBlockState(plan.relay()).is(Blocks.CARTOGRAPHY_TABLE)) return;
                    terminals = List.of(plan.relay());
                    clue = "收到求救信号！去医务室西北侧的制图台接通电台，友军将掩护轮机舱推进";
                }
                case BLACKOUT -> {
                    terminals = plan.breakers().stream().filter(p -> level.getBlockState(p).is(Blocks.BLAST_FURNACE)).toList();
                    if (terminals.isEmpty()) return;
                    if (!world.lightsOut(level, plan.lamps())) { terminals = List.of(); return; }
                    power = world.lighting();
                    RaidLoop.radio(SoundEvents.COPPER_BULB_TURN_OFF);
                    clue = "轮机舱照明中断。B1 两侧走道靠船尾的高炉均可恢复供电，也可摸黑通过";
                }
                case CONVOY -> {
                    // Use existing guards and their normal combat/avoidance logic. No reinforcement spawns.
                    var guards = units.stream().filter(bot -> bot.isAlive() && bot.raid != null
                                    && bot.raid.role == BotRole.BLACK_DIV && RaidDeployment.BEND.equals(bot.raid.zoneId))
                            .sorted(Comparator.comparingDouble(bot ->
                                    Math.abs(bot.getX() - bot.brain.expeditionBounds().getCenter().x))).toList();
                    if (guards.size() < 2 || plan.route().isEmpty()
                            || plan.route().stream().anyMatch(p -> !RaidDeployment.clear(level, BlockPos.containing(p)))) return;
                    courier = guards.get(0);
                    escort = guards.get(1);
                    courier.raid.opening(plan.route());
                    escort.raid.opening(plan.route());
                    clue = "截获黑狐通话！两人正沿 B1 U 形弯向西梯转运货物。拦下带金色火星的携货员，或趁机绕行";
                }
                default -> throw new IllegalStateException();
            }
            active = event;
            remaining = WINDOW;
            RaidLoop.announce("§b可选 · " + event.name + " · 120 秒 §f" + clue
                    + (terminals.isEmpty() ? "" : "。靠近蓝色电火花右键或 /cs2raid use，保持 3 秒"));
            RaidLoop.radio(event == Event.BLACKOUT ? SoundEvents.BEACON_DEACTIVATE : SoundEvents.NOTE_BLOCK_PLING.value());
        }
    }

    int outageAge() { return active == Event.BLACKOUT ? WINDOW - remaining : -1; }

    void tick() {
        if (power != null) power.tick(level);
        if (active == null) return;
        if (--remaining <= 0) end("窗口已结束");
        else if (active == Event.CONVOY && (!courier.isAlive() || courier.isRemoved()
                || courier.position().distanceToSqr(plan.route().getLast()) <= 2.25)) end("运输信号消失");
    }

    String status() {
        if (active == null) return support ? "失联小队已就位 · 轮机舱有一次掩护" : "";
        String where = switch (active) {
            case RESCUE -> "医务室西北侧制图台";
            case BLACKOUT -> "轮机舱 B1 两侧靠船尾的高炉";
            case CONVOY -> "B1 U 形弯至西梯 · 拦截携货员";
        };
        return "可选 · " + active.name + " · " + where + " · " + Math.ceilDiv(remaining, 20) + " 秒";
    }

    private void end(String text) {
        if (active == null) return;
        if (active == Event.BLACKOUT) power.restorePower(level);
        if (courier != null && courier.isAlive()) courier.raid.opening(List.of());
        if (escort != null && escort.isAlive()) escort.raid.opening(List.of());
        RaidLoop.announce("§7" + active.name + " · " + text);
        active = null;
        terminals = List.of();
        courier = escort = null;
        remaining = 0;
    }

    boolean terminal(BlockPos pos) { return terminals.contains(pos); }

    // Interact only with the same visible fixture. Never use a console through the bulkhead.
    private Vec3 visible(ServerPlayer player, BlockPos pos, double reach) {
        if (player.level() != level || !RaidZones.standing(player) || !level.hasChunkAt(pos)) return null;
        var eye = player.getEyePosition();
        var center = Vec3.atCenterOf(pos);
        if (eye.distanceToSqr(center) > reach * reach) return null;
        var hit = level.clip(new ClipContext(eye, center, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
        if (hit.getType() != HitResult.Type.BLOCK || !hit.getBlockPos().equals(pos)) return null;
        return hit.getLocation().subtract(center.subtract(eye).normalize().scale(.08));
    }

    void mark(ServerPlayer player) {
        if (active == null) return;
        for (var terminal : terminals) {
            var v = visible(player, terminal, 12);
            if (v != null) level.sendParticles(player, ParticleTypes.ELECTRIC_SPARK, false,
                    v.x, v.y, v.z, 5, .16, .14, .16, .025);
        }
        if (courier != null && courier.isAlive() && player.distanceToSqr(courier) < 24 * 24
                && player.hasLineOfSight(courier)) {
            level.sendParticles(player, ParticleTypes.WAX_ON, false, courier.getX(), courier.getY() + 1,
                    courier.getZ(), 5, .24, .22, .24, .01);
        }
    }

    private boolean reachable(ServerPlayer player, BlockPos pos) {
        return terminal(pos) && visible(player, pos, Math.min(4, player.blockInteractionRange())) != null
                && level.getBlockState(pos).is(active == Event.RESCUE ? Blocks.CARTOGRAPHY_TABLE : Blocks.BLAST_FURNACE);
    }

    boolean use(RaidLoop.Member m, BlockPos clicked) {
        if (!m.up() || m.player == null) return false;
        for (var p : terminals) {
            if ((clicked != null && !p.equals(clicked)) || !reachable(m.player, p)) continue;
            if (p.equals(m.signal)) return true;
            m.cancel();
            m.signal = p;
            m.signalFrom = m.player.position();
            m.slot = m.player.getInventory().selected;
            return true;
        }
        return false;
    }

    String action() { return active == null ? "任务结束" : active.action; }

    void channel(RaidLoop.Member m) {
        if (!reachable(m.player, m.signal) || m.slot != m.player.getInventory().selected
                || m.player.position().distanceToSqr(m.signalFrom) > 1) {
            m.cancel();
            m.notice("§7操作中止");
        } else if (++m.progress >= CHANNEL) {
            m.cancel();
            if (active == Event.RESCUE) {
                support = true;
                end("已引导失联队员撤出。进入轮机舱中段时将压制两名黑狐 6 秒");
            } else end("已接通备用电源");
            RaidLoop.radio(SoundEvents.BEACON_ACTIVATE);
        }
    }

    void cover(List<TrainingBot> units) {
        if (!support) return;
        support = false;
        var targets = units.stream().filter(b -> b.isAlive() && b.raid != null
                && RaidDeployment.ENGINE.equals(b.raid.zoneId) && b.raid.role == BotRole.BLACK_DIV).limit(2).toList();
        for (var bot : targets) {
            bot.addEffect(new MobEffectInstance(MobEffects.BLINDNESS, SUPPORT, 0, false, false));
            level.sendParticles(ParticleTypes.CRIT, bot.getX(), bot.getY() + .9, bot.getZ(), 12, .4, .3, .4, .1);
        }
        if (!targets.isEmpty()) {
            RaidLoop.announce("§b友军掩护 · 轮机舱前哨受压制 6 秒");
            RaidLoop.radio(SoundEvents.FIREWORK_ROCKET_BLAST);
        }
    }

    ItemStack cargo(TrainingBot bot, Entity attacker, UUID match) {
        if (active != Event.CONVOY || bot != courier || match == null || !(attacker instanceof ServerPlayer player)
                || !bot.raidMatch.participating(player)) return ItemStack.EMPTY;
        var item = RaidCollectibles.Relic.CHART.create(match);
        end("已截获密航海图母版。搜刮携货员的遗物箱，个人成功撤离才计分");
        return item;
    }
}
