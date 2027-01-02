package com.sandrone.cs2pve.hunt;

import com.sandrone.cs2pve.hunt.client.HuntBossClientState;
import com.sandrone.cs2pve.hunt.client.HuntBossModel;
import io.netty.buffer.Unpooled;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import javax.imageio.ImageIO;
import net.minecraft.world.phys.Vec3;

/** Headless checks. No world, renderer, game client, network connection or save is created. */
public final class HuntBossRegression {
    public static void main(String[] args) throws Exception {
        hitParts();
        twinCountdown();
        objectives();
        boundedAttacks();
        snapshots();
        geometry();
        System.out.println("HuntBossRegression PASS (parts, objectives, warnings, late tracking, rigs, atlases)");
    }

    private static void twinCountdown() {
        var link = new HuntBoss.TwinLink<Object>();
        Object first = new Object(), second = new Object();
        for (int i = 1; i <= 400; i++) check(link.ready(first, 400) == (i == 400), "twin countdown");
        for (int i = 0; i < 800; i++) check(!link.ready(first, 400), "no replay on failed revival");
        check(!link.ready(second, 2) && link.ready(second, 2), "replacement can fall immediately");
        check(!link.ready(first, 2) && !link.ready(null, 2), "cancel on wipe");
        check(!link.ready(first, 2) && link.ready(first, 2), "fresh countdown");
    }

    private static void hitParts() {
        var rig = new HuntBossPart.Rig(List.of(
                new HuntBossDef.PartDef("front_shield", "盾", -0.8f, 0.2f, 0.45f, 0.8f, 2, 1, true, 0.15f, 0, ""),
                new HuntBossDef.PartDef("torso", "身", -0.6f, 0.2f, -0.45f, 0.6f, 2, 0.45f, true, 1, 0, ""),
                new HuntBossDef.PartDef("back_core", "核", -0.45f, 0.9f, -1, 0.45f, 1.9f, -0.45f, true, 2, 100, "charge")
        ), 1);
        Vec3 feet = new Vec3(1710.5, 27, -3388.5);
        for (float yaw : new float[]{0, 45, -90, 125, 180}) {
            Vec3 axis = new Vec3(HuntTelegraph.forwardX(yaw), 0, HuntTelegraph.forwardZ(yaw));
            Vec3 origin = feet.add(0, 1.2, 0);
            Vec3 a = origin.add(axis.scale(20)), b = origin.subtract(axis.scale(20));
            var shield = rig.trace(feet, yaw, a, b);
            var core = rig.trace(feet, yaw, b, a);
            check(shield != null && shield.part().def.id().equals("front_shield"), "shield first in front at yaw " + yaw);
            check(core != null && core.part().def.id().equals("back_core"), "rear core at yaw " + yaw);
            near(shield.point().distanceTo(origin), 1, "first surface, not projectile location");
            check(rig.trace(feet, yaw, a.add(0, 3, 0), b.add(0, 3, 0)) == null, "overhead miss");
        }
        near(rig.parts().get(1).worldBox(feet, 90).getXsize(), 0.9, "rotate centered non-square part");
        check(!rig.applyHit(null, "", feet, 0, feet.add(20, 1, 1), 20, false).accepted(), "no nearest weak point on miss");
        check(rig.trace(feet, 45, feet.add(-1.22, 0.5, -0.1), feet.add(-1.22, 0.5, 0)) == null,
                "empty corner of the rotated shield AABB");
        var core = rig.parts().get(2);
        Object round = new Object();
        var hit = rig.applyContact(round, "ordinary", core, 50, false);
        check(hit.partBroken() && hit.disabledSkill().equals("charge"), "core permanently disables charge");
        near(rig.applyContact(round, "ap", core, 12, true).appliedDamage(), 24, "both channels keep first multiplier");
        check(!rig.applyContact(round, "ap", core, 12, true).accepted(), "repeat AP suppressed");
        check(!rig.applyContact(round, "third", rig.parts().get(0), 12, true).accepted(), "no multipart double hit");
        near(rig.applyContact(new Object(), "ordinary", core, 20, false).appliedDamage(), 20, "no permanent double damage");
        rig.reset();
        check(!core.isBroken() && core.breakRatio() == 1, "fresh core on retry");
        var cannon = new HuntBossPart.Rig(List.of(
                new HuntBossDef.PartDef("right_arm", "炮", 0.55f, 0.9f, -0.4f, 1.25f, 1.9f, 0.6f,
                        true, 1.2f, 120, "archon_sweep")), 1);
        var arm = cannon.trace(feet, 0, feet.add(1, 1.2, 4), feet.add(1, 1.2, -4));
        check(arm != null && cannon.applyContact(null, "ordinary", arm.part(), 100, false).partBroken(), "cannon severed");
        check(cannon.trace(feet, 0, feet.add(1, 1.2, 4), feet.add(1, 1.2, -4)) == null, "severed cannon leaves a gap");
    }

    private static void objectives() {
        var a = new HuntMapDef.Vec3i(10, 21, -2);
        var b = new HuntMapDef.Vec3i(10, 23, 2);
        var entry = new HuntMapDef.Vec3i(0, 21, 0);
        var panel = HuntDestructible.Panel.at(b, a, new HuntMapDef.Vec3i(9, 21, 0), entry);
        check(panel.width() == 5 && panel.height() == 3 && panel.x() < 10 && panel.yaw() == 90,
                "all 5x3 blocks on front face targetable");
        var opposite = HuntDestructible.Panel.at(a, b, new HuntMapDef.Vec3i(11, 21, 0), entry);
        check(opposite.x() > 11 && opposite.yaw() == -90, "marker selects opposite face");
        var cross = HuntDestructible.Panel.at(a, new HuntMapDef.Vec3i(14, 23, -2), a, entry);
        check(cross.z() > -1 && cross.width() == 5 && cross.yaw() == 0, "legacy marker inside wall uses entry side");
        var state = new HuntDestructible.DamageState("north", HuntDestructible.Kind.BOSS_PILLAR, 100, false);
        var gun = HuntConfig.WeaponCategory.RIFLE;
        Object shot = new Object();
        check(!state.applyDamage(shot, "normal", 500, gun, false).accepted(), "inactive column");
        state.setVulnerable(true);
        state.applyDamage(shot, "normal", 40, gun, false);
        state.applyDamage(shot, "normal", 40, gun, false);
        state.applyDamage(shot, "ap", 20, gun, false);
        near(state.hp(), 40, "two distinct channels only");
        var kill = state.applyDamage(null, null, 200, gun, true);
        near(kill.appliedDamage(), 40, "no overkill farming");
        state.setVulnerable(true);
        check(kill.destroyed() && !state.isVulnerable() && !state.applyDamage(null, null, 20, gun, true).accepted(),
                "destroy once, cannot reopen");
        var ids = List.of("north", "south", "north");
        check(HuntBossCombat.pillars(ids, "south"::equals).equals(List.of("south")), "never choose a broken column");
        check(HuntBossCombat.pillars(ids, id -> false).isEmpty(), "no candidates after second interrupt");
        state.reset(false);
        near(state.hp(), 100, "fresh column on retry");
    }

    private static void boundedAttacks() {
        double length = HuntBossCombat.sweep(14, d -> d < 8.3 || d > 8.95);
        near(length, 8.3, "first wall clips the warning");
        near(HuntBossCombat.sweep(14, d -> true), 14, "open lane capped to warning");
        double distance = 0;
        int ticks = 0;
        while (distance < 14) {
            distance += HuntBossCombat.sweep(Math.min(0.9, 14 - distance), d -> true);
            ticks++;
        }
        check(ticks == 16, "14 block dash at 0.9 per tick");
        for (float yaw : new float[]{0, 45, 90, -90, 180}) {
            double x = HuntTelegraph.forwardX(yaw), z = HuntTelegraph.forwardZ(yaw);
            var lane = HuntTelegraph.rect(1, 0, 0, 0, HuntTelegraph.yawTo(x, z), 3, 14, 35, true, 0);
            check(HuntBossCombat.crossed(lane, x * 8.6, z * 8.6, 8.1, 9.0), "swept contact at " + yaw);
            check(!HuntBossCombat.crossed(lane, x * 8, z * 8, 8.1, 9.0), "no hit behind charge");
            check(!lane.covers(x * 14.01, z * 14.01) && !lane.covers(x + 1.51 * z, z - 1.51 * x), "dash limits");
            var cone = HuntTelegraph.cone(2, 0, 0, 0, yaw, 8, 110, 30, true, 0);
            check(cone.covers(x * 8, z * 8) && !cone.covers(-x, -z) && !cone.covers(z, -x), "cone yaw and angle");
            near(cone.withTimeLeft(15).progress(), 0.5, "wind-up progress");
        }
        var ult = new HuntBossDef.SkillDef("ult", "共振", HuntBossDef.SkillType.PILLAR_ULTIMATE, 40, 260,
                24, 0, 0, 0, 20, true, false, false, 2);
        check(!HuntBossCombat.canReach(ult, 1, false) && HuntBossCombat.canReach(ult, 24, true),
                "ultimate requires a real interrupt target");
        check(!HuntTelegraph.circle(3, 0, 0, 0, 24, 160, true, 0).covers(24.01, 0), "no global damage");
    }

    private static void snapshots() {
        var pose = new HuntBossPose(HuntBossPose.Kind.ARCHON, HuntBossPose.Motion.CHANNEL,
                416800, 160, HuntBossPose.ARM_BROKEN | HuntBossPose.ENRAGED, -90, 2.6f, 2.85f);
        var update = new HuntBossWire.PosePayload(71, UUID.randomUUID(), pose);
        var bytes = Unpooled.buffer();
        try {
            HuntBossWire.PosePayload.CODEC.encode(bytes, update);
            check(HuntBossWire.PosePayload.CODEC.decode(bytes).equals(update) && !bytes.isReadable(), "round-trip pose");
        } finally {
            bytes.release();
        }
        near(pose.progress(416880, 0), 0.5, "join mid-channel");
        HuntBossClientState.put(update);
        UUID other = UUID.randomUUID();
        check(HuntBossClientState.get(71, other) == null, "id reuse cannot skin a different husk");
        HuntBossClientState.remove(71, other);
        check(pose.equals(HuntBossClientState.get(71, update.uuid())), "late removal does not erase a new occupant");
        HuntBossClientState.remove(71, update.uuid());
        check(HuntBossClientState.get(71, update.uuid()) == null, "stop tracking cleans pose");
    }

    private static void geometry() throws Exception {
        for (String atlas : List.of("shield_butcher", "crimson_archon", "hunt_objectives")) {
            try (var stream = HuntBossRegression.class.getResourceAsStream("/assets/cs2coopmodels/textures/hunt/" + atlas + ".png")) {
                check(stream != null, "missing atlas " + atlas);
                var image = ImageIO.read(stream);
                check(image.getWidth() == 128 && image.getHeight() == 64, "material grid " + atlas);
            }
        }
        for (var kind : HuntBossPose.Kind.values()) {
            Set<Long> states = new HashSet<>();
            for (var motion : HuntBossPose.Motion.values()) {
                for (int flags : new int[]{0, 15}) {
                    var pose = new HuntBossPose(kind, motion, 0, 30, flags, 0, kind.width, kind.height);
                    GeometryProbe probe = new GeometryProbe();
                    HuntBossModel.draw(probe, pose, 0.7f, 11, 1, 0.5f);
                    check(probe.depth == 0 && probe.boxes >= 10, "balanced, nonempty mesh for " + kind);
                    states.add(probe.fingerprint);
                }
            }
            if (kind.isBoss()) check(states.size() >= 7, "distinct attack and damage states for " + kind);
        }
    }

    private static final class GeometryProbe implements HuntBossModel.Sink {
        private int depth, boxes;
        private long fingerprint;

        @Override public void push(double x, double y, double z, double pitch, double yaw, double roll) {
            depth++;
            check(Double.isFinite(x + y + z + pitch + yaw + roll), "finite transforms");
            fingerprint = 31 * fingerprint + Double.doubleToLongBits(x + y + z + pitch + yaw + roll);
        }

        @Override public void pop() { check(--depth >= 0, "stack underflow"); }

        @Override public void box(double x, double y, double z, double w, double h, double d, int tile) {
            boxes++;
            check(tile >= 0 && tile < 32 && Double.isFinite(x + y + z + w + h + d)
                    && w > 0 && h > 0 && d > 0, "valid cuboid");
            fingerprint = 31 * fingerprint + tile;
        }
    }

    private static void near(double actual, double expected, String reason) {
        check(Math.abs(actual - expected) < 0.0005, reason + " expected " + expected + ", got " + actual);
    }

    private static void check(boolean valid, String reason) {
        if (!valid) throw new AssertionError(reason);
    }

    private HuntBossRegression() {}
}
