package com.sandrone.cs2ai;

import java.util.List;
import java.util.stream.Collectors;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;

/** The diagram, notice and duplicate slips are optional, repeatable and have no quest state. */
final class TerminalBriefing {
    static final List<String> DESKS = List.of("diagram", "workshop", "note1", "note2", "note3", "note4");
    private TerminalBriefing() {}

    static String location(String key) {
        // Survey compass in the guide: +X north, -Z west. Never rotate the player-relative HUD.
        return switch (key) {
            case "ep1" -> "EP01 泵房门旁";
            case "ep2" -> "EP02 油库重门西侧";
            case "ep3" -> "EP03 二号货仓西侧";
            case "ep4" -> "EP04 一号货仓东侧";
            case "ep5" -> "EP05 货仓通道";
            case "ep6" -> "EP06 行政楼前";
            case "ep7" -> "EP07 军械库东侧";
            case "ep8" -> "EP08 行政楼北路";
            case "ep9" -> "EP09 铁道旁";
            case "ep10" -> "EP10 整备间出口东南的检查站";
            default -> throw new IllegalArgumentException(key);
        };
    }

    static boolean readable(String key, BlockPos bottom, BlockPos hit) {
        // The paper on the vertical board sits above the sheet on the table.
        return TerminalGates.leaf(bottom, hit) || key.equals("diagram") && bottom.above(2).equals(hit);
    }

    static String hint(String key, boolean panelFault, boolean tools) {
        if (!key.equals("diagram")) return "阅读码头便条 · 右键或潜行";
        if (!panelFault) return "查看检修通知与线路图 · 右键或潜行";
        return "右键图纸或潜行读线路图 · " + (tools ? "右键红灯修 EP01" : "徒手强修有受伤风险");
    }

    // The HUD and crouch interaction must resolve exactly the same desk. An
    // explicit right click on an adjacent panel or door always stays distinct.
    static String desk(TerminalSite site, ServerPlayer player, BlockPos hit) {
        for (var key : DESKS) {
            var pos = site.point(key);
            if (hit != null && !readable(key, pos, hit)) continue;
            // One set of papers outside for circuit repairs, a second
            // copy on the workshop cart after draining the basin.
            if (key.equals("workshop") && player.getZ() < pos.getZ()
                    || key.equals("diagram") && player.getZ() >= pos.getZ() + 1) continue;
            double range = hit != null ? 3.25 : key.equals("diagram") ? 2.25 : .88;
            var stand = site.feet(key);
            if (player.position().distanceToSqr(stand) > range * range) continue;
            if (hit != null || player.level().clip(new ClipContext(player.getEyePosition(), stand.add(0, 1, 0),
                    ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player)).getType() == HitResult.Type.MISS)
                return key.equals("workshop") ? "diagram" : key;
        }
        return null;
    }

    static void read(ServerPlayer player, String desk, List<String> faults) {
        if (!desk.equals("diagram")) {
            player.sendSystemMessage(Component.literal("码头便条 · 检票门钥匙锁在泵站下层的保险箱里。先修好电箱，再抽干积水。"));
            return;
        }
        player.sendSystemMessage(Component.literal("检修通知 · 用工具包修好断路电箱，拉下泵房开关排水。下层保险箱内有码头钥匙。"));
        String list = faults.isEmpty() ? "供电正常" : faults.stream().map(TerminalBriefing::location)
                .collect(Collectors.joining("、"));
        player.sendSystemMessage(Component.literal("泵站线路图 · " + list));
    }
}
