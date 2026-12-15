package com.sandrone.cs2ai;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Look up the live station coordinates, stock and holders. No persistent markers or global particles. */
final class RaidSupplies {
    private RaidSupplies() {}

    static int model(String item) {
        return switch (item) {
            case "green_flare" -> 726001;
            case "engine_keycard" -> 726002;
            case "blowtorch" -> 726003;
            case "c4" -> 726004;
            default -> throw new IllegalArgumentException(item);
        };
    }

    static String label(RaidRules.Station s) {
        return switch (s.id()) {
            case "green_flare" -> "绞车室 · " + s.name();
            case "engine_keycard" -> "医务室 · " + s.name();
            case "blowtorch_engine", "blowtorch_crew" -> s.name();
            default -> "";
        };
    }

    private static void add(Map<String,String> held, ItemStack stack, String name) {
        if (stack.isEmpty()) return;
        String id = RaidLoop.token(stack);
        if (!id.isEmpty()) held.putIfAbsent(id, name);
    }

    private static Map<String,String> holders(Collection<RaidLoop.Member> squad) {
        Map<String,String> held = new LinkedHashMap<>();
        for (var m : squad) {
            if (m.dead) continue;
            if (m.player == null) {
                for (var stack : m.heldTokens) add(held, stack, m.name + "（重连中）");
            } else {
                add(held, m.player.containerMenu.getCarried(), m.name);
                for (int slot = 1; slot <= 4; slot++) add(held, m.player.inventoryMenu.getSlot(slot).getItem(), m.name);
                var inv = m.player.getInventory();
                for (int i = 0; i < inv.getContainerSize(); i++) add(held, inv.getItem(i), m.name);
            }
        }
        return held;
    }

    static String direction(BlockPos from, BlockPos to) {
        int dx = to.getX() - from.getX(), dy = to.getY() - from.getY(), dz = to.getZ() - from.getZ();
        double dist = Math.hypot(dx, dz);
        String ns = Math.abs(dz) < .38 * dist || dz == 0 ? "" : dz < 0 ? "北" : "南";
        String ew = Math.abs(dx) < .38 * dist || dx == 0 ? "" : dx < 0 ? "西" : "东";
        return (dist == 0 ? "此处" : ew + ns + Math.round(dist) + "格")
                + (Math.abs(dy) <= 1 ? "" : (dy > 0 ? " ↑" : " ↓") + Math.abs(dy) + "格");
    }

    static boolean done(RaidRules run, String item) {
        return switch (item) {
            case "green_flare" -> run.paid;
            case "engine_keycard" -> run.opened.contains(run.gates.containsKey("locker") ? "locker" : "engine");
            case "blowtorch" -> run.opened.contains("frozen");
            case "c4" -> run.opened.contains("chain") || run.blast > 0;
            default -> false;
        };
    }

    static String state(RaidRules run, RaidRules.Station station, Map<String,String> held, String dir) {
        if (done(run, station.item())) return "§a已完成";
        if (run.taken.contains(station.id())) return "§7已领取";
        if (run.stage < station.stage()) return "§7阶段 " + station.stage() + " 开放";
        return (held.containsKey(station.item()) ? "§7备用" : "§e待领取") + " · " + dir;
    }

    static void describe(RaidRules run, ServerPlayer p, Collection<RaidLoop.Member> squad) {
        var held = holders(squad);
        for (var entry : run.stations.entrySet()) {
            var s = entry.getValue();
            String title = label(s);
            if (title.isEmpty()) continue;
            String row = state(run, s, held, direction(p.blockPosition(), entry.getKey()));
            if (held.containsKey(s.item())) row += " §a· " + held.get(s.item()) + " 持有";
            p.sendSystemMessage(Component.literal(title + " · " + row));
        }
        if (!done(run, "c4")) p.sendSystemMessage(Component.literal("C4 · " +
                (held.containsKey("c4") ? held.get("c4") + " 持有" : "队伍未携带 · 出击配装时选购")));
    }

    static String objective(RaidRules run, ServerPlayer p, Collection<RaidLoop.Member> squad) {
        if (run.paid) return run.objective();
        var held = holders(squad);
        String guide = "";
        double best = Double.POSITIVE_INFINITY;
        for (var entry : run.stations.entrySet()) {
            var pos = entry.getKey();
            var s = entry.getValue();
            String title = label(s);
            if (title.isEmpty() || done(run, s.item()) || run.taken.contains(s.id())) continue;
            Vec3 center = Vec3.atCenterOf(pos);
            double d = p.position().distanceToSqr(center);
            if (d <= Math.max(144, run.interactReach * run.interactReach) && p.serverLevel().hasChunkAt(pos)) {
                var eye = p.getEyePosition();
                var hit = p.serverLevel().clip(new ClipContext(eye, center, ClipContext.Block.OUTLINE,
                        ClipContext.Fluid.NONE, p));
                if (hit.getType() == HitResult.Type.MISS || pos.equals(hit.getBlockPos())) {
                    boolean close = d <= run.interactReach * run.interactReach;
                    if (run.stage >= s.stage()) {
                        if (run.left % 10 == 0) {
                            Vec3 v = hit.getLocation().add(eye.subtract(center).normalize().scale(.13));
                            p.serverLevel().sendParticles(p, ParticleTypes.END_ROD, false,
                                    v.x, v.y, v.z, 3, .09, .09, .09, .005);
                        }
                        if (close) return "§a" + title + " · 右键领取或 /cs2raid use";
                    } else if (close) return title + " · 阶段 " + s.stage() + " 开放";
                }
            }
            if (run.stage < s.stage() || held.containsKey(s.item())) continue;
            // Keep the second torch near the crew quarters discoverable even on the upper deck.
            if (run.stage >= 6 && s.id().equals("blowtorch_crew")) d = -1;
            if (d < best) {
                best = d;
                guide = "§e" + title + " · " + direction(p.blockPosition(), pos);
            }
        }
        if (!guide.isEmpty() && run.left % 120 < 60) return guide;
        if (run.stage == 1) {
            if (!held.containsKey("green_flare")) return "绞车室取绿色信号棒 · /cs2raid status";
            if (!held.containsKey("engine_keycard") && !done(run, "engine_keycard"))
                return run.gates.containsKey("locker") ? "医务室取更衣室门卡 · 轮机舱自由通行" : "医务室取轮机舱钥匙卡";
            return run.gates.containsKey("locker") ? "前往轮机舱 · 无需刷卡" : "刷卡开启轮机舱";
        }
        return run.objective();
    }
}
