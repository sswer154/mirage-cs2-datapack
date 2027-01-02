package com.sandrone.scorchwing;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.UUID;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

/** Server-only roof hazards. No blocks, persistent entities or delayed tasks. */
final class PortHazards {
    private static final double BLAST = 5, FIRE = 3, MISSILE = 4;
    private static final int BURN_TICKS = 120, FLIGHT_TICKS = 50;
    private static final double ESCAPE_LANE = Arena.RADIUS - 1.5;

    // Values must never retain the level, a Signals instance, or an entity.
    // Explicit clear handles resets. An unloaded server can also be collected.
    private static final Map<ServerLevel,Deck> LIVE = Collections.synchronizedMap(new WeakHashMap<>());
    private record Zone(Vec3 at, long until) {}
    private static final class Deck {
        final List<Zone> fires = new ArrayList<>(2);
        final List<Zone> missiles = new ArrayList<>();
        final Map<UUID,Long> lastBurn = new HashMap<>();
    }

    static void clear(ServerLevel level) {
        LIVE.remove(level);
    }

    static int count(ServerLevel level) {
        Deck deck = LIVE.get(level);
        return deck == null ? 0 : deck.fires.size() + deck.missiles.size();
    }

    private static boolean valid(ServerLevel level, Vec3 p) {
        return PortField.inside(level,p) && PortField.ready(level);
    }

    private static boolean exposed(ServerLevel level, Vec3 from, Vec3 to) {
        return level.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER,
            ClipContext.Fluid.NONE, CollisionContext.empty())).getType() == HitResult.Type.MISS;
    }

    /** Zero behind solid cover or beyond the advertised radius. */
    private static float impact(ServerLevel level, Vec3 at, Vec3 feet, double radius, float peak) {
        double distance = at.distanceTo(feet);
        if (distance >= radius || !exposed(level, at.add(0,.6,0), feet.add(0,.85,0))) return 0;
        return (float)(peak * (1 - distance / radius));
    }

    private static List<PortMob> enemies(ServerLevel level,Vec3 center) {
        return level.getEntitiesOfClass(PortMob.class, new net.minecraft.world.phys.AABB(center,center).inflate(6),
            mob -> !mob.preview() && !mob.isRemoved() && PortField.inside(level,mob.position()));
    }

    static void blast(ServerLevel level, Vec3 at) {
        if (!valid(level, at)) return;
        Vec3 center = PortField.floor(level,at);
        Signals fx = new Signals(level);
        fx.ring(center.add(0,.14,0), BLAST, Signals.FIRE, 32, 0, false);
        fx.burst(center);
        for (ServerPlayer player : PortMob.targets(level)) {
            float amount = impact(level, center, player.position(), BLAST, 12);
            if (amount > 0) player.hurt(level.damageSources().generic(), amount);
        }
        // Include armed bodies. PortMob owns the fuse and chain-reaction minimum.
        for(var soldier:level.getEntitiesOfClass(WaveSoldier.class,new net.minecraft.world.phys.AABB(center,center).inflate(6))){
            float amount=impact(level,center,soldier.position(),BLAST,24);
            if(amount>0)soldier.hazardHit(amount,true);
        }
        for (PortMob mob : enemies(level,center)) {
            float amount = impact(level, center, mob.position(), BLAST, 24);
            if (amount > 0) mob.hazardHit(amount, true);
        }
    }

    static void ignite(ServerLevel level, Vec3 at) {
        if (!valid(level, at)) return;
        Deck deck = LIVE.computeIfAbsent(level, ignored -> new Deck());
        long now = level.getGameTime();
        // Replace the oldest patch when a third canister ruptures.
        if (deck.fires.size() == 2) deck.fires.removeFirst();
        Vec3 center = PortField.floor(level,at);
        deck.fires.add(new Zone(center, now + BURN_TICKS));
        new Signals(level).sound(center, SoundEvents.FIRECHARGE_USE, .75F);
    }

    static void missile(ServerLevel level, Vec3 at) {
        if (!valid(level, at)) return;
        Vec3 mark = PortField.floor(level,at);
        Deck deck = LIVE.computeIfAbsent(level, ignored -> new Deck());
        deck.missiles.add(new Zone(mark, level.getGameTime() + FLIGHT_TICKS));
        new Signals(level).sound(mark, SoundEvents.FIREWORK_ROCKET_LAUNCH, 1.25F);
    }

    static boolean danger(ServerLevel level, Vec3 p) {
        Deck deck = LIVE.get(level);
        if (deck == null || !PortField.inside(level,p)) return false;
        for (Zone missile : deck.missiles) {
            if (missile.at.distanceToSqr(p) <= MISSILE*MISSILE) return true;
        }
        return burning(level, deck, p);
    }

    private static boolean burning(ServerLevel level, Deck deck, Vec3 p) {
        for(Zone fire:deck.fires)if(burning(level,fire,p))return true;
        return false;
    }

    private static boolean burning(ServerLevel level, Zone fire, Vec3 p) {
        // Keep a continuous route around the rim even if both fires flank a pillar.
        if (Math.abs(p.y-fire.at.y)>1.3 || !fireLane(level,p)) return false;
        return p.subtract(fire.at).horizontalDistanceSqr() <= FIRE*FIRE
            && exposed(level, fire.at.add(0,.2,0), PortField.floor(level,p).add(0,.2,0));
    }

    private static boolean fireLane(ServerLevel level, Vec3 at){
        var arena=Arena.of(level);
        return at.y<arena.Y-11 || arena.distance(at)<=ESCAPE_LANE;
    }

    private static void drawFire(ServerLevel level, Zone fire, long now) {
        int mask = 0;
        for (int i = 0; i < 20; i++) {
            double angle = i * Math.PI / 10 + now * .025;
            Vec3 at = fire.at.add(FIRE * Math.cos(angle), .15, FIRE * Math.sin(angle));
            if (!fireLane(level,at) || !exposed(level, fire.at.add(0,.2,0), at)) continue;
            mask |= 1 << i;
            if (i % 4 == 0) {
                Vec3 ember = fire.at.lerp(at, .2 + level.random.nextDouble() * .75);
                if (fireLane(level,ember))
                    Signals.particles(level,ParticleTypes.FLAME, ember.x, ember.y+.12, ember.z, 3,.12,.06,.12,.02);
            }
        }
        Signals.frame(level).fireEdge(fire.at.add(0,.15,0),FIRE,Signals.FIRE,now*.025,mask);
    }

    private static void warn(ServerLevel level, Signals fx, Vec3 at, long left) {
        Vec3 ring = at.add(0,.14,0);
        if (left % 4 == 0 || left == FLIGHT_TICKS) {
            fx.ring(ring, MISSILE, Signals.RED, 28, 0, false);
            fx.ring(ring, MISSILE * left / FLIGHT_TICKS, Signals.WHITE, 16, left*.08, true);
        }
        if (left % 10 == 0) {
            String seconds = (left / 20) + (left % 20 == 0 ? ".0" : ".5");
            Component message = Component.literal("§c小型导弹 §f" + seconds + " 秒  §e离开红圈");
            for (ServerPlayer player : PortMob.targets(level)) {
                if (at.distanceToSqr(player.position()) <= 100) player.displayClientMessage(message, true);
            }
        }
        if (left <= 20 && left % 2 == 0) {
            double y = at.y + left * .8;
            Signals.particles(level,ParticleTypes.FLAME, at.x,y,at.z,6,.10,.20,.10,.025);
            Signals.particles(level,ParticleTypes.SMOKE, at.x,y+.65,at.z,4,.13,.35,.13,.015);
        }
    }

    static void tick(ServerLevel level) {
        Deck deck = LIVE.get(level);
        if (deck == null) return;
        var arena=Arena.of(level);
        if ((Rainport.current(level)==null && level.getChunkSource().getChunkNow(arena.X>>4,arena.Z>>4)==null)
                || !PortField.ready(level)) {
            clear(level);
            return;
        }
        long now = level.getGameTime();
        Signals fx = new Signals(level);
        List<Vec3> hits = new ArrayList<>();
        for (Zone missile : deck.missiles) {
            long left = missile.until - now;
            if (left > 0) warn(level, fx, missile.at, left);
            else {
                hits.add(missile.at);
                fx.burst(missile.at);
            }
        }
        deck.missiles.removeIf(missile -> missile.until <= now);
        if (!hits.isEmpty()) {
            for (ServerPlayer player : PortMob.targets(level)) {
                float amount = 0;
                for (Vec3 hit : hits) {
                    amount = Math.max(amount, impact(level, hit, player.position(), MISSILE, 10));
                }
                if (amount > 0) player.hurt(level.damageSources().generic(), amount);
            }
        }
        // A patch damages on ignition, then at ages 20, 40, 60, 80 and 100.
        // The shared victim ledger also covers staggered overlapping patches.
        deck.fires.removeIf(fire -> fire.until <= now);
        deck.lastBurn.values().removeIf(t -> now-t>=20);
        if (!deck.fires.isEmpty()) {
            if (now % 5 == 0) {
                for (Zone fire : deck.fires) drawFire(level, fire, now);
            }
            for (Zone source : deck.fires) {
                if ((source.until-now)%20 != 0) continue;
                for (ServerPlayer player : PortMob.targets(level)) {
                    if (pulse(level,deck,source,player,now)) player.hurt(level.damageSources().inFire(), 2);
                }
                for (PortMob mob : enemies(level,source.at)) {
                    if (pulse(level,deck,source,mob,now)) mob.hazardHit(2, false);
                }
                for(var soldier:level.getEntitiesOfClass(WaveSoldier.class,new net.minecraft.world.phys.AABB(source.at,source.at).inflate(4)))
                    if(pulse(level,deck,source,soldier,now))soldier.hazardHit(2,false);
            }
        }
        if (deck.missiles.isEmpty() && deck.fires.isEmpty()) LIVE.remove(level, deck);
    }

    private static boolean pulse(ServerLevel level, Deck deck, Zone fire, net.minecraft.world.entity.Entity e, long now) {
        if(deck.lastBurn.containsKey(e.getUUID()) || !burning(level,fire,e.position()))return false;
        deck.lastBurn.put(e.getUUID(),now);
        return true;
    }

    private PortHazards() {}
}
