package com.sandrone.cs2ai;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** The route owns party progress. Only the optional evidence case travels in a player's inventory. */
final class TerminalMission {
    enum Step {
        KEY("寻找军械库钥匙", "armory_key"),
        UNLOCK("打开军械库", "gate"),
        LOADOUT("领取个人装备", "locker"),
        CARD("海运楼 · 取门禁卡", "card"),
        OFFICE("刷卡进入 D3", "gate"),
        SAFE("进入第二安全室", null),
        CHARGE("油库重门 · SZ-1、力量或双人推门", "charge"),
        HEAVY("开启油库重门", "gate"),
        TOOLS("取得工具包", "toolset"),
        POWER("修复蓝色电箱", "panel"),
        DRAIN("泵站 · 启动排水", "pump"),
        PIER("取得码头钥匙", "pier_key"),
        YARD("穿过铁路货场", null),
        EVAC("开启撤离检票门", "evac"),
        RAMP("沿长码头前往 T9", null),
        BOARD("全员登上气垫船", null);
        final String label, art;
        Step(String label, String art) { this.label = label; this.art = art; }
    }

    private final TerminalRun run;
    private final TerminalSite site;
    private final ServerLevel level;
    private final String key, charge;
    private final List<String> panels = new ArrayList<>();
    private final Map<String, Display.ItemDisplay> models = new HashMap<>();
    private final Map<UUID, Integer> lastUse = new HashMap<>(), crouch = new HashMap<>();
    private final int totalPanels;
    private Step step = Step.KEY;
    private int drainStart = -1, depart = -1, assistedUntil;
    private UUID assistant;
    private boolean issued;
    private ItemStack pendingCase = ItemStack.EMPTY;

    TerminalMission(TerminalRun run) {
        this.run = run;
        site = run.site;
        level = run.level;
        key = "key" + (1 + level.random.nextInt(3));
        charge = "sz" + (1 + level.random.nextInt(5));
        // EP1 is immediately behind the pump entrance, so never make it a prerequisite for entry.
        var options = new ArrayList<>(List.of("ep3", "ep4", "ep5", "ep6", "ep7", "ep8", "ep9", "ep10"));
        totalPanels = run.campaign.size() == 1 ? 1 : 1 + level.random.nextInt(3);
        while (panels.size() + 1 < totalPanels) panels.add(options.remove(level.random.nextInt(options.size())));
        panels.add("ep2");
    }

    Step step() { return step; }
    boolean reached(Step target) { return step.ordinal() >= target.ordinal(); }
    boolean boarding() { return depart >= 0; }
    boolean refused() { return run.encounters.zones.guard.refused(); }
    int timeLeft() { return boarding() ? depart - run.ticks : site.ticks - run.ticks; }

    private void next(Step target) {
        step = target;
        crouch.clear();
        run.broadcast("§b" + target.label);
        updateModels();
    }

    String goal() {
        return switch (step) {
            case KEY -> key;
            case UNLOCK -> "armory_lock";
            case LOADOUT -> "gear";
            case CARD -> "card";
            case OFFICE -> "d3";
            case SAFE -> "second";
            case CHARGE -> charge;
            case HEAVY -> "heavy";
            case TOOLS -> "kit";
            case POWER -> panels.getFirst();
            case DRAIN -> "drain";
            case PIER -> "pier_key";
            case YARD -> "fork";
            case EVAC -> "evac";
            case RAMP -> "ramp";
            case BOARD -> "exit";
        };
    }

    private String personal(TerminalCampaign.Seat member) {
        if (canCollect(member) && near(member.player, "rations", 3)) return "rations";
        if (reached(Step.LOADOUT) && !member.equipped) return "gear";
        if (!issued && member.kit.alpha && member.equipped && step == Step.CARD
                && near(member.player, "alpha1", 9)) return "alpha1";
        return goal();
    }

    private boolean canCollect(TerminalCampaign.Seat seat) {
        return !seat.fallen && !seat.equipped && !seat.rations.claimed();
    }

    private static boolean auto(Step step) {
        return step == Step.SAFE || step == Step.YARD || step == Step.RAMP || step == Step.BOARD;
    }

    String status(ServerPlayer player) {
        var s = run.campaign.seat(player);
        if (s == null) return "";
        if (s.fallen) return "已阵亡 · /cs2terminal watch 切换观战 · /cs2terminal leave 离队";
        if (boarding() && refused()) return "§c守军拒绝登船 · /cs2terminal leave 离队";
        var k = personal(s);
        int left = Math.max(0, (timeLeft() + 19) / 20);
        String clock = "%02d:%02d".formatted(left / 60, left % 60);
        if (s.equipped && step == Step.CHARGE && (player.hasEffect(net.minecraft.world.effect.MobEffects.DAMAGE_BOOST) || assistant != null && assistedUntil >= run.ticks)) k = "heavy";
        String label = switch (k) {
            case "rations" -> "领取桌上口粮";
            case "heavy" -> Step.HEAVY.label;
            case "alpha1" -> "携带 Alpha-1";
            case "gear" -> s.equipped ? "等待队友领装" : Step.LOADOUT.label;
            default -> step.label;
        };
        if (s.equipped && step == Step.POWER) label += " " + (totalPanels - panels.size()) + "/" + totalPanels;
        if (s.equipped && step == Step.DRAIN && drainStart >= 0) label = "排水中";
        if (step == Step.BOARD && site.aboard(player.position())) label = "等待队友登船";
        var delta = site.feet(k).subtract(player.position());
        int d = (int) Math.ceil(delta.length());
        int angle = Math.floorMod((int) Math.round((Math.toDegrees(Math.atan2(-delta.x, delta.z))
                - player.getYRot()) / 45), 8);
        String dir = "↑↗→↘↓↙←↖".substring(angle, angle + 1);
        String tip = d <= 3 && (!auto(step) || !k.equals(goal())) && drainStart < 0 ? "右键或潜行" : dir + " " + d + "m";
        if (s.equipped && step == Step.LOADOUT || d <= 1 && auto(step)) tip = "";
        if (s.rations.pending()) tip += " · 口粮待入包";
        if (!pendingCase.isEmpty() && s.equipped) tip = "腾出一格接收证据箱";
        return (boarding() ? "§c" : "§e") + clock + "  §f" + label + "  §b" + tip;
    }

    private boolean near(ServerPlayer p, String target, double distance) {
        return p.level() == level && p.position().distanceToSqr(site.feet(target)) <= distance * distance;
    }

    private boolean touches(ServerPlayer player, String k, BlockPos hit) {
        if (!near(player, k, 3.25)) return false;
        var target = site.point(k);
        if (hit != null) {
            if (k.equals("heavy")) return hit.getX() == target.getX() && Math.abs(hit.getZ() - target.getZ()) <= 4
                    && hit.getY() >= target.getY() && hit.getY() <= target.getY() + 4;
            if (k.equals("d3") && hit.getX() == target.getX() - 1) hit = hit.east();
            return hit.getX() == target.getX() && hit.getZ() == target.getZ()
                    && hit.getY() >= target.getY() && hit.getY() <= target.getY() + 2;
        }
        var end = site.feet(k).add(0, 1, 0);
        return level.clip(new ClipContext(player.getEyePosition(), end, ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, player)).getType() == HitResult.Type.MISS;
    }

    void begin() {
        for (var panel : panels) site.panel(level, panel, false);
        updateModels();
    }

    private void updateModels() {
        var targets = new LinkedHashMap<String, String>();
        if (step.art != null && drainStart < 0) targets.put(goal(), step.art);
        if (step == Step.CHARGE) targets.put("heavy", "gate");
        if (step == Step.POWER) panels.forEach(k -> targets.put(k, "panel"));
        for (var member : run.campaign.roster()) {
            if (canCollect(member)) targets.put("rations", "rations");
            if (member.fallen || !reached(Step.LOADOUT)) continue;
            if (!member.equipped) targets.put("gear", "locker");
            if (!issued && member.kit.alpha && member.equipped) targets.put("alpha1", "alpha1");
        }
        models.entrySet().removeIf(e -> {
            if (targets.containsKey(e.getKey()) && e.getValue().isAlive()) return false;
            e.getValue().discard();
            return true;
        });
        targets.forEach((k, art) -> {
            var p = site.point(k);
            if (run.campaign.roster().stream().noneMatch(s -> s.standing() && near(s.player, k, 60))) return;
            if (!level.hasChunkAt(p)) return;
            if (!models.containsKey(k)) {
                var model = new Display.ItemDisplay(EntityType.ITEM_DISPLAY, level) {
                    @Override public boolean shouldBeSaved() { return false; }
                };
                Vec3 origin = switch (art) {
                    case "gate", "panel", "pump", "evac", "pier_key" -> site.feet(k).add(0, 1.35, 0);
                    default -> Vec3.atBottomCenterOf(p).add(0, 1.42, 0);
                };
                model.setPos(origin);
                model.getSlot(0).set(TerminalArt.icon(art, ""));
                model.setInvulnerable(true);
                model.addTag("cs2_terminal_prop");
                if (level.addFreshEntity(model)) models.put(k, model);
            }
            var sprite = models.get(k);
            if (sprite != null) {
                sprite.setYRot((run.ticks * 2) % 360);
                for (var s : run.campaign.roster()) {
                    if (s.standing() && (!k.equals("rations") || canCollect(s)) && near(s.player, k, 16))
                        level.sendParticles(s.player, ParticleTypes.END_ROD, false, sprite.getX(), sprite.getY() + .48,
                                sprite.getZ(), 1, .04, .02, .04, .005);
                }
            }
        });
    }

    private void transferIfPossible(TerminalCampaign.Seat s) {
        if (!pendingCase.isEmpty() && s.standing() && s.equipped && s.player.getInventory().getFreeSlot() >= 0) {
            if (s.player.getInventory().add(pendingCase.copy())) {
                pendingCase = ItemStack.EMPTY;
                run.broadcast(s.player.getScoreboardName() + " 已接收 Alpha-1");
            }
        }
    }

    void keepCase(ItemStack stack) {
        if (!TerminalItems.isAlpha1Case(stack) || !run.id.equals(TerminalItems.serial(stack, TerminalItems.ALPHA1_RUN))) return;
        pendingCase = stack.copyWithCount(1);
        stack.setCount(0);
    }

    void handoff(ServerPlayer p) {
        var inv = p.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) keepCase(inv.getItem(i));
        keepCase(p.containerMenu.getCarried());
        for (int i = 1; i <= 4; i++) keepCase(p.inventoryMenu.getSlot(i).getItem());
        crouch.remove(p.getUUID());
        if (p.getUUID().equals(assistant)) assistant = null;
    }

    private boolean claimCase(TerminalCampaign.Seat s) {
        var player = s.player;
        if (!s.kit.alpha || issued || !s.equipped) return false;
        if (player.getInventory().getFreeSlot() < 0) return notice(player, "请腾出一格背包领取 Alpha-1");
        pendingCase = TerminalAccess.createAlpha1CaseForRun(level.getServer(), run.id);
        issued = true;
        transferIfPossible(s);
        updateModels();
        return true;
    }

    private static boolean notice(ServerPlayer p, String text) {
        p.displayClientMessage(Component.literal(text), true);
        return true;
    }

    private boolean canOpen(TerminalCampaign.Seat s) {
        if (step == Step.HEAVY) return true;
        if (s.player.hasEffect(net.minecraft.world.effect.MobEffects.DAMAGE_BOOST)) return true;
        if (assistant != null && !assistant.equals(s.id) && assistedUntil >= run.ticks
                && run.campaign.roster().stream().anyMatch(t -> t.standing() && t.id.equals(assistant)
                && near(t.player, "heavy", 3.25))) return true;
        assistant = s.id;
        assistedUntil = run.ticks + 100;
        notice(s.player, "使用 SZ-1、饮用力量药水或请队友在 5 秒内协助推门");
        return false;
    }

    private boolean waitingForGear() {
        return run.campaign.roster().stream().anyMatch(s -> s.standing() && !s.equipped);
    }

    boolean use(TerminalCampaign.Seat s, BlockPos clicked) {
        var p = s.player;
        if (!s.standing() || p.containerMenu != p.inventoryMenu || !run.campaign.active()) return false;
        if (run.ticks < lastUse.getOrDefault(s.id, -1)) return false;
        String k = goal();
        if (canCollect(s) && touches(p, "rations", clicked)) {
            if (!s.rations.collect(p)) return false;
            lastUse.put(s.id, run.ticks + 6);
            updateModels();
            return true;
        }
        if (reached(Step.LOADOUT) && !s.equipped && touches(p, "gear", clicked)) {
            lastUse.put(s.id, run.ticks + 6);
            p.stopUsingItem();
            s.rations.exchange(p, s.order);
            s.equipped = true;
            run.vision(s);
            if (s.kit.alpha) TerminalCampaign.tell(p, "在左侧木桌领取 Alpha-1，需一格背包");
            if (step == Step.LOADOUT && !waitingForGear()) {
                site.open(level, "armory_rear");
                next(Step.CARD);
            } else updateModels();
            return true;
        }
        if (s.equipped && !issued && s.kit.alpha && touches(p, "alpha1", clicked)) {
            lastUse.put(s.id, run.ticks + 8);
            return claimCase(s);
        }
        if (step == Step.CHARGE && touches(p, "heavy", clicked)) k = "heavy";
        if (step == Step.POWER || step == Step.TOOLS) {
            for (var panel : panels) if (touches(p, panel, clicked)) { k = panel; break; }
        }
        if (auto(step) || !touches(p, k, clicked)) return false;
        lastUse.put(s.id, run.ticks + 8);
        if (k.startsWith("ep")) {
            if (step == Step.TOOLS && level.random.nextInt(10) != 0) {
                run.penalty(s, 20);
                return notice(p, "强修失败 · 先拿工具包可安全维修");
            }
            site.panel(level, k, true);
            panels.remove(k);
            if (panels.isEmpty()) {
                site.open(level, "pump_gate");
                next(Step.DRAIN);
            } else updateModels();
            return true;
        }
        switch (step) {
            case KEY -> next(Step.UNLOCK);
            case UNLOCK -> {
                site.open(level, k);
                next(Step.LOADOUT);
            }
            case LOADOUT -> { return notice(p, "等待队友领取装备"); }
            case CARD -> next(Step.OFFICE);
            case OFFICE -> {
                site.open(level, k);
                next(Step.SAFE);
            }
            case CHARGE, HEAVY -> {
                if (!k.equals("heavy")) next(Step.HEAVY);
                else if (canOpen(s)) {
                    if (step == Step.HEAVY) {
                        level.playSound(null, site.point(k), SoundEvents.GENERIC_EXPLODE.value(), SoundSource.BLOCKS, 1, 1);
                        level.sendParticles(ParticleTypes.EXPLOSION, site.point(k).getX() + .5, site.point(k).getY() + 1,
                                site.point(k).getZ() + .5, 4, .4, .7, 1, 0);
                    }
                    site.open(level, "heavy");
                    next(Step.TOOLS);
                }
            }
            case TOOLS -> next(Step.POWER);
            case DRAIN -> {
                if (drainStart >= 0) return true;
                drainStart = run.ticks;
                site.pump(level, 0);
                updateModels();
            }
            case PIER -> {
                site.openGrilles(level);
                next(Step.YARD);
            }
            case EVAC -> {
                site.open(level, k);
                depart = run.ticks + site.boardingTicks;
                run.broadcast("§c检票口已开启 · 请全员登船");
                next(Step.RAMP);
            }
            default -> { return false; }
        }
        return true;
    }

    void tick() {
        if (timeLeft() <= 0) {
            run.campaign.finish(false, false, boarding() ? "未能及时登船" : "行动超时");
            return;
        }
        if (step == Step.LOADOUT && !waitingForGear()) {
            site.open(level, "armory_rear");
            next(Step.CARD);
        }
        if (drainStart >= 0) {
            int age = run.ticks - drainStart;
            if (age <= 48 && age > 0) site.pump(level, age);
            if (age >= 48) {
                drainStart = -1;
                next(Step.PIER);
            }
        }
        if (run.ticks % 10 == 0) updateModels();
        boolean allAboard = true;
        int survivors = 0;
        for (var s : run.campaign.roster()) {
            if (s.fallen) continue;
            if (!s.standing()) { allAboard = false; continue; }
            survivors++;
            transferIfPossible(s);
            var p = s.player;
            if (!site.aboard(p.position())) allAboard = false;
            if (step == Step.SAFE && near(p, "second", 4)) next(Step.CHARGE);
            if (step == Step.YARD && near(p, "fork", 12)) next(Step.EVAC);
            boolean atRamp = step == Step.RAMP && (near(p, "ramp", 6) || site.aboard(p.position()));
            if ((atRamp || step == Step.BOARD) && refused()) {
                run.campaign.finish(false, false, TerminalGuard.Response.REFUSE.notice);
                return;
            }
            if (atRamp) next(Step.BOARD);
            boolean personalPickup = !s.equipped && reached(Step.LOADOUT)
                    || !issued && s.kit.alpha && s.equipped && near(p, "alpha1", 3.25);
            if (p.isShiftKeyDown() && !p.isUsingItem() && (personalPickup || !auto(step) && !boarding())) {
                int held = crouch.merge(s.id, 1, Integer::sum);
                if (held % 15 == 0) use(s, null);
            } else crouch.remove(s.id);
        }
        if (step == Step.BOARD && survivors > 0 && allAboard)
            run.campaign.finish(true, false, "撤离结束");
    }

    void clear() {
        models.values().forEach(Display.ItemDisplay::discard);
        models.clear();
    }
}
