package com.sandrone.cs2grenade;

import static com.sandrone.cs2grenade.SmokeVolumePayload.*;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Display;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;

/** Immutable ignition geometry with tick-anchored, bounded edits. No display cards or per-tick animation packets. */
final class SmokeZone {
    final ServerLevel level;
    final Vec3 pos;
    final int startTick, lifeTicks, volumeId, spread, fade, tunnels;
    final float maxRadius, bulletRadius;
    final int bulletHold, bulletRecovery;
    final ResourceLocation type;
    final Display.ItemDisplay display;
    final SmokeVoxelVolume grid;
    final boolean raid, teargas, terminal;
    final List<Hole> holes = new ArrayList<>();
    private final List<Hole> recentShots = new ArrayList<>();
    private final List<Hole> pending = new ArrayList<>();
    private final Set<UUID> viewers = new HashSet<>();
    private int lastSync = Integer.MIN_VALUE;
    boolean fadedOut;

    SmokeZone(ServerLevel level, Vec3 pos, int now, GrenadeType grenade, int id, Display.ItemDisplay display,
              boolean raid, boolean icebreaker, boolean terminal) {
        this.terminal = terminal;
        this.level = level;
        this.pos = pos;
        this.raid = raid;
        this.startTick = now;
        this.volumeId = id;
        this.display = display;
        type = grenade.id();
        teargas = raid && "teargas".equals(grenade.effect());
        lifeTicks = RaidGrenadeRules.cloudTicks(icebreaker, grenade.effect(), grenade.cloudSeconds());
        maxRadius = Double.isFinite(grenade.cloudRadius()) ? (float)Math.clamp(grenade.cloudRadius(), .5, 6) : 6;
        spread = Cs2Grenade.SPREAD.get();
        fade = Math.min(lifeTicks - 1, Cs2Grenade.FADE.get());
        tunnels = Cs2Grenade.TUNNELS.get();
        bulletRadius = Cs2Grenade.HOLE_RADIUS.get().floatValue();
        bulletHold = Cs2Grenade.HOLE_HOLD.get();
        bulletRecovery = Cs2Grenade.HOLE_RECOVERY.get();
        grid = SmokeVoxelVolume.create(level, pos, maxRadius, Cs2Grenade.VOXELS.get());
    }

    int frontAt(int now) { return front(now - startTick, spread, grid.maxStep); }
    boolean opaque(int now) { return now >= startTick && now - startTick < lifeTicks - fade; }

    double coverRadius(int now) {
        double t = 1 - Math.clamp((now - startTick) / (double)spread, 0, 1);
        return maxRadius * (1 - .55 * t * t);
    }

    boolean covers(Vec3 point, int now) {
        if (now < startTick || now - startTick >= lifeTicks || !grid.contains(point, frontAt(now))) return false;
        for (Hole hole : holes) if (hole.clears(point.x, point.y, point.z, now - startTick)) return false;
        return true;
    }

    void blast(Vec3 center, double radius, int now) {
        if (now - startTick >= lifeTicks || !(radius > 0)) return;
        radius = Math.min(64, radius);
        if (pos.distanceToSqr(center) > (radius + maxRadius + 1) * (radius + maxRadius + 1)) return;
        add(new Hole(false, center, center, (float)radius, now - startTick, 20, 70));
    }

    void bullet(SmokeRay ray, int now) {
        if (tunnels == 0 || !opaque(now) || !ray.intersects(grid, frontAt(now))) return;
        var a = ray.entryPoint();
        var b = ray.exitPoint();
        var next = new Hole(true, a, b, bulletRadius, now - startTick, bulletHold, bulletRecovery);
        if (acceptShot(recentShots, next, tunnels)) add(next);
    }

    // Reserve a shot slot through recovery plus six ticks of solid smoke. Reversing direction or
    // nudging the aim must not reopen the same sightline. Blasts never use these slots.
    static boolean acceptShot(List<Hole> recent, Hole next, int limit) {
        recent.removeIf(h -> h.expired(next.born() - 6));
        if (recent.size() >= limit) return false;
        for (var h : recent) {
            if (nearLane(h, next) || nearLane(next, h)) return false;
        }
        recent.add(next);
        return true;
    }

    private static boolean nearLane(Hole a, Hole b) {
        var mid = a.a().lerp(a.b(), .5);
        if (b.distanceSqr(mid.x, mid.y, mid.z) > .36 * .36) return false;
        var u = a.b().subtract(a.a());
        var v = b.b().subtract(b.a());
        var dot = u.dot(v);
        return dot * dot >= .96 * u.lengthSqr() * v.lengthSqr();
    }

    private void add(Hole next) {
        Hole removed = append(holes, next, tunnels);
        if (removed != null) pending.remove(removed);
        pending.add(next);
    }

    private SmokeVolumePayload packet(Action action, int age, List<Hole> changes) {
        return new SmokeVolumePayload(action, volumeId, level.dimension().location(), age, grid.anchor, lifeTicks,
                maxRadius, spread, fade, tunnels, grid.cells, grid.masks, List.copyOf(changes));
    }

    void forget(ServerPlayer player) { viewers.remove(player.getUUID()); }

    void remove() {
        var packet = SmokeVolumePayload.remove(volumeId, level.dimension().location());
        for (ServerPlayer player : level.players()) {
            if (viewers.contains(player.getUUID()) && GrenadeSoundPayload.supports(player, TYPE.id()))
                PacketDistributor.sendToPlayer(player, packet);
        }
        viewers.clear();
    }

    void sync(int now) {
        int age = now - startTick;
        if (age < 0 || age >= lifeTicks || now == lastSync) return;
        if (!holes.isEmpty()) holes.removeIf(h -> h.expired(age));
        if (age % 5 != 0 && pending.isEmpty()) return;
        lastSync = now;
        SmokeVolumePayload spawn = null, delta = null;
        int range = Math.max(160, level.getServer().getPlayerList().getViewDistance() * 16 + 16);
        for (var player : level.players()) {
            if (player.connection == null) continue;
            UUID id = player.getUUID();
            double distance = player.getCamera().distanceToSqr(pos);
            if (distance > range * range) {
                if (viewers.remove(id) && GrenadeSoundPayload.supports(player, TYPE.id()))
                    PacketDistributor.sendToPlayer(player, SmokeVolumePayload.remove(volumeId, level.dimension().location()));
                continue;
            }
            if (!GrenadeSoundPayload.supports(player, TYPE.id())) {
                if (distance < 64 * 64 && age % 5 == 0) fallback(player, age);
                continue;
            }
            if (viewers.add(id)) {
                if (spawn == null) spawn = packet(Action.SPAWN, age, holes);
                PacketDistributor.sendToPlayer(player, spawn);
            } else if (!pending.isEmpty()) {
                if (delta == null) delta = packet(Action.HOLE, age, pending);
                PacketDistributor.sendToPlayer(player, delta);
            }
        }
        pending.clear();
    }

    private void fallback(ServerPlayer player, int age) {
        if (lifeTicks - age <= 25) return;
        int available = grid.cells.length;
        int front = frontAt(startTick + age);
        while (available > 1 && (grid.cells[available - 1] >> 11) > front) available--;
        int i = grid.cells[(age / 5 * 31) % available] & 2047;
        var p = Vec3.atCenterOf(grid.anchor.offset(x(i), y(i), z(i)));
        if (covers(p, startTick + age))
            level.sendParticles(player, ParticleTypes.CAMPFIRE_COSY_SMOKE, true, p.x, p.y, p.z,
                    5, .55, .35, .55, .01);
    }
}
