package com.sandrone.cs2ai;

import java.util.HashSet;
import java.util.Set;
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
        KEY("搜查遗体或外间桌面", null),
        UNLOCK("打开军械库内门", "gate"),
        LOADOUT("搜查个人装备柜", null),
        CARD("海运楼 · 搜索取款机上的武器箱", "card"),
        OFFICE("刷卡进入 D3", "gate"),
        SAFE("进入第二安全室", null),
        CHARGE("油库重门 · SZ-1、力量或双人推门", "charge"),
        HEAVY("在重门小门安放 SZ-1", "gate"),
        TOOLS("取得工具包", "toolset"),
        POWER("修复蓝色电箱", "panel"),
        DRAIN("泵站 · 启动排水", "pump"),
        PIER("搜索保险箱", "pier_key"),
        YARD("自选路线前往检票口", null),
        EVAC("开启撤离检票门", "evac"),
        RAMP("沿长码头前往 T9", null),
        BOARD("全员登上气垫船", null);
        final String label, art;
        Step(String label, String art) { this.label = label; this.art = art; }
    }

    private final TerminalRun run;
    private final TerminalSite site;
    private final ServerLevel level;
    private final String spareKey, charge;
    private final Map<UUID, String> lockers = new HashMap<>();
    private final TerminalProps props;
    private boolean meshOpen;
    private final List<String> panels;
    final TerminalSearch search;
    private final TerminalGates gates;
    private final Set<UUID> reading = new HashSet<>(), onDeck = new HashSet<>();
    private final Map<String, Display.ItemDisplay> models = new HashMap<>();
    private final Map<UUID, Integer> lastUse = new HashMap<>(), crouch = new HashMap<>();
    private final int totalPanels;
    private Step step = Step.KEY;
    private int drainStart = -1, drainedThrough, assistedUntil;
    private UUID assistant;
    private UUID caseSerial;
    private ItemStack pendingCase = ItemStack.EMPTY;

    TerminalMission(TerminalRun run) {
        this.run = run;
        site = run.site;
        level = run.level;
        props = new TerminalProps(run);
        spareKey = "key" + (1 + level.random.nextInt(3));
        charge = "sz" + (1 + level.random.nextInt(6));
        var free = new java.util.ArrayList<String>();
        for (int i = 1; i <= 10; i++) free.add("locker" + i);
        for (var member : run.campaign.roster())
            lockers.put(member.id, free.remove(level.random.nextInt(free.size())));
        panels = TerminalSearch.failures(run.campaign.size(), level.random::nextInt);
        totalPanels = panels.size();
        search = new TerminalSearch(site.groups, site.armoryCardPercent, level.random::nextInt);
        gates = new TerminalGates(run);
    }

    String locker(TerminalCampaign.Seat member) { return lockers.get(member.id); }

    Step step() { return step; }
    boolean reached(Step target) { return step.ordinal() >= target.ordinal(); }
    boolean preparing() { return gates.preparing(); }
    boolean boarding() { return gates.boarding(); }
    boolean refused() { return run.encounters.zones.guard.refused(); }
    int timeLeft() { return gates.timeLeft(); }

    private void next(Step target) {
        step = target;
        crouch.clear();
        run.broadcast("§b" + target.label);
        updateModels();
    }

    String goal() {
        return switch (step) {
            case KEY -> "body";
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
            case YARD -> "evac";
            case EVAC -> "evac";
            case RAMP -> "ramp";
            case BOARD -> "exit";
        };
    }

    private String personal(TerminalCampaign.Seat member) {
        if (canCollectAid(member) && near(member.player, "aid", 3)) return "aid";
        if (canCollect(member) && near(member.player, "rations", 3)) return "rations";
        if (reached(Step.LOADOUT) && !member.equipped) return locker(member);
        if (step == Step.TOOLS) return List.of("kit", "kit2", "kit3").stream().min(
                java.util.Comparator.comparingDouble(k -> site.feet(k).distanceToSqr(member.player.position()))).orElseThrow();
        if (caseSerial == null && member.kit.alpha && member.equipped && (step == Step.CARD || step == Step.OFFICE)
                && near(member.player, "alpha1", 9)) return "alpha1";
        return goal();
    }

    private boolean canCollect(TerminalCampaign.Seat seat) {
        return !seat.fallen && !seat.equipped && !seat.rations.claimed();
    }

    private boolean canCollectAid(TerminalCampaign.Seat seat) {
        return !seat.fallen && !seat.equipped && !seat.rations.aidClaimed();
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
        if (step == Step.BOARD && near(player, "exit", 12)) {
            return site.aboard(player.position()) ? "§e" + clock + "  §a已登船 · 留在绿框内等待撤离"
                    : "§c" + clock + "  §f未登船 · 进入甲板绿框";
        }
        if (gates.armed()) return "§c" + clock + "  SZ-1 起爆倒计时 " + gates.fuseSeconds() + " 秒 · 撤至掩体";
        if (s.rations.nextFullNotice > run.ticks && !player.canEat(false)) return "§e" + clock + "  §f饥饿值已满";
        var desk = TerminalBriefing.desk(site, player, null);
        if (desk != null) {
            boolean fault = (step == Step.POWER || step == Step.TOOLS) && panels.contains("ep1");
            return "§e" + clock + "  §f" + TerminalBriefing.hint(desk, fault, step == Step.POWER);
        }
        if (step == Step.KEY && preparing() && !k.equals("rations") && !k.equals("aid"))
            return "§e" + clock + "  §f整备补给 · " + ((TerminalGates.READY - run.ticks + 19) / 20) + " 秒后放行";
        if (step == Step.LOADOUT && s.equipped && !search.hasCard() && near(player, "card", 3.25))
            return "§e" + clock + "  §f搜查取款机上的武器箱 · 右键或潜行";
        if (search.canSearch(player, null))
            return "§e" + clock + "  §f搜取黑狐门禁卡 · 右键地面或潜行";
        if (step == Step.KEY && !k.equals("rations") && !k.equals("aid"))
            return "§e" + clock + "  §f" + step.label + " · 右键或潜行";
        if (k.startsWith("locker")) return "§e" + clock + "  §f搜查领装室铁柜 · 右键或潜行";
        if (step == Step.LOADOUT && s.equipped && k.equals("gear")) {
            String label = waitingForGear() ? "等待队友领装" : "装备已领取";
            return "§e" + clock + "  §f" + label + (s.rations.pending() ? " · 补给待入包" : "");
        }
        if (reached(Step.CHARGE) && !meshOpen && near(player, "mesh", 3))
            return "§e" + clock + "  §f拆开铁网 · 右键或潜行";
        String label = switch (k) {
            case "rations" -> "领取桌上口粮";
            case "heavy" -> step == Step.CHARGE ? "推开油库重门" : Step.HEAVY.label;
            case "alpha1" -> "携带 Alpha-1";
            case "aid" -> "领取急救物资";
            default -> step.label;
        };
        if (s.equipped && step == Step.POWER) label = "维修 " + TerminalBriefing.location(k)
                + " " + (totalPanels - panels.size()) + "/" + totalPanels;
        if (s.equipped && step == Step.DRAIN && drainStart >= 0) label = "排水中";

        var delta = site.feet(k).subtract(player.position());
        int d = (int) Math.ceil(delta.length());
        int angle = Math.floorMod((int) Math.round((Math.toDegrees(Math.atan2(-delta.x, delta.z))
                - player.getYRot()) / 45), 8);
        String dir = "↑↗→↘↓↙←↖".substring(angle, angle + 1);
        String tip = dir + " " + d + "m";
        if (d <= 3 && (!auto(step) || !k.equals(goal())) && drainStart < 0)
            tip = k.startsWith("ep") ? "右键红灯" : "右键或潜行";
        if (d <= 1 && auto(step)) tip = "";
        if (s.rations.pending()) tip += " · 补给待入包";
        if (!pendingCase.isEmpty() && s.equipped) tip = "腾出一格接收证据箱";
        return (boarding() ? "§c" : "§e") + clock + "  §f" + label + "  §b" + tip;
    }

    private boolean near(ServerPlayer p, String target, double distance) {
        return p.level() == level && p.position().distanceToSqr(site.feet(target)) <= distance * distance;
    }

    private boolean touches(ServerPlayer player, String k, BlockPos hit) {
        if (k.equals("heavy") && step == Step.CHARGE && hit != null)
            return gates.nearGate(player) && TerminalGates.push(site.point(k), hit);
        if (!near(player, k, 3.25)) return false;
        var target = site.point(k);
        if (k.startsWith("locker") && !TerminalGates.facesLocker(site, k, player.position())) return false;
        if (hit != null) {
            if ((k.equals("body") || k.equals("key1") || k.equals("key2")) && hit.equals(target.below())) return true;
            if (k.equals("mesh")) return site.meshPanel(hit);
            if (k.equals("d3")) return TerminalGates.reader(site, hit);
            if (k.equals("card")) return TerminalGates.leaf(target, hit) || TerminalGates.leaf(target.west(), hit);
            if (k.equals("heavy") || k.equals("armory_lock") || k.equals("evac") || k.startsWith("locker")
                    || k.startsWith("ep")) return TerminalGates.leaf(target, hit);
            return hit.getX() == target.getX() && hit.getZ() == target.getZ()
                    && hit.getY() >= target.getY() && hit.getY() <= target.getY() + 2;
        }
        if (k.startsWith("locker") && !near(player, k, 1.2)) return false;
        var end = site.feet(k).add(0, 1, 0);
        return level.clip(new ClipContext(player.getEyePosition(), end, ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, player)).getType() == HitResult.Type.MISS;
    }

    void begin() {
        for (int i = 1; i <= 10; i++) site.panel(level, "ep" + i, !panels.contains("ep" + i));
        updateModels();
    }

    private void updateModels() {
        props.tick();
        var targets = new LinkedHashMap<String, String>();
        if (step == Step.KEY) {
            for (String k : List.of("body", spareKey)) {
                var pos = site.point(k);
                for (var s : run.campaign.roster()) if (s.standing() && near(s.player, k, 8))
                    level.sendParticles(s.player, ParticleTypes.END_ROD, false, pos.getX() + .5,
                            pos.getY() + (k.equals("key3") ? 1.14 : .63), pos.getZ() + .5,
                            1, .025, .025, .025, 0);
            }
        }
        if (search.drop() != null) targets.put("pocket", "card");
        if (step == Step.LOADOUT && !search.hasCard()
                && run.campaign.roster().stream().anyMatch(s -> s.standing() && s.equipped))
            targets.put("card", "card");
        if (step == Step.TOOLS) {
            targets.put("kit2", "toolset");
            targets.put("kit3", "toolset");
        }
        if (step.art != null && drainStart < 0 && !gates.armed()) targets.put(goal(), step.art);
        if (step == Step.CHARGE) targets.put("heavy", "gate");
        if (step == Step.POWER) panels.forEach(k -> targets.put(k, "panel"));
        for (var member : run.campaign.roster()) {
            if (canCollectAid(member)) targets.put("aid", "medkit");
            if (canCollect(member)) targets.put("rations", "rations");
            if (member.fallen || !reached(Step.LOADOUT)) continue;

            if (caseSerial == null && member.kit.alpha && member.equipped) targets.put("alpha1", "alpha1");
        }
        models.entrySet().removeIf(e -> {
            if (targets.containsKey(e.getKey()) && e.getValue().isAlive()) return false;
            e.getValue().discard();
            return true;
        });
        targets.forEach((k, art) -> {
            boolean pocket = k.equals("pocket");
            var p = pocket ? search.drop() : site.point(k);
            if (run.campaign.roster().stream().noneMatch(s -> s.standing()
                    && s.player.position().distanceToSqr(p.getCenter()) <= 60 * 60)) return;
            if (!level.hasChunkAt(p)) return;
            if (!models.containsKey(k)) {
                var model = new Display.ItemDisplay(EntityType.ITEM_DISPLAY, level) {
                    @Override public boolean shouldBeSaved() { return false; }
                };
                Vec3 origin = pocket ? search.sprite() : switch (art) {
                    case "gate", "panel", "pump", "evac" -> site.feet(k).add(0, 1.35, 0);
                    // Above the safe instead of the narrow standing cell in front of its dial.
                    case "pier_key" -> Vec3.atBottomCenterOf(p).add(.12, 1.91, 0);
                    case "card" -> Vec3.atBottomCenterOf(p).add(-.5, 1.92, 0);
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
                    if (s.standing() && (!k.equals("rations") || canCollect(s))
                            && (!k.equals("aid") || canCollectAid(s)) && s.player.position().distanceToSqr(p.getCenter()) <= 16 * 16)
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
        if (!TerminalItems.matchesAlpha1Case(stack, run.id, caseSerial)) return;
        pendingCase = stack.copyWithCount(1);
        stack.setCount(0);
    }

    void handoff(ServerPlayer p) {
        var inv = p.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) keepCase(inv.getItem(i));
        keepCase(p.containerMenu.getCarried());
        for (int i = 1; i <= 4; i++) keepCase(p.inventoryMenu.getSlot(i).getItem());
        crouch.remove(p.getUUID());
        reading.remove(p.getUUID());
        onDeck.remove(p.getUUID());
        if (p.getUUID().equals(assistant)) assistant = null;
    }

    private boolean claimCase(TerminalCampaign.Seat s) {
        var player = s.player;
        if (!s.kit.alpha || caseSerial != null || !s.equipped) return false;
        if (player.getInventory().getFreeSlot() < 0) return notice(player, "请腾出一格背包领取 Alpha-1");
        pendingCase = TerminalAccess.createAlpha1CaseForRun(level.getServer(), run.id);
        caseSerial = TerminalItems.serial(pendingCase, TerminalItems.ALPHA1_SERIAL);
        transferIfPossible(s);
        updateModels();
        return true;
    }

    private static boolean notice(ServerPlayer p, String text) {
        p.displayClientMessage(Component.literal(text), true);
        return true;
    }

    private boolean canOpen(TerminalCampaign.Seat s) {
        if (s.player.hasEffect(net.minecraft.world.effect.MobEffects.DAMAGE_BOOST)) return true;
        if (assistant != null && !assistant.equals(s.id) && assistedUntil >= run.ticks
                && run.campaign.roster().stream().anyMatch(t -> t.standing() && t.id.equals(assistant)
                && gates.nearGate(t.player))) return true;
        assistant = s.id;
        assistedUntil = run.ticks + 100;
        notice(s.player, "使用 SZ-1、饮用力量药水或请队友在 5 秒内协助推门");
        return false;
    }

    private boolean waitingForGear() {
        return run.campaign.roster().stream().anyMatch(s -> s.standing() && !s.equipped);
    }

    private void afterLoadout() {
        next(search.hasCard() ? Step.OFFICE : Step.CARD);
    }

    private void card() {
        search.collect();
        if (step == Step.CARD) next(Step.OFFICE);
        else {
            run.broadcast("已取得门禁卡 · 领装后可直接前往 D3");
            updateModels();
        }
    }

    private void fuelOpen() {
        assistant = null;
        site.open(level, "pump_gate");
        next(Step.TOOLS);
    }

    private boolean manualDoor(ServerPlayer p, BlockPos hit) {
        if (hit == null || p.getEyePosition().distanceToSqr(hit.getCenter()) > 4.5 * 4.5) return false;
        if (gates.reopen(p, hit)) return true;
        if (reached(Step.LOADOUT) && TerminalGates.leaf(site.point("armory_lock"), hit)
                || reached(Step.SAFE) && site.innerDoor(hit)) {
            site.toggle(level, hit);
            return true;
        }
        return false;
    }

    boolean use(TerminalCampaign.Seat s, BlockPos clicked) {
        var p = s.player;
        if (!s.standing() || p.containerMenu != p.inventoryMenu || !run.campaign.active()) return false;
        if (run.ticks < lastUse.getOrDefault(s.id, -1)) return false;
        if (p.level() != level) return false;
        if (manualDoor(p, clicked)) {
            lastUse.put(s.id, run.ticks + 6);
            return true;
        }
        var desk = TerminalBriefing.desk(site, p, clicked);
        if (desk != null) {
            TerminalBriefing.read(p, desk, panels);
            lastUse.put(s.id, run.ticks + 8);
            if (p.isShiftKeyDown()) reading.add(s.id);
            return true;
        }
        if (search.canSearch(p, clicked) || step == Step.LOADOUT && s.equipped && !search.hasCard()
                && touches(p, "card", clicked)) {
            lastUse.put(s.id, run.ticks + 8);
            card();
            return true;
        }
        if (clicked != null && !reached(Step.OFFICE) && touches(p, "d3", clicked))
            return notice(p, search.hasCard() ? "等待队友领装" : "需要黑狐门禁卡");
        String k = goal();
        if (canCollectAid(s) && touches(p, "aid", clicked)) {
            if (!s.rations.collectAid(p)) return false;
            lastUse.put(s.id, run.ticks + 6);
            updateModels();
            return true;
        }
        if (canCollect(s) && touches(p, "rations", clicked)) {
            if (!s.rations.collect(p)) return false;
            lastUse.put(s.id, run.ticks + 6);
            updateModels();
            return true;
        }
        if (preparing()) return false;
        if (step == Step.KEY && touches(p, spareKey, clicked)) k = spareKey;
        if (reached(Step.LOADOUT) && !s.equipped && touches(p, locker(s), clicked)) {
            lastUse.put(s.id, run.ticks + 6);
            p.stopUsingItem();
            s.rations.exchange(p, s.order);
            s.equipped = true;
            run.vision(s);
            if (s.kit.alpha) TerminalCampaign.tell(p, "在窗边木桌领取 Alpha-1，需一格背包");
            if (step == Step.LOADOUT && !waitingForGear()) afterLoadout();
            else updateModels();
            return true;
        }
        if (s.equipped && caseSerial == null && s.kit.alpha && touches(p, "alpha1", clicked)) {
            lastUse.put(s.id, run.ticks + 8);
            return claimCase(s);
        }
        if (reached(Step.CHARGE) && !meshOpen && touches(p, "mesh", clicked)) {
            meshOpen = true;
            site.release(level, "mesh");
            level.playSound(null, site.point("mesh"), SoundEvents.IRON_DOOR_OPEN, SoundSource.BLOCKS, 1, .8f);
            return true;
        }
        if (gates.armed()) return false;
        if (step == Step.CHARGE && touches(p, "heavy", clicked)) k = "heavy";
        if (step == Step.TOOLS) {
            if (touches(p, "kit2", clicked)) k = "kit2";
            else if (touches(p, "kit3", clicked)) k = "kit3";
        }
        if (step == Step.POWER || step == Step.TOOLS) {
            // EP01 and the reading desk share a wall. Never infer an attempt
            // to repair from a loose proximity check around the pump room.
            String fault = null;
            for (var panel : panels) {
                if (clicked == null && (!near(p, panel, 1.25) || reading.contains(s.id))) continue;
                if (touches(p, panel, clicked)) { fault = panel; break; }
            }
            if (fault != null) k = fault;
            else if (step == Step.POWER) return false;
        }
        // "gear" anchors the display only. Searching the wrong spot must not
        // consume the next locker interaction or report nonexistent teammates.
        if (step == Step.LOADOUT || auto(step) || !touches(p, k, clicked)) return false;
        lastUse.put(s.id, run.ticks + 8);
        if (k.startsWith("ep")) {
            if (step == Step.TOOLS && level.random.nextInt(10) != 0) {
                lastUse.put(s.id, run.ticks + 50);
                // An injured arm briefly slows work without killing a full-health player.
                if (p.getHealth() > 1) run.penalty(s, Math.min(4f, p.getHealth() - 1));
                p.addEffect(new net.minecraft.world.effect.MobEffectInstance(
                        net.minecraft.world.effect.MobEffects.DIG_SLOWDOWN, 100, 1, false, false));
                return notice(p, "手臂受伤 · 使用工具包维修");
            }
            site.panel(level, k, true);
            panels.remove(k);
            if (panels.isEmpty()) {
                next(Step.DRAIN);
            } else updateModels();
            return true;
        }
        switch (step) {
            case KEY -> next(Step.UNLOCK);
            case UNLOCK -> {
                site.unlockArmory(level);
                level.playSound(null, site.point(k), SoundEvents.IRON_DOOR_OPEN, SoundSource.BLOCKS, 1, 1);
                next(Step.LOADOUT);
            }
            case CARD -> card();
            case OFFICE -> {
                if (!search.hasCard()) return notice(p, "需要黑狐门禁卡");
                site.open(level, k);
                next(Step.SAFE);
            }
            case HEAVY -> gates.plant();
            case CHARGE -> {
                if (!k.equals("heavy")) next(Step.HEAVY);
                else if (canOpen(s)) {
                    site.open(level, "heavy");
                    fuelOpen();
                }
            }
            case TOOLS -> next(Step.POWER);
            case DRAIN -> {
                if (drainStart >= 0) return true;
                drainStart = run.ticks;
                drainedThrough = 0;
                site.pump(level, 0);
                updateModels();
            }
            case PIER -> {
                site.openGrilles(level);
                next(Step.YARD);
            }
            case EVAC -> {
                gates.admit();
                next(Step.RAMP);
            }
            default -> { return false; }
        }
        return true;
    }

    void tick() {
        if (!boarding() && timeLeft() <= 0) {
            run.campaign.finish(false, false, "行动超时");
            return;
        }
        gates.dispatch();
        if (gates.detonate()) fuelOpen();
        gates.checkpoint();
        if (step == Step.LOADOUT && !waitingForGear()) afterLoadout();
        if (drainStart >= 0) {
            drainedThrough = TerminalGates.drainThrough(drainedThrough, run.ticks - drainStart,
                    age -> site.pump(level, age));
            if (drainedThrough == TerminalGates.DRAIN_TICKS) {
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
            boolean aboard = boarding() && site.aboard(p.position());
            if (!aboard) allAboard = false;
            if (step == Step.SAFE && near(p, "second", 4)) next(Step.CHARGE);
            // Any of the seven sally gates leads to an eligible yard approach.
            if (step == Step.YARD && (site.zone(p.blockPosition()) >= 8 || near(p, "evac", 8))) next(Step.EVAC);
            boolean atRamp = step == Step.RAMP && (site.dock(p.position()) || aboard);
            if ((atRamp || step == Step.BOARD) && refused()) {
                run.campaign.finish(false, false, TerminalGuard.Response.REFUSE.notice);
                return;
            }
            if (atRamp) next(Step.BOARD);
            if (aboard ? onDeck.add(s.id) : onDeck.remove(s.id)) notice(p, status(p));
            if (!p.isShiftKeyDown()) reading.remove(s.id);
            boolean personalPickup = !s.equipped && reached(Step.LOADOUT)
                    || caseSerial == null && s.kit.alpha && s.equipped && near(p, "alpha1", 3.25);
            if (p.isShiftKeyDown() && !p.isUsingItem() && !reading.contains(s.id)
                    && (personalPickup || !auto(step) || TerminalBriefing.desk(site, p, null) != null)) {
                int held = crouch.merge(s.id, 1, Integer::sum);
                if (held % 15 == 0) use(s, null);
            } else crouch.remove(s.id);
        }
        if (boarding() && timeLeft() <= 0) {
            boolean success = step == Step.BOARD && survivors > 0 && allAboard && !refused();
            run.campaign.finish(success, false, success ? "撤离结束" : "未能及时登船");
        }
    }

    void clear() {
        models.values().forEach(Display.ItemDisplay::discard);
        models.clear();
        props.clear();
    }
}
