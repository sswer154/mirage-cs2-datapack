package com.sandrone.cs2grenade;

import java.util.List;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Marker;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.ScoreHolder;
import net.minecraft.world.scores.Scoreboard;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

/** One synchronous match event. The client wave never drives damage or the round clock. */
final class C4Wave {
    private static final ResourceKey<DamageType> DAMAGE = ResourceKey.create(Registries.DAMAGE_TYPE,
            ResourceLocation.fromNamespaceAndPath("cs2", "c4"));
    private static final ResourceLocation MAP = ResourceLocation.fromNamespaceAndPath("cs2", "map");

    static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("cs2wave").requires(s -> s.hasPermission(2))
                .then(Commands.literal("detonate").executes(ctx -> detonate(ctx.getSource()))));
    }

    private static int score(Scoreboard board, ScoreHolder holder, String name) {
        var obj = board.getObjective(name);
        var info = obj == null ? null : board.getPlayerScoreInfo(holder, obj);
        return info == null ? 0 : info.value();
    }

    private static boolean participant(ServerPlayer p) {
        var board = p.getScoreboard();
        int side = score(board, p, "cs2_team");
        return p.isAlive() && !p.isSpectator() && (side == 1 || side == 2)
                && (p.getTeam() == null || !"cs2_cast".equals(p.getTeam().getName()))
                && score(board, p, "cs2_inmatch") == 1 && score(board, p, "cs2_alive") == 1;
    }

    private static int site(ServerPlayer p) {
        int configured = C4Plant.configuredSite(p);
        if (configured != 0) return configured;
        // Same 7-block fallback as plant_check. In overlapping spheres pick the closer marker.
        int site = 0;
        double closest = 49;
        for (var marker : p.serverLevel().getEntitiesOfClass(Marker.class, p.getBoundingBox().inflate(7))) {
            int id = marker.getTags().contains("cs2_site_a") ? 1 : marker.getTags().contains("cs2_site_b") ? 2 : 0;
            if (id != 0 && p.distanceToSqr(marker) <= closest) {
                closest = p.distanceToSqr(marker);
                site = id;
            }
        }
        return site;
    }

    static double cover(ServerLevel level, Vec3 origin, ServerPlayer viewer, String map, int planted, WaveRules rules) {
        String dimension = level.dimension().location().toString();
        for (var pair : rules.isolations()) {
            if (pair.separates(map, dimension, origin, viewer.position())) return 0;
        }
        if ((planted == 1 || planted == 2) && rules.separateSites().contains(map)) {
            int other = site(viewer);
            if (other > 0 && other != planted) return 0;
        }
        var hit = level.clip(new ClipContext(origin.add(0, .45, 0), viewer.getEyePosition(),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, viewer));
        if (hit.getType() == HitResult.Type.MISS) return 1;
        return hit.getDirection().getAxis().isVertical() && Math.abs(viewer.getY() - origin.y) >= 1
                ? rules.floor() : rules.wall();
    }

    private static int detonate(CommandSourceStack source) {
        if (!(source.getEntity() instanceof Marker bomb) || !bomb.getTags().contains("cs2_bomb")
                || !bomb.isAlive() || !(bomb.level() instanceof ServerLevel level)) return 0;
        var board = level.getScoreboard();
        int phase = score(board, ScoreHolder.forNameOnly("#state"), "cs2_state");
        if (phase < 4 || phase > 6 || !C4Objective.isPlanted(board) || !bomb.addTag("cs2_wave_sent")) return 0;
        WaveRules rules = WaveRules.current();
        Vec3 origin = bomb.position();
        int planted = score(board, ScoreHolder.forNameOnly("#site"), "cs2_site");
        String map = level.getServer().getCommandStorage().get(MAP).getString("active");
        var damage = new DamageSource(level.registryAccess().registryOrThrow(Registries.DAMAGE_TYPE)
                .getHolderOrThrow(DAMAGE), origin);
        for (ServerPlayer p : List.copyOf(level.players())) {
            boolean playing = participant(p);
            if (!playing && !Cs2Grenade.isMatchAudioListener(p)) continue;
            var viewer = !playing && p.getCamera() instanceof ServerPlayer followed ? followed : p;
            if (viewer.level() != level) continue;
            double distance = viewer.position().distanceTo(origin);
            if (distance > Math.max(60, rules.visualRange())) continue;
            double cover = cover(level, origin, viewer, map, planted, rules);
            if (cover <= 0) continue;
            if (distance < rules.visualRange()) {
                float strength = (float)(cover * (1 - distance / rules.visualRange()));
                var wave = new C4WavePayload(origin, rules.visualRange(), strength, playing ? (float)rules.shake() : 0,
                        (float)rules.distortion(), playing ? (float)rules.ring() : 0);
                if (!wave.send(p)) {
                    level.sendParticles(p, ParticleTypes.EXPLOSION, true, origin.x, origin.y + .5, origin.z,
                            6, 1, .5, 1, .1);
                }
            }
            if (playing) {
                int armor = score(board, p, "cs2_armor");
                boolean vest = armor == 1 || armor == 2 || p.getItemBySlot(EquipmentSlot.CHEST).is(Items.NETHERITE_CHESTPLATE);
                float amount = (float)rules.hp(distance, vest, cover);
                if (amount > 0) p.hurt(damage, amount);
            }
        }
        return 1;
    }
}
