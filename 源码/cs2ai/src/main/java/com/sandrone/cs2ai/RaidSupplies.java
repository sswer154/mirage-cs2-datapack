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
import net.minecraft.world.phys.BlockHitResult;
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
            case "armory" -> "弹药补给柜";
            case "green_flare" -> "绞车室 · " + s.name();
            case "engine_keycard" -> "医务室 · " + s.name();
            case "blowtorch_kitchen", "blowtorch_engine", "blowtorch_crew" -> s.name();
            default -> "";
        };
    }

    // The kitchen furnace backs onto the dining room window. Both pickup paths require a clear
    // line of sight to the same block as the marker. Older maps may use markers in air.
    static boolean visible(RaidRules.Station station, BlockPos pos, BlockHitResult hit) {
        if (hit.getType() == HitResult.Type.MISS) return !station.id().equals("blowtorch_kitchen");
        return pos.equals(hit.getBlockPos());
    }

    static boolean canUse(ServerPlayer p, BlockPos pos, RaidRules.Station station) {
        if (!station.id().equals("blowtorch_kitchen")) return true;
        return p.serverLevel().hasChunkAt(pos) && visible(station, pos, p.serverLevel().clip(new ClipContext(
                p.getEyePosition(), Vec3.atCenterOf(pos), ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, p)));
    }

    private static void add(Map<String,String> held, ItemStack stack, String name) {
        if (stack.isEmpty()) return;
        String id = RaidLoop.token(stack);
        if (!id.isEmpty()) held.putIfAbsent(id, name);
        if (id.equals("blowtorch")) held.putIfAbsent(RaidLoop.stockId(stack), name);
    }

    private static Map<String,String> holders(Collection<RaidLoop.Member> squad) {
        Map<String,String> held = new LinkedHashMap<>();
        for (var m : squad) {
            if (m.dead) continue;
            if (m.player == null) {
                for (var stack : m.offlineGear) add(held, stack, m.name + "（重连中）");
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

    // All cabinet blocks share a single allowance per member. The closest block also
    // determines the distance used by /cs2raid use, including on translated maps.
    static BlockPos nearestArmory(RaidRules run, Vec3 from) {
        BlockPos nearest = null;
        double best = Double.POSITIVE_INFINITY;
        for (var entry : run.stations.entrySet()) {
            if (!entry.getValue().id().equals("armory")) continue;
            double d = from.distanceToSqr(Vec3.atCenterOf(entry.getKey()));
            if (d < best) {
                nearest = entry.getKey();
                best = d;
            }
        }
        return nearest;
    }

    private static boolean supplied(ServerPlayer player, Collection<RaidLoop.Member> squad) {
        for (var member : squad) if (member.player == player) return member.supplied;
        return true;
    }

    static String armoryStatus(RaidRules run, Vec3 from, boolean used) {
        var pos = nearestArmory(run, from);
        if (pos == null) return "";
        var station = run.stations.get(pos);
        String title = ("3.1-doors".equals(run.mapVersion) ? "B1 · " : "") + label(station);
        if (used) return title + " · §7你本局已使用";
        if (run.stage < station.stage()) return title + " · §7阶段 " + station.stage() + " 开放";
        return title + " · §e" + direction(BlockPos.containing(from), pos)
                + " §f· 每人每局免费 1 次，补至五组 · 右键或 /cs2raid use";
    }

    static boolean showArmoryHint(int ticksLeft, double distanceSquared, boolean interacting) {
        // Reserve the first half of the cycle for mission guidance, even while looking at the cabinet.
        return interacting ? ticksLeft % 120 >= 60 : ticksLeft % 120 >= 100 && distanceSquared <= 24 * 24;
    }

    private static String armoryHint(RaidRules run, ServerPlayer p, Collection<RaidLoop.Member> squad) {
        if (supplied(p, squad)) return "";
        var pos = nearestArmory(run, p.position());
        if (pos == null || run.stage < run.stations.get(pos).stage()) return "";
        var center = Vec3.atCenterOf(pos);
        double d = p.position().distanceToSqr(center);
        double reach = run.interactReach;
        if (d <= Math.max(144, reach * reach) && p.serverLevel().hasChunkAt(pos)) {
            var eye = p.getEyePosition();
            if (run.left % 10 == 0) {
                var hit = p.serverLevel().clip(new ClipContext(eye, center, ClipContext.Block.OUTLINE,
                        ClipContext.Fluid.NONE, p));
                if (hit.getType() == HitResult.Type.BLOCK && pos.equals(hit.getBlockPos())) {
                    var v = hit.getLocation().add(eye.subtract(center).normalize().scale(.13));
                    p.serverLevel().sendParticles(p, ParticleTypes.HAPPY_VILLAGER, false,
                            v.x, v.y, v.z, 3, .12, .12, .12, .005);
                }
            }
            if (d <= reach * reach && showArmoryHint(run.left, d, true)) {
                var hit = p.serverLevel().clip(new ClipContext(eye, eye.add(p.getLookAngle().scale(reach)),
                        ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, p));
                var station = run.stations.get(hit.getBlockPos());
                if (hit.getType() == HitResult.Type.BLOCK && station != null && station.id().equals("armory")
                        && p.position().distanceToSqr(Vec3.atCenterOf(hit.getBlockPos())) <= reach * reach)
                    return "§a弹药柜 · 右键补给 · 每局免费一次";
            }
        }
        return showArmoryHint(run.left, d, false) ? "§a弹药补给柜 · " + direction(p.blockPosition(), pos) : "";
    }

    static Map<String, String> stored(Collection<CorpseLoot.PlayerBox> boxes, BlockPos from) {
        var items = new LinkedHashMap<String, String>();
        for (var box : boxes) {
            String where = box.name + " 的遗物箱 · " + direction(from, BlockPos.containing(box.position));
            box.forEach(item -> add(items, item, where));
        }
        return items;
    }

    static void describe(RaidRules run, ServerPlayer p, Collection<RaidLoop.Member> squad,
                         Collection<CorpseLoot.PlayerBox> boxes) {
        var held = holders(squad);
        var stored = stored(boxes, p.blockPosition());
        for (var entry : run.stations.entrySet()) {
            var s = entry.getValue();
            if (s.id().equals("armory")) continue;
            String title = label(s);
            if (title.isEmpty()) continue;
            String row = state(run, s, held, direction(p.blockPosition(), entry.getKey()));
            if (held.containsKey(s.id())) row += " §a· " + held.get(s.id()) + " 持有";
            else if (stored.containsKey(s.id())) row += " §e· " + stored.get(s.id());
            p.sendSystemMessage(Component.literal(title + " · " + row));
        }
        String armory = armoryStatus(run, p.position(), supplied(p, squad));
        if (!armory.isEmpty()) p.sendSystemMessage(Component.literal(armory));
        if (!done(run, "c4")) {
            String c4 = held.containsKey("c4") ? held.get("c4") + " 持有"
                    : stored.getOrDefault("c4", "队伍未携带 · 出击配装时选购");
            p.sendSystemMessage(Component.literal("C4 · " + c4));
        }
    }

    static String objective(RaidRules run, ServerPlayer p, Collection<RaidLoop.Member> squad, boolean roomsClear) {
        if (run.paid) return run.objective(roomsClear);
        var held = holders(squad);
        String guide = "";
        double best = Double.POSITIVE_INFINITY;
        for (var entry : run.stations.entrySet()) {
            var pos = entry.getKey();
            var s = entry.getValue();
            if (s.id().equals("armory")) continue;
            String title = label(s);
            if (title.isEmpty() || done(run, s.item()) || run.taken.contains(s.id())) continue;
            Vec3 center = Vec3.atCenterOf(pos);
            double d = p.position().distanceToSqr(center);
            if (d <= Math.max(144, run.interactReach * run.interactReach) && p.serverLevel().hasChunkAt(pos)) {
                var eye = p.getEyePosition();
                var hit = p.serverLevel().clip(new ClipContext(eye, center, ClipContext.Block.OUTLINE,
                        ClipContext.Fluid.NONE, p));
                if (visible(s, pos, hit)) {
                    boolean close = d <= run.interactReach * run.interactReach;
                    if (run.stage >= s.stage()) {
                        if (run.left % 10 == 0) {
                            Vec3 v = hit.getLocation().add(eye.subtract(center).normalize().scale(.13));
                            p.serverLevel().sendParticles(p, ParticleTypes.END_ROD, false,
                                    v.x, v.y, v.z, 3, .09, .09, .09, .005);
                        }
                        if (close) return "§a" + title + " · 右键领取";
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
        String armory = armoryHint(run, p, squad);
        if (!guide.isEmpty() && run.left % 120 < 60) return guide;
        if (!armory.isEmpty()) return armory;
        if (run.stage == 1) {
            if (!held.containsKey("green_flare")) return run.taken.contains("green_flare")
                    ? "信号棒已取走 · /cs2raid status 查询去向" : "绞车室取绿色信号棒 · /cs2raid status";
            if (!held.containsKey("engine_keycard") && !done(run, "engine_keycard")) {
                if (run.taken.contains("engine_keycard")) return "门卡已取走 · /cs2raid status 查询去向";
                return run.gates.containsKey("locker") ? "医务室取更衣室门卡" : "医务室取轮机舱钥匙卡";
            }
            return run.gates.containsKey("locker") ? "前往轮机舱" : "刷卡开启轮机舱";
        }
        return run.objective(roomsClear);
    }
}
