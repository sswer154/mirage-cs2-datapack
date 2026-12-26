package com.sandrone.cs2pve.hunt;

import com.sandrone.cs2coopmodels.CoopEnemyTracker;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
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
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.Husk;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.Vec3;

/**
 * Runtime ground/multi-part Boss controller supporting:
 * - multi-part rotated hitboxes & breakable limbs permanently disabling skills
 * - charge-into-wall stun, jumpable shockwave ring, cone sweep
 * - pillar-interruptible ultimate channel & Phase-2 enrage
 * - twin boss synchronized HP/revive timer hook (for future Map C)
 */
public final class HuntBoss {
    public static final String BOSS_TAG = "cs2_hunt_boss";

    private final HuntBossDef def;
    private final Husk entity;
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

    // Active casting / charge state
    private HuntBossDef.SkillDef castingSkill;
    private int castingRemaining;
    private Vec3 chargeDir = Vec3.ZERO;
    private boolean charging;
    private boolean channelingPillarUlt;
    private String activePillarId = "";
    private int vulnerableMarkTicks;
    private int twinDownTicks = -1;

    public HuntBoss(ServerLevel level, HuntBossDef def, BlockPos spawnPos,
                    HuntDifficulty diff, int playerCount) {
        this.def = def;
        float scale = diff.bossHpScale(playerCount);
        this.maxHp = def.baseHp() * scale;
        this.hp = this.maxHp;
        this.rig = new HuntBossPart.Rig(def.parts(), scale);
        this.entity = new Husk(EntityType.HUSK, level);
        this.entity.moveTo(spawnPos.getX() + 0.5, spawnPos.getY(), spawnPos.getZ() + 0.5, 0f, 0f);
        this.entity.setCustomName(Component.literal("§4§l" + def.name()));
        this.entity.setCustomNameVisible(true);
        this.entity.setPersistenceRequired();
        this.entity.addTag(BOSS_TAG);
        this.entity.addTag("cs2_hunt_boss_id:" + def.id());
        var hpAttr = this.entity.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH);
        if (hpAttr != null) hpAttr.setBaseValue(this.maxHp);
        this.entity.setHealth(this.maxHp);
        var kbAttr = this.entity.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.KNOCKBACK_RESISTANCE);
        if (kbAttr != null) kbAttr.setBaseValue(1.0);
        level.addFreshEntity(this.entity);
        CoopEnemyTracker.registerOrRefresh(this.entity, def.coopVariant());
        this.bar = new ServerBossEvent(Component.literal("§4" + def.name()),
                BossEvent.BossBarColor.RED, BossEvent.BossBarOverlay.NOTCHED_10);
    }

    public HuntBossDef def() { return def; }
    public Husk entity() { return entity; }
    public HuntBossPart.Rig rig() { return rig; }
    public boolean isAlive() { return hp > 0f && entity.isAlive() && !entity.isRemoved(); }
    public boolean isPhase2() { return phase2; }
    public List<HuntTelegraph> telegraphs() { return List.copyOf(activeTelegraphs); }

    public void applyFrostVulnerability(int ticks) {
        vulnerableMarkTicks = Math.max(vulnerableMarkTicks, ticks);
    }

    public void syncBar(List<ServerPlayer> players) {
        bar.setProgress(Math.clamp(hp / maxHp, 0f, 1f));
        for (ServerPlayer p : players) {
            if (!bar.getPlayers().contains(p)) bar.addPlayer(p);
        }
    }

    public boolean onIncomingDamage(ServerLevel level, DamageSource source, float rawAmount,
                                    HuntSession session) {
        if (!isAlive()) return true;
        Object proj = source.getDirectEntity() instanceof Projectile p ? p : null;
        String channel = source.typeHolder().getRegisteredName();
        Vec3 hitPos = proj instanceof Projectile p ? p.position() : entity.position().add(0, entity.getBbHeight() * 0.5, 0);
        HuntBossPart.HitOutcome outcome = rig.applyHit(proj, channel, entity.position(),
                entity.yBodyRot, hitPos, rawAmount, vulnerableMarkTicks > 0 || stunTicks > 0);
        if (!outcome.accepted()) return true;
        hp = Math.max(0f, hp - outcome.appliedDamage());
        entity.setHealth(Math.max(1f, hp));
        if (source.getEntity() instanceof ServerPlayer sp) {
            session.stats.recordDamage(sp.getUUID(), sp.getScoreboardName(), outcome.appliedDamage(), true, false);
            session.frenzy.addDamageCharge(session.stateOf(sp.getUUID()), outcome.appliedDamage(), maxHp * 0.25f);
        }
        if (outcome.partBroken()) {
            stunTicks = Math.max(stunTicks, 80);
            if (!outcome.disabledSkill().isEmpty()) {
                disabledSkills.add(outcome.disabledSkill());
            }
            session.broadcast("§6[Boss] 部位破坏！§e" + outcome.partId()
                    + (outcome.disabledSkill().isEmpty() ? "（Boss 硬直 4 秒）" : "（永久禁用技能：" + outcome.disabledSkill() + "）"));
            level.playSound(null, entity.blockPosition(), SoundEvents.IRON_GOLEM_DAMAGE, SoundSource.HOSTILE, 1.8f, 0.7f);
        }
        if (!phase2 && hp <= maxHp * def.enragePct()) {
            phase2 = true;
            session.broadcast("§c§l[Boss] " + def.name() + " 进入二阶段狂暴！");
            level.playSound(null, entity.blockPosition(), SoundEvents.ENDER_DRAGON_GROWL, SoundSource.HOSTILE, 2.0f, 0.65f);
            bar.setColor(BossEvent.BossBarColor.PURPLE);
        }
        if (hp <= 0.001f) {
            hp = 0f;
            kill();
            session.onBossDefeated(this);
        }
        return true; // Always cancel vanilla double damage; we manage authoritative HP.
    }

    public void onPillarBroken(String pillarId, HuntSession session) {
        if (!channelingPillarUlt || (!activePillarId.isEmpty() && !activePillarId.equals(pillarId))) return;
        channelingPillarUlt = false;
        castingSkill = null;
        castingRemaining = 0;
        activeTelegraphs.clear();
        stunTicks = def.stunTicks();
        session.broadcast("§a[Boss] 蓄力打断！§e" + def.name() + " 陷入 " + (def.stunTicks() / 20) + " 秒虚弱硬直！");
    }

    public void tick(ServerLevel level, HuntDifficulty diff, List<ServerPlayer> living, HuntSession session) {
        if (!isAlive()) return;
        if (vulnerableMarkTicks > 0) vulnerableMarkTicks--;
        skillCooldowns.replaceAll((k, v) -> Math.max(0, v - 1));
        tickTelegraphs();

        if (stunTicks > 0) {
            stunTicks--;
            entity.setDeltaMovement(Vec3.ZERO);
            if (stunTicks % 10 == 0) {
                level.sendParticles(ParticleTypes.CRIT, entity.getX(), entity.getY() + 2.4, entity.getZ(), 5, 0.5, 0.2, 0.5, 0.05);
            }
            return;
        }

        if (charging) {
            entity.setDeltaMovement(chargeDir.x * def.chargeSpeed(), entity.getDeltaMovement().y, chargeDir.z * def.chargeSpeed());
            entity.hurtMarked = true;
            if (entity.horizontalCollision) {
                charging = false;
                stunTicks = def.stunTicks();
                level.playSound(null, entity.blockPosition(), SoundEvents.ANVIL_LAND, SoundSource.HOSTILE, 1.8f, 0.7f);
                session.broadcast("§e[Boss] " + def.name() + " 冲锋撞墙，硬直 " + (def.stunTicks() / 20) + " 秒！");
            } else {
                for (ServerPlayer p : living) {
                    if (p.distanceToSqr(entity) <= 2.4 * 2.4) {
                        p.hurt(level.damageSources().mobAttack(entity), 10f * diff.damageMultiplier);
                        charging = false;
                        break;
                    }
                }
            }
            castingRemaining--;
            if (castingRemaining <= 0) charging = false;
            return;
        }

        if (castingSkill != null) {
            castingRemaining--;
            if (castingRemaining <= 0) {
                executeSkill(level, diff, living, castingSkill, session);
                castingSkill = null;
                channelingPillarUlt = false;
            }
            return;
        }

        if (globalCooldown > 0) {
            globalCooldown--;
            return;
        }
        if (living.isEmpty() || def.skills().isEmpty()) return;

        HuntBossDef.SkillDef skill = pickSkill(diff);
        if (skill == null) return;
        ServerPlayer target = living.get(random.nextInt(living.size()));
        entity.setTarget(target);
        beginSkill(level, target, skill, session);
    }

    /** Twin-boss synchronization hook (ready for Map C twin encounter). */
    public void tickTwinLink(HuntBoss twin, HuntSession session) {
        if (def.twinId().isEmpty() || twin == null) return;
        if (isAlive() && !twin.isAlive()) {
            if (twinDownTicks < 0) twinDownTicks = def.twinReviveTicks();
            twinDownTicks--;
            if (twinDownTicks == 0) {
                twin.reviveHalf();
                session.broadcast("§c[Boss] 双子共鸣！" + twin.def.name() + " 以 50% 生命复活！");
                twinDownTicks = -1;
            }
        } else {
            twinDownTicks = -1;
        }
    }

    private void reviveHalf() {
        hp = maxHp * 0.5f;
        entity.setHealth(hp);
    }

    private HuntBossDef.SkillDef pickSkill(HuntDifficulty diff) {
        List<HuntBossDef.SkillDef> pool = def.skills().stream()
                .filter(s -> !disabledSkills.contains(s.id()))
                .filter(s -> skillCooldowns.getOrDefault(s.id(), 0) <= 0)
                .filter(s -> !s.phase2Only() || phase2)
                .filter(s -> !s.hellOnly() || diff.extraPhase2Moves)
                .toList();
        if (pool.isEmpty()) return null;
        int total = pool.stream().mapToInt(HuntBossDef.SkillDef::weight).sum();
        int r = random.nextInt(Math.max(1, total));
        int acc = 0;
        for (var s : pool) {
            acc += s.weight();
            if (r < acc) return s;
        }
        return pool.get(0);
    }

    private void beginSkill(ServerLevel level, ServerPlayer target, HuntBossDef.SkillDef skill, HuntSession session) {
        castingSkill = skill;
        castingRemaining = skill.telegraphTicks();
        skillCooldowns.put(skill.id(), skill.cooldownTicks());
        globalCooldown = phase2 ? 50 : 75;
        Vec3 pos = entity.position();
        float yaw = (float) Math.toDegrees(Math.atan2(target.getX() - pos.x, target.getZ() - pos.z));
        entity.setYRot(yaw);
        entity.yBodyRot = yaw;
        switch (skill.type()) {
            case CHARGE_WALL -> {
                Vec3 dir = target.position().subtract(pos);
                double len = Math.hypot(dir.x, dir.z);
                chargeDir = len < 0.01 ? new Vec3(0, 0, 1) : new Vec3(dir.x / len, 0, dir.z / len);
                activeTelegraphs.add(HuntTelegraph.rect(telegraphSeq++, pos.x, pos.y + 0.06, pos.z,
                        yaw, skill.width(), skill.length(), skill.telegraphTicks(), skill.lethal(), 0xFF4422));
            }
            case SHOCKWAVE_RING -> activeTelegraphs.add(HuntTelegraph.circle(telegraphSeq++, pos.x, pos.y + 0.06, pos.z,
                    skill.radius(), skill.telegraphTicks(), skill.lethal(), 0xFF8822));
            case CONE_SWEEP -> activeTelegraphs.add(HuntTelegraph.cone(telegraphSeq++, pos.x, pos.y + 0.06, pos.z,
                    yaw, skill.radius(), skill.angleDeg(), skill.telegraphTicks(), skill.lethal(), 0xFF2255));
            case PILLAR_ULTIMATE -> {
                channelingPillarUlt = true;
                castingRemaining = def.channelTicks();
                if (!def.pillarIds().isEmpty()) {
                    activePillarId = def.pillarIds().get(random.nextInt(def.pillarIds().size()));
                    session.destructibles.setPillarVulnerable(activePillarId, true);
                    var pObj = session.destructibles.get(activePillarId);
                    if (pObj != null) {
                        Vec3 pc = Vec3.atCenterOf(pObj.worldPos);
                        activeTelegraphs.add(HuntTelegraph.beam(telegraphSeq++, pos.x, pos.y + 2.0, pos.z,
                                pc.x, pc.y + 1.5, pc.z, def.channelTicks(), 0xEE33FF));
                    }
                }
                session.broadcast("§d§l[Boss] " + def.name() + " 正在蓄力全屏大招！快打爆亮起的能量柱！");
            }
            case SUMMON_MINIONS -> {
                session.broadcast("§e[Boss] " + def.name() + " 召唤了增援尸潮！");
            }
        }
    }

    private void executeSkill(ServerLevel level, HuntDifficulty diff, List<ServerPlayer> living,
                              HuntBossDef.SkillDef skill, HuntSession session) {
        Vec3 pos = entity.position();
        float dmg = skill.damage() * diff.damageMultiplier;
        switch (skill.type()) {
            case CHARGE_WALL -> {
                charging = true;
                castingRemaining = 36;
            }
            case SHOCKWAVE_RING -> {
                double rSq = skill.radius() * skill.radius();
                for (ServerPlayer p : living) {
                    if (p.position().distanceToSqr(pos) <= rSq && p.onGround()) {
                        p.hurt(level.damageSources().mobAttack(entity), dmg);
                    }
                }
                level.sendParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE, pos.x, pos.y + 0.2, pos.z, 25, skill.radius() * 0.4, 0.1, skill.radius() * 0.4, 0.03);
            }
            case CONE_SWEEP -> {
                double rSq = skill.radius() * skill.radius();
                double halfRad = Math.toRadians(skill.angleDeg() * 0.5);
                Vec3 fwd = new Vec3(Math.sin(Math.toRadians(entity.getYRot())), 0, Math.cos(Math.toRadians(entity.getYRot())));
                for (ServerPlayer p : living) {
                    Vec3 diffV = p.position().subtract(pos);
                    if (diffV.lengthSqr() > rSq) continue;
                    Vec3 horiz = new Vec3(diffV.x, 0, diffV.z).normalize();
                    double dot = Math.clamp(horiz.dot(fwd), -1.0, 1.0);
                    if (Math.acos(dot) <= halfRad) {
                        p.hurt(level.damageSources().mobAttack(entity), dmg);
                    }
                }
            }
            case PILLAR_ULTIMATE -> {
                if (!activePillarId.isEmpty()) {
                    session.destructibles.setPillarVulnerable(activePillarId, false);
                }
                for (ServerPlayer p : living) {
                    p.hurt(level.damageSources().magic(), dmg);
                }
                level.playSound(null, entity.blockPosition(), SoundEvents.WITHER_SPAWN, SoundSource.HOSTILE, 2.0f, 0.7f);
                session.broadcast("§4§l[Boss] 能量柱未被击破，" + def.name() + " 释放了毁灭震荡！");
            }
            case SUMMON_MINIONS -> session.horde.enqueue("runner", 4);
        }
    }

    private void tickTelegraphs() {
        var it = activeTelegraphs.iterator();
        while (it.hasNext()) {
            HuntTelegraph t = it.next();
            int next = t.remainingTicks() - 1;
            if (next <= 0) it.remove();
            else {
                int idx = activeTelegraphs.indexOf(t);
                activeTelegraphs.set(idx, new HuntTelegraph(t.id(), t.shape(), t.x(), t.y(), t.z(),
                        t.endX(), t.endY(), t.endZ(), t.yawDeg(), t.radius(), t.width(), t.length(),
                        t.angleDeg(), t.totalTicks(), next, t.lethal(), t.colorRgb()));
            }
        }
    }

    public void kill() {
        bar.removeAllPlayers();
        activeTelegraphs.clear();
        if (entity.isAlive()) entity.discard();
    }
}
