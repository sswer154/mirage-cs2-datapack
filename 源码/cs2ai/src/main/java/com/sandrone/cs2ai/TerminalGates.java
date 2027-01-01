package com.sandrone.cs2ai;

import java.util.function.IntConsumer;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;

/** Timed doors belong to this instance. Never schedule a block write outside the campaign tick. */
final class TerminalGates {
    static final int READY = 15 * 20;
    static final int FUSE = 5 * 20;
    static final int LAYER_TICKS = 24;
    static final int DRAIN_TICKS = 2 * LAYER_TICKS;

    // A run may advance just as its last connected player falls. Apply
    // missed layers in order on return, before making the safe accessible.
    static int drainThrough(int previous, int age, IntConsumer drain) {
        while (previous < DRAIN_TICKS && age >= previous + LAYER_TICKS) {
            previous += LAYER_TICKS;
            drain.accept(previous);
        }
        return previous;
    }

    private final TerminalRun run;
    private final TerminalSite site;
    private boolean released, checkpointOpen;
    private int detonation = -1, depart = -1, holdOpenUntil;

    TerminalGates(TerminalRun run) {
        this.run = run;
        site = run.site;
    }

    boolean preparing() { return !released; }
    boolean boarding() { return depart >= 0; }
    int timeLeft() { return (boarding() ? depart : site.ticks) - run.ticks; }
    boolean armed() { return detonation >= 0; }
    int fuseSeconds() { return Math.max(0, (detonation - run.ticks + 19) / 20); }

    void dispatch() {
        if (!released && run.ticks >= READY) {
            site.dispatch(run.level);
            released = true;
            run.level.playSound(null, site.point("start"), SoundEvents.IRON_DOOR_OPEN, SoundSource.BLOCKS, 1, 1);
            run.broadcast("§a出口已放行 · 搜查军械库门外的俄军遗体");
        }
    }

    static boolean leaf(BlockPos bottom, BlockPos hit) {
        return bottom.equals(hit) || bottom.above().equals(hit);
    }

    static boolean facesLocker(TerminalSite site, String key, Vec3 feet) {
        // A few cases are set into the outer wall. A click on the back from
        // the public corridor must not equip someone outside the locked room.
        var locker = site.point(key);
        var front = site.approach(key).subtract(locker);
        return feet.subtract(locker.getCenter()).dot(Vec3.atLowerCornerOf(front)) >= .5;
    }

    static boolean reader(TerminalSite site, BlockPos hit) {
        return leaf(site.point("reader"), hit) || leaf(site.point("d3"), hit) || leaf(site.point("d3").west(), hit);
    }

    static boolean push(BlockPos hatch, BlockPos hit) {
        return hit.getX() == hatch.getX() && hit.getZ() >= hatch.getZ() - 6 && hit.getZ() <= hatch.getZ() + 2
                && hit.getY() >= hatch.getY() && hit.getY() <= hatch.getY() + 4;
    }

    boolean nearGate(ServerPlayer p) {
        var hatch = site.point("heavy");
        var at = p.position();
        double z = Math.clamp(at.z, hatch.getZ() - 5.5, hatch.getZ() + 2.5);
        return p.level() == run.level && at.distanceToSqr(hatch.getX() + .5, hatch.getY(), z) <= 3.25 * 3.25;
    }

    void plant() {
        if (armed()) return;
        detonation = run.ticks + FUSE;
        run.level.playSound(null, site.point("heavy"), SoundEvents.TNT_PRIMED, SoundSource.BLOCKS, 1, 1);
        run.broadcast("§cSZ-1 已安放 · 5 秒后起爆，退至掩体");
    }

    boolean detonate() {
        if (!armed() || run.ticks < detonation) return false;
        var pos = site.point("heavy");
        site.breach(run.level);
        run.level.playSound(null, pos, SoundEvents.GENERIC_EXPLODE.value(), SoundSource.BLOCKS, 1, 1);
        run.level.sendParticles(net.minecraft.core.particles.ParticleTypes.EXPLOSION, pos.getX() + .5,
                pos.getY() + 1, pos.getZ() + .5, 4, .4, .7, .4, 0);
        detonation = -1;
        return true;
    }

    void admit() {
        if (boarding()) return;
        site.open(run.level, "evac");
        checkpointOpen = true;
        depart = run.ticks + site.boardingTicks;
        run.broadcast("§c检票门已开 · 倒计时结束前全员登船");
        alarm(.72f);
    }

    private void alarm(float pitch) {
        for (var s : run.campaign.roster()) if (s.online())
            s.player.playNotifySound(SoundEvents.NOTE_BLOCK_BIT.value(), SoundSource.BLOCKS, 1, pitch);
    }

    boolean reopen(ServerPlayer p, BlockPos hit) {
        if (!boarding() || checkpointOpen || hit == null || p.level() != run.level
                || p.getEyePosition().distanceToSqr(hit.getCenter()) > 4.5 * 4.5
                || !(leaf(site.point("evac"), hit) || leaf(site.point("evac_exit"), hit))) return false;
        site.reopenCheckpoint(run.level);
        holdOpenUntil = run.ticks + 100;
        checkpointOpen = true;
        return true;
    }

    void checkpoint() {
        if (!boarding()) return;
        int age = site.boardingTicks - timeLeft();
        if (age == 6 || age == 18) alarm(1.36f);
        if (age == 12) alarm(.72f);
        if (!checkpointOpen || run.ticks < holdOpenUntil) return;
        // Wait for the last survivor (including any disconnected seat).
        // Either leaf can be reopened on the way back, without another timer.
        for (var s : run.campaign.roster()) {
            if (s.fallen) continue;
            if (!s.standing() || !pastCheckpoint(site.local(s.player.position()))) return;
        }
        checkpointOpen = false;
        site.closeCheckpoint(run.level);
    }

    static boolean pastCheckpoint(Vec3 local) { return local.z >= 554; }
}
