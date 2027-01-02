package com.sandrone.cs2ai;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;

/** Mutable state of one port instance. Only this roster ever receives weather or boundary enforcement. */
final class TerminalRun {
    final UUID id = UUID.randomUUID();
    final TerminalCampaign campaign;
    final ServerLevel level;
    final TerminalSite site;
    final TerminalMission mission;
    final TerminalEncounters encounters;
    private final Map<UUID, Vec3> safe = new HashMap<>();
    private final Map<UUID, Integer> beyond = new HashMap<>(), watched = new HashMap<>();
    private final Map<UUID, Repair> repairs = new HashMap<>();
    private final List<Entity> projectiles = new ArrayList<>();
    private Vec3 shell;
    private int strike;
    int ticks;

    private record Repair(ItemStack kit, Vec3 at, int finish) {}

    TerminalRun(TerminalCampaign campaign, TerminalSite site) {
        this.campaign = campaign;
        this.level = campaign.level;
        this.site = site;
        mission = new TerminalMission(this);
        encounters = new TerminalEncounters(this);
    }

    void begin() {
        com.sandrone.cs2grenade.GrenadeManager.terminalListener(encounters.zones::nearMiss);
        site.dress(level);
        mission.begin();
        broadcast("§b整备补给 · 出口亮绿灯后出发");
    }

    void broadcast(String text) {
        for (var s : campaign.roster()) if (s.online()) s.player.sendSystemMessage(Component.literal(text));
    }

    static void weather(ServerPlayer p, boolean active) {
        RaidLoop.syncAtmosphere(p, active, active, false);
    }

    void vision(TerminalCampaign.Seat seat) {
        boolean on = !seat.fallen && seat.equipped && seat.order.face() == TerminalKit.Face.VISION;
        RaidVisionWire.sync(seat.player, on);
        if (on) seat.player.sendSystemMessage(Component.keybind("key.cs2ai.raid.vision").copy().append(" 切换夜视仪"));
    }

    void enter(TerminalCampaign.Seat s) {
        var p = s.player;
        RaidDoorWire.sync(p, true);
        var flags = new net.minecraft.nbt.CompoundTag();
        flags.putBoolean("terminal", true);
        RaidSceneWire.send(p, flags);
        weather(p, true);
        vision(s);
        if (s.fallen) {
            InventorySnapshot.setMode(p, GameType.SPECTATOR);
            follow(s, false);
        } else {
            safe.putIfAbsent(s.id, site.feet("spawn"));
            encounters.track(p);
        }
    }

    void detach(TerminalCampaign.Seat seat) {
        mission.handoff(seat.player);
        repairs.remove(seat.id);
        encounters.zones.disconnect(seat.player);
    }

    void fallen(TerminalCampaign.Seat seat) {
        if (seat.fallen) return;
        seat.fallen = true;
        var p = seat.player;
        detach(seat);
        p.setHealth(Math.max(1f, p.getMaxHealth()));
        p.clearFire();
        p.stopUsingItem();
        p.removeAllEffects();
        p.getInventory().clearContent();
        p.inventoryMenu.setCarried(ItemStack.EMPTY);
        p.removeTag("cs2_gasmask_active");
        p.getTags().removeIf(t -> t.startsWith(RaidCombat.PREFIX));
        p.inventoryMenu.sendAllDataToRemote();
        InventorySnapshot.setMode(p, GameType.SPECTATOR);
        vision(seat);
        broadcast("§c" + p.getScoreboardName() + " 已阵亡");
        follow(seat, false);
    }

    private void follow(TerminalCampaign.Seat seat, boolean cycle) {
        // Fair Play owns the actual camera and the client hotkeys when installed. Never fight its chosen target.
        var dispatcher = level.getServer().getCommands().getDispatcher();
        var fair = dispatcher.getRoot().getChild("cs2fairplay");
        if (fair != null && fair.getChild("terminal_watch") != null) {
            if (cycle) {
                try {
                    dispatcher.execute("cs2fairplay terminal_watch",
                            seat.player.createCommandSourceStack().withPermission(2).withSuppressedOutput());
                } catch (com.mojang.brigadier.exceptions.CommandSyntaxException ignored) { }
            }
            return;
        }
        var team = campaign.roster().stream().filter(TerminalCampaign.Seat::standing).toList();
        if (team.isEmpty()) { seat.player.setCamera(seat.player); return; }
        int index = Math.floorMod(watched.getOrDefault(seat.id, 0) + (cycle ? 1 : 0), team.size());
        watched.put(seat.id, index);
        if (seat.player.getCamera() != team.get(index).player) seat.player.setCamera(team.get(index).player);
    }

    boolean command(ServerPlayer player, String action) {
        var s = campaign.seat(player);
        if (s == null) return false;
        return switch (action) {
            case "watch" -> {
                if (!s.fallen) yield false;
                follow(s, true);
                yield true;
            }
            case "task" -> {
                TerminalCampaign.tell(player, mission.status(player));
                yield true;
            }
            case "use" -> mission.use(s, null);
            default -> false;
        };
    }

    void penalty(TerminalCampaign.Seat s, float damage) {
        if (!s.standing()) return;
        interrupt(s);
        var p = s.player;
        if (p.getHealth() <= damage) fallen(s);
        else {
            p.setHealth(p.getHealth() - damage);
            p.hurtMarked = true;
            p.playSound(SoundEvents.PLAYER_HURT, .8f, 1);
        }
    }

    void remember(Entity projectile) {
        projectile.addTag(TerminalCampaign.PLAYING);
        projectiles.add(projectile);
    }

    void repair(TerminalCampaign.Seat s, ItemStack item) {
        if (!s.standing() || !s.equipped || repairs.containsKey(s.id) || !RaidKit.isRepairKit(item)) return;
        if (!RaidArmor.damaged(s.player::getItemBySlot)) {
            s.player.displayClientMessage(Component.literal("护甲完好"), true);
            return;
        }
        repairs.put(s.id, new Repair(item, s.player.position(), ticks + RaidRules.REPAIR_TICKS));
        s.player.startUsingItem(InteractionHand.MAIN_HAND);
    }

    boolean repairing(TerminalCampaign.Seat s) { return repairs.containsKey(s.id); }

    void interrupt(TerminalCampaign.Seat s) {
        if (repairs.remove(s.id) != null) s.player.stopUsingItem();
    }

    private void maintain(TerminalCampaign.Seat s) {
        var repair = repairs.get(s.id);
        if (repair == null) return;
        var p = s.player;
        if (!p.isUsingItem() || p.getUseItem() != repair.kit || p.position().distanceToSqr(repair.at) > 4) {
            interrupt(s);
        } else if (ticks >= repair.finish) {
            interrupt(s);
            if (RaidArmor.damaged(p::getItemBySlot)) {
                RaidArmor.repair(p::getItemBySlot);
                repair.kit.shrink(1);
                p.inventoryMenu.broadcastChanges();
            }
        }
    }

    private void boundary(TerminalCampaign.Seat s) {
        var p = s.player;
        int sector = site.zone(p.blockPosition());
        if (p.level() != level || sector == 0 || sector == 10 && !mission.boarding()) {
            int elapsed = beyond.merge(s.id, 1, Integer::sum);
            boolean minefield = p.level() == level && site.perimeter(p.blockPosition());
            if (elapsed == 1) p.sendSystemMessage(Component.literal(minefield ? "§c雷区 · 立即返回" : "§c禁区 · 立即返回战区"));
            if (elapsed == 40 && minefield) {
                level.sendParticles(p, ParticleTypes.EXPLOSION, false, p.getX(), p.getY(), p.getZ(), 1, 0, 0, 0, 0);
                p.playNotifySound(SoundEvents.GENERIC_EXPLODE.value(), SoundSource.HOSTILE, 1, 1);
            }
            if (elapsed >= 40 || p.level() != level || p.getY() < site.point("spawn").getY() - 7
                    || sector == 10 && !mission.boarding()) {
                var back = safe.getOrDefault(s.id, site.feet("spawn"));
                p.teleportTo(level, back.x, back.y, back.z, p.getYRot(), p.getXRot());
                p.setDeltaMovement(0, 0, 0);
                p.resetFallDistance();
                beyond.remove(s.id);
                if (elapsed >= 40) penalty(s, 6);
            }
        } else {
            beyond.remove(s.id);
            if (p.onGround() && !p.isInWater() && level.noCollision(p, p.getBoundingBox()))
                safe.put(s.id, p.position());
            if (ticks % 5 == 0) wire(p);
        }
    }

    void wire(net.minecraft.world.entity.LivingEntity actor) {
        if (site.barbed(actor.position()))
            actor.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 12, 1, false, false, false));
    }

    private void artillery(List<TerminalCampaign.Seat> live) {
        if (shell == null) {
            if (ticks % 900 != 0) return;
            var candidates = live.stream().map(s -> s.player).filter(p -> {
                int sector = site.zone(p.blockPosition());
                return (sector == 5 || sector == 6 || sector == 8 || sector == 9)
                        && level.canSeeSky(p.blockPosition().above());
            }).toList();
            if (candidates.isEmpty()) return;
            shell = candidates.get(level.random.nextInt(candidates.size())).position();
            strike = ticks + 30 + level.random.nextInt(11);
            level.playSound(null, shell.x, shell.y, shell.z, SoundEvents.FIREWORK_ROCKET_LAUNCH,
                    SoundSource.HOSTILE, 1.7f, .6f);
        }
        if (ticks < strike) {
            if (ticks % 4 == 0) {
                for (var s : live) {
                    if (s.player.distanceToSqr(shell) > 36 * 36) continue;
                    for (int a = 0; a < 16; a++) {
                        double r = a * Math.PI / 8;
                        level.sendParticles(s.player, ParticleTypes.FLAME, false, shell.x + 4 * Math.sin(r),
                                shell.y + .2, shell.z + 4 * Math.cos(r), 1, 0, .05, 0, .002);
                    }
                }
            }
            return;
        }
        level.sendParticles(ParticleTypes.EXPLOSION, shell.x, shell.y + .3, shell.z, 7, 1, .5, 1, .1);
        level.playSound(null, shell.x, shell.y, shell.z, SoundEvents.GENERIC_EXPLODE.value(), SoundSource.HOSTILE, 2, .8f);
        for (var s : live) {
            var p = s.player;
            double d = p.position().distanceTo(shell);
            if (d >= 4 || !level.canSeeSky(p.blockPosition().above())) continue;
            var ray = new net.minecraft.world.level.ClipContext(shell.add(0, 1, 0), p.getEyePosition(),
                    net.minecraft.world.level.ClipContext.Block.COLLIDER,
                    net.minecraft.world.level.ClipContext.Fluid.NONE, p);
            if (level.clip(ray).getType() == net.minecraft.world.phys.HitResult.Type.MISS)
                penalty(s, (float) (22 - 4 * d));
        }
        shell = null;
    }

    void tick() {
        ticks++;
        if (ticks % 20 == 0) projectiles.removeIf(Entity::isRemoved);
        var live = new ArrayList<TerminalCampaign.Seat>();
        for (var s : campaign.roster()) {
            if (!s.online()) continue;
            var p = s.player;
            if (s.fallen) {
                if (ticks % 5 == 0) follow(s, false);
            } else {
                if (!s.standing()) { fallen(s); continue; }
                boundary(s);
                if (!s.standing()) continue;
                maintain(s);
                live.add(s);
                if (ticks % 10 == 0) s.rations.refill(p);
            }
        }
        if (live.isEmpty()) {
            if (mission.boarding() || mission.preparing()) mission.tick();
            return;
        }
        if (ticks == 20) {
            var breach = site.point("key1").north(4);
            for (var s : live) {
                var p = s.player;
                level.sendParticles(p, ParticleTypes.EXPLOSION, false, breach.getX() + .5,
                        breach.getY() + .6, breach.getZ() + .5, 5, .8, .35, 1, 0);
                p.playNotifySound(SoundEvents.GENERIC_EXPLODE.value(), SoundSource.HOSTILE, 1, .8f);
            }
        }
        encounters.tick(live);
        artillery(live);
        mission.tick();
        if (ticks % 10 == 0 && campaign.active()) {
            for (var s : campaign.roster()) if (s.online()) {
                String label = repairing(s) && !mission.boarding() ? "修补护甲中" : mission.status(s.player);
                s.player.displayClientMessage(Component.literal(label), true);
            }
        }
    }

    void clear() {
        for (var p : projectiles) if (!p.isRemoved()) p.discard();
        projectiles.clear();
        mission.clear();
        encounters.clear();
        com.sandrone.cs2grenade.GrenadeManager.clearTerminal(level);
    }
}
