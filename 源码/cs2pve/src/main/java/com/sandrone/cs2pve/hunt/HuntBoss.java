package com.sandrone.cs2pve.hunt;

import com.sandrone.cs2pve.hunt.HuntBossDef.SkillDef;
import com.sandrone.cs2pve.hunt.HuntBossPose.Kind;
import com.sandrone.cs2pve.hunt.HuntBossPose.Motion;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.BossEvent;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Husk;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.Vec3;

/** Server-authoritative Hunt boss. Each wind-up locks its origin, yaw, hazard area and, if
 * applicable, its interrupt pillar until the attack finishes or is cancelled. */
public final class HuntBoss {
    public static final String BOSS_TAG = "cs2_hunt_boss";

    private final HuntBossDef def;
    private final BlockPos spawnPos;
    private final HuntBossActor entity;
    private final HuntBossPart.Rig rig;
    private final ServerBossEvent bar;
    private final float maxHp;
    private float hp;
    private boolean phase2;
    private int stunTicks;
    private int globalCooldown = 40;
    private int telegraphSeq = 1;
    private final Map<String, Integer> skillCooldowns = new HashMap<>();
    private final Set<String> disabledSkills = new HashSet<>();
    private final List<HuntTelegraph> activeTelegraphs = new ArrayList<>();
    private final Random random = new Random();
    private final Set<UUID> chargedPlayers = new HashSet<>();

    private SkillDef skill;
    private int castingRemaining;
    private Vec3 origin;
    private float yaw;
    private HuntTelegraph area;
    private Vec3 chargeDirection = Vec3.ZERO;
    private double travelled;
    private boolean charging;
    private String activePillarId = "";
    private HuntDestructibleManager pillarManager;
    private int vulnerableMarkTicks;
    private int recoveryTicks;
    private final TwinLink<HuntBoss> twinLink = new TwinLink<>();
    private Vec3 lastInside;

    public HuntBoss(ServerLevel level, HuntBossDef def, BlockPos spawnPos, HuntDifficulty diff, int playerCount) {
        this(level, def, spawnPos, diff, playerCount, false);
    }

    private HuntBoss(ServerLevel level, HuntBossDef def, BlockPos spawnPos, HuntDifficulty diff, int playerCount,
                     boolean revived) {
        this.def = def;
        this.spawnPos = spawnPos.immutable();
        float scale = diff.bossHpScale(playerCount);
        maxHp = def.baseHp() * scale;
        hp = revived ? maxHp * .5f : maxHp;
        phase2 = revived && hp <= maxHp * def.enragePct();
        rig = new HuntBossPart.Rig(def.parts(), scale);
        Kind kind = def.id().equals("crimson_archon") ? Kind.ARCHON : Kind.BUTCHER;
        lastInside = Vec3.atBottomCenterOf(spawnPos);
        entity = new HuntBossActor(level, kind, rig, lastInside, 0f, kind.width, kind.height, flags());
        if (revived) entity.setHealth(entity.getMaxHealth() * .5f);
        entity.addTag(BOSS_TAG);
        entity.addTag("cs2_hunt_boss_id:" + def.id());
        entity.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(def.moveSpeed());
        entity.getAttribute(Attributes.FOLLOW_RANGE).setBaseValue(64);
        // A dash must stop at a waist-high obstruction, not automatically step over it.
        entity.getAttribute(Attributes.STEP_HEIGHT).setBaseValue(0.0);
        if (!level.addFreshEntity(entity)) throw new IllegalStateException("Failed to spawn Hunt boss " + def.id());
        bar = new ServerBossEvent(Component.literal("§4" + def.name()),
                phase2 ? BossEvent.BossBarColor.PURPLE : BossEvent.BossBarColor.RED, BossEvent.BossBarOverlay.NOTCHED_10);
        bar.setProgress(hp / maxHp);
    }

    public HuntBossDef def() { return def; }
    public Husk entity() { return entity; }
    public HuntBossPart.Rig rig() { return rig; }
    public boolean isAlive() { return hp > 0f && entity.isAlive() && !entity.isRemoved(); }
    public boolean isPhase2() { return phase2; }
    public List<HuntTelegraph> telegraphs() { return List.copyOf(activeTelegraphs); }

    public void applyFrostVulnerability(int ticks) {
        vulnerableMarkTicks = Math.max(vulnerableMarkTicks, ticks);
        entity.setFlags(flags());
    }

    private int flags() {
        int flags = phase2 ? HuntBossPose.ENRAGED : 0;
        if (vulnerableMarkTicks > 0 || stunTicks > 0) flags |= HuntBossPose.EXPOSED;
        for (var part : rig.parts()) {
            if (!part.isBroken()) continue;
            if (part.def.id().equals("right_arm")) flags |= HuntBossPose.ARM_BROKEN;
            if (part.def.id().equals("back_core")) flags |= HuntBossPose.CORE_BROKEN;
        }
        return flags;
    }

    public void syncBar(List<ServerPlayer> players) {
        if (!isAlive()) {
            bar.removeAllPlayers();
            return;
        }
        bar.setProgress(Math.clamp(hp / maxHp, 0f, 1f));
        for (ServerPlayer previous : List.copyOf(bar.getPlayers())) {
            if (previous.level() != entity.level() || players.stream().noneMatch(p -> p == previous)) {
                bar.removePlayer(previous);
            }
        }
        for (ServerPlayer p : players) {
            if (HuntBossWire.connected(p) && p.level() == entity.level() && !bar.getPlayers().contains(p)) bar.addPlayer(p);
        }
    }

    public boolean onIncomingDamage(ServerLevel level, DamageSource source, float rawAmount, HuntSession session) {
        ServerPlayer shooter = HuntBossActor.shooter(source, session);
        if (shooter == null || !isAlive() || entity.level() != level) return true;
        Projectile projectile = source.getDirectEntity() instanceof Projectile p ? p : null;
        var part = entity.impactPart(projectile);
        if (source.getDirectEntity() == shooter && !source.is(net.minecraft.tags.DamageTypeTags.IS_EXPLOSION)) {
            Vec3 eye = shooter.getEyePosition();
            var melee = rig.trace(entity.position(), entity.getYRot(), eye, eye.add(shooter.getLookAngle().scale(6)));
            if (melee != null) part = melee.part();
        }
        float surface = part == null || part.isBroken() ? 1f : part.def.damageMultiplier();
        var result = rig.applyContact(projectile, source.typeHolder().getRegisteredName(), part,
                rawAmount, vulnerableMarkTicks > 0 || stunTicks > 0,
                HuntTaCZBridge.classifyHit(source, shooter).bonusAgainstBossWeakpoint());
        if (!result.accepted() || result.appliedDamage() <= 0) return true;
        float applied = Math.min(hp, result.appliedDamage());
        hp -= applied;
        entity.confirm(session, shooter, projectile, HuntWire.HitType.classify(surface, result.partBroken() || hp <= .001f));
        // The proxy's vanilla health has an attribute cap. Never derive real HP from it.
        entity.setHealth(Math.max(1f, entity.getMaxHealth() * hp / maxHp));
        session.stats.recordDamage(shooter.getUUID(), shooter.getScoreboardName(), applied, true, false);
        session.frenzy.addDamageCharge(session.stateOf(shooter.getUUID()), applied, maxHp * 0.25f);
        if (hp <= 0.001f) {
            hp = 0;
            kill();
            session.onBossDefeated(this);
            session.syncHudImmediate();
            return true;
        }
        if (result.partBroken()) {
            if (!result.disabledSkill().isEmpty()) disabledSkills.add(result.disabledSkill());
            String effect = def.skills().stream().filter(s -> s.id().equals(result.disabledSkill()))
                    .map(s -> "，永久禁用" + s.name()).findFirst().orElse("");
            session.broadcast("§6[首领] " + part.def.name() + " 已击破" + effect + "！");
            HuntEffects.sound(session, entity.blockPosition(), SoundEvents.IRON_GOLEM_DAMAGE, SoundSource.HOSTILE, 1.8f, 0.7f);
            stun(session, 80);
        }
        if (!phase2 && hp <= maxHp * def.enragePct()) {
            phase2 = true;
            session.broadcast("§c§l[首领] " + def.name() + " 进入狂暴阶段！");
            HuntEffects.sound(session, entity.blockPosition(), SoundEvents.ENDER_DRAGON_GROWL, SoundSource.HOSTILE, 2f, 0.65f);
            bar.setColor(BossEvent.BossBarColor.PURPLE);
            entity.setFlags(flags());
        }
        return true;
    }

    public boolean onPillarBroken(String pillarId, HuntSession session) {
        if (activePillarId.isEmpty() || !activePillarId.equals(pillarId) || !isAlive()) return false;
        stun(session, def.stunTicks());
        session.broadcast("§a[首领] 共振中断！§e" + def.name() + " 陷入 " + (stunTicks / 20) + " 秒虚弱。");
        return true;
    }

    private void cancelAttack() {
        if (pillarManager != null) pillarManager.setPillarVulnerable(activePillarId, false);
        pillarManager = null;
        activePillarId = "";
        activeTelegraphs.clear();
        chargedPlayers.clear();
        skill = null;
        area = null;
        charging = false;
        castingRemaining = 0;
        recoveryTicks = 0;
    }

    private void stopMoving() {
        entity.getNavigation().stop();
        entity.setNoAi(true);
        entity.setDeltaMovement(Vec3.ZERO);
    }

    private void stun(HuntSession session, int ticks) {
        cancelAttack();
        stopMoving();
        stunTicks = Math.max(stunTicks, ticks);
        entity.animate(Motion.STUN, stunTicks, flags());
        session.syncHudImmediate();
    }

    private void recover(HuntSession session) {
        cancelAttack();
        recoveryTicks = 10;
        entity.animate(Motion.IMPACT, recoveryTicks, flags());
        session.syncHudImmediate();
    }

    public void tick(ServerLevel level, HuntDifficulty diff, List<ServerPlayer> living, HuntSession session) {
        if (!isAlive()) return;
        if (vulnerableMarkTicks > 0 && --vulnerableMarkTicks == 0) entity.setFlags(flags());
        skillCooldowns.replaceAll((k, v) -> Math.max(0, v - 1));
        if (!session.insideArena(entity.blockPosition())) {
            stopMoving();
            entity.teleportTo(lastInside.x, lastInside.y, lastInside.z);
            recover(session);
            return;
        }
        lastInside = entity.position();
        if (stunTicks > 0) {
            if (--stunTicks == 0) entity.animate(Motion.IDLE, 0, flags());
            else if (stunTicks % 10 == 0) {
                HuntEffects.particles(session, ParticleTypes.CRIT, entity.getX(), entity.getY() + entity.getBbHeight(), entity.getZ(),
                        5, 0.5, 0.2, 0.5, 0.05);
            }
            return;
        }
        if (recoveryTicks > 0) {
            if (--recoveryTicks == 0) entity.animate(Motion.IDLE, 0, flags());
            return;
        }
        if (skill != null) {
            entity.face(yaw);
            if (charging) {
                advanceCharge(level, diff, living, session);
            } else if (pillarManager != null && !pillarManager.availablePillar(activePillarId)) {
                // An unloaded or externally removed target cannot be interrupted. Never punish the squad.
                stun(session, def.stunTicks());
            } else if (--castingRemaining <= 0) {
                execute(level, diff, living, session);
            } else {
                activeTelegraphs.replaceAll(t -> t.withTimeLeft(castingRemaining));
            }
            return;
        }

        if (globalCooldown > 0) globalCooldown--;
        ServerPlayer target = living.stream().filter(session::isCombatant)
                .filter(p -> session.insideArena(p.blockPosition()))
                .min(Comparator.comparingDouble(p -> entity.distanceToSqr(p)
                        + (entity.hasLineOfSight(p) ? 0 : 10000))).orElse(null);
        if (target == null) {
            stopMoving();
            return;
        }
        entity.setNoAi(false);
        Vec3 delta = target.position().subtract(entity.position());
        double distance = delta.horizontalDistance();
        float facing = distance < 0.01 ? entity.getYRot() : HuntTelegraph.yawTo(delta.x, delta.z);
        entity.face(facing);
        if (globalCooldown == 0 && entity.hasLineOfSight(target)) {
            List<String> pillars = HuntBossCombat.pillars(def.pillarIds(), id -> session.destructibles.availablePillar(id)
                    && !session.destructibles.get(id).state.isVulnerable());
            SkillDef next = pickSkill(diff, distance, !pillars.isEmpty());
            if (next != null) {
                begin(level, next, facing, pillars, session);
                return;
            }
        }
        if (distance < 2.1 && entity.hasLineOfSight(target)) entity.getNavigation().stop();
        else if (entity.tickCount % 8 == 0) entity.getNavigation().moveTo(target, 1);
    }

    private SkillDef pickSkill(HuntDifficulty diff, double distance, boolean hasPillar) {
        List<SkillDef> pool = def.skills().stream()
                .filter(s -> !disabledSkills.contains(s.id()) && skillCooldowns.getOrDefault(s.id(), 0) <= 0)
                .filter(s -> !s.phase2Only() || phase2)
                .filter(s -> !s.hellOnly() || diff.extraPhase2Moves)
                .filter(s -> HuntBossCombat.canReach(s, distance, hasPillar))
                .toList();
        if (pool.isEmpty()) return null;
        int choice = random.nextInt(pool.stream().mapToInt(SkillDef::weight).sum());
        for (SkillDef candidate : pool) {
            choice -= candidate.weight();
            if (choice < 0) return candidate;
        }
        return null;
    }

    private void begin(ServerLevel level, SkillDef next, float facing, List<String> pillars, HuntSession session) {
        stopMoving();
        skill = next;
        origin = entity.position();
        yaw = facing;
        entity.face(yaw);
        castingRemaining = skill.telegraphTicks();
        skillCooldowns.put(skill.id(), skill.cooldownTicks());
        globalCooldown = phase2 ? 50 : 75;
        Motion motion;
        double y = origin.y + 0.06;
        switch (skill.type()) {
            case CHARGE_WALL -> {
                motion = Motion.BRACE;
                chargeDirection = new Vec3(HuntTelegraph.forwardX(yaw), 0, HuntTelegraph.forwardZ(yaw));
                travelled = 0;
                float length = (float) clearDistance(level, session, skill.length());
                area = HuntTelegraph.rect(telegraphSeq++, origin.x, y, origin.z, yaw,
                        skill.width(), length, castingRemaining, skill.lethal(), 0xFF4422);
            }
            case SHOCKWAVE_RING -> {
                motion = Motion.SLAM;
                area = HuntTelegraph.circle(telegraphSeq++, origin.x, y, origin.z,
                        skill.radius(), castingRemaining, skill.lethal(), 0xFF8822);
            }
            case CONE_SWEEP -> {
                motion = Motion.SWEEP;
                area = HuntTelegraph.cone(telegraphSeq++, origin.x, y, origin.z, yaw,
                        skill.radius(), skill.angleDeg(), castingRemaining, skill.lethal(), 0xFF2255);
            }
            case PILLAR_ULTIMATE -> {
                motion = Motion.CHANNEL;
                castingRemaining = def.channelTicks();
                activePillarId = pillars.get(random.nextInt(pillars.size()));
                pillarManager = session.destructibles;
                pillarManager.setPillarVulnerable(activePillarId, true);
                var column = pillarManager.get(activePillarId);
                Vec3 center = column.anchor.getBoundingBox().getCenter();
                activeTelegraphs.add(HuntTelegraph.beam(telegraphSeq++, origin.x, origin.y + 2, origin.z,
                        center.x, center.y, center.z, castingRemaining, 0xEE53FF));
                area = HuntTelegraph.circle(telegraphSeq++, origin.x, y, origin.z,
                        skill.radius(), castingRemaining, true, 0xED41CA);
                session.broadcast("§d§l[首领] 冷却柱共振！§f击破发光的「" + column.def.name() + "」或撤出震荡范围！");
            }
            case SUMMON_MINIONS -> {
                motion = Motion.SUMMON;
                session.broadcast("§e[首领] " + def.name() + " 正在召唤增援！");
            }
            default -> throw new IllegalStateException("Unknown Hunt boss skill " + skill.type());
        }
        if (area != null) activeTelegraphs.add(area);
        entity.animate(motion, castingRemaining, flags());
        session.syncHudImmediate();
    }

    private double clearDistance(ServerLevel level, HuntSession session, double maxDistance) {
        var body = entity.getBoundingBox();
        Vec3 feet = entity.position();
        return HuntBossCombat.sweep(maxDistance, d -> {
            Vec3 offset = chargeDirection.scale(d);
            return session.insideArena(BlockPos.containing(feet.add(offset)))
                    && level.noCollision(entity, body.move(offset));
        });
    }

    private boolean atRisk(ServerPlayer p, HuntSession session) {
        return session.isCombatant(p) && session.insideArena(p.blockPosition())
                && p.getY() >= origin.y - 1.25 && p.getY() <= origin.y + 2.5;
    }

    private void advanceCharge(ServerLevel level, HuntDifficulty diff, List<ServerPlayer> living, HuntSession session) {
        double previous = travelled;
        double intent = Math.min(def.chargeSpeed(), Math.max(0, area.length() - travelled));
        double step = clearDistance(level, session, intent);
        entity.move(MoverType.SELF, chargeDirection.scale(step));
        entity.setDeltaMovement(Vec3.ZERO);
        travelled = Math.max(previous, area.forwardDistance(entity.getX(), entity.getZ()));
        for (ServerPlayer p : living) {
            if (atRisk(p, session) && HuntBossCombat.crossed(area, p.getX(), p.getZ(), previous, travelled)
                    && chargedPlayers.add(p.getUUID())) {
                p.hurt(level.damageSources().mobAttack(entity), skill.damage() * diff.damageMultiplier);
            }
        }
        boolean blocked = step < intent - 1e-4 || travelled < previous + intent - 1e-4;
        boolean finished = travelled >= area.length() - 1e-4;
        // Virtual arena limits or a removed wall stop travel without awarding a false wall stun.
        if (!blocked && !finished) return;
        if (!level.noCollision(entity, entity.getBoundingBox().move(chargeDirection.scale(0.02)))) {
            HuntEffects.sound(session, entity.blockPosition(), SoundEvents.ANVIL_LAND, SoundSource.HOSTILE, 1.8f, 0.7f);
            stun(session, def.stunTicks());
            session.broadcast("§e[首领] " + def.name() + " 撞墙！绕到背后攻击核心！");
        } else {
            recover(session);
        }
    }

    private void execute(ServerLevel level, HuntDifficulty diff, List<ServerPlayer> living, HuntSession session) {
        if (skill.type() == HuntBossDef.SkillType.CHARGE_WALL) {
            charging = true;
            activeTelegraphs.clear();
            entity.animate(Motion.CHARGE, (int) Math.ceil(area.length() / def.chargeSpeed()), flags());
            session.syncHudImmediate();
            return;
        }
        if (skill.type() == HuntBossDef.SkillType.SUMMON_MINIONS) {
            session.horde.enqueue("runner", 4);
        } else {
            boolean wave = skill.type() == HuntBossDef.SkillType.SHOCKWAVE_RING;
            float damage = skill.damage() * diff.damageMultiplier;
            for (ServerPlayer p : living) {
                if (!atRisk(p, session) || !area.covers(p.getX(), p.getZ()) || (wave && !p.onGround())) continue;
                p.hurt(level.damageSources().mobAttack(entity), damage);
            }
            if (skill.type() == HuntBossDef.SkillType.PILLAR_ULTIMATE) {
                HuntEffects.sound(session, entity.blockPosition(), SoundEvents.WITHER_SPAWN, SoundSource.HOSTILE, 1.5f, 0.7f);
                session.broadcast("§4§l[首领] 共振完成，震荡已释放！");
            } else if (wave) {
                HuntEffects.particles(session, ParticleTypes.CAMPFIRE_COSY_SMOKE, origin.x, origin.y + 0.2, origin.z,
                        25, skill.radius() * 0.4, 0.1, skill.radius() * 0.4, 0.03);
                HuntEffects.sound(session, entity.blockPosition(), SoundEvents.IRON_GOLEM_ATTACK, SoundSource.HOSTILE, 1.5f, 0.7f);
            }
        }
        recover(session);
    }

    /** A single attempt per downed actor, even if recovery is refused. A replacement has a new identity. */
    static final class TwinLink<T> {
        private T downed;
        private int remaining;

        boolean ready(T fallen, int delay) {
            if (fallen != downed) {
                downed = fallen;
                remaining = Math.max(1, delay);
            }
            return fallen != null && remaining > 0 && --remaining == 0;
        }
    }

    public void tickTwinLink(HuntBoss twin, HuntSession session) {
        if (twin == null) return;
        // Only the first boss needs to declare the pair in the map definition.
        int delay;
        if (def.twinId().equals(twin.def.id())) delay = def.twinReviveTicks();
        else if (twin.def.twinId().equals(def.id())) delay = twin.def.twinReviveTicks();
        else return;
        if (twinLink.ready(isAlive() && !twin.isAlive() ? twin : null, delay)
                && session.reviveTwin(twin)) {
            session.broadcast("§c[Boss] 双子共鸣！" + twin.def.name() + " 以 50% 生命复活！");
        }
    }

    HuntBoss reviveHalf(ServerLevel level, HuntDifficulty diff, int playerCount) {
        return new HuntBoss(level, def, spawnPos, diff, playerCount, true);
    }

    public void kill() {
        cancelAttack();
        bar.removeAllPlayers();
        if (!entity.isRemoved()) entity.discard();
    }
}
