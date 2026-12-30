package com.sandrone.cs2ai;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;

/** Read-only vanilla chest. No click is forwarded to vanilla inventory transfer or slot swapping. */
final class RaidKitMenu extends ChestMenu {
    private final ServerPlayer owner;
    // Only the public roster preview has no cart. A cart always belongs to an enrolled seat.
    private final RaidKit.Cart cart;
    private final int budget;
    static final int EXIT = 46, TEAM = 48, BACK = 49, JOIN = 42, LOBBY = 38, TICKET = 40;
    private String previewStatus;

    static void preview(ServerPlayer p) {
        p.openMenu(new net.minecraft.world.SimpleMenuProvider((id, inv, user) ->
                new RaidKitMenu(id, inv, p, null, 0), Component.literal("黑狐突袭  ·  小队预览")));
    }

    static boolean joinClick(int slot, int button, ClickType type) {
        return type == ClickType.PICKUP && slot == JOIN && button == 0;
    }

    // Include the cart selection in equality so a purchase by an unready player refreshes teammates too.
    record Seat(String name, boolean ready, boolean c4) {
        static Seat from(String name, RaidKit.Cart cart) {
            return new Seat(name, cart.ready, RaidKit.c4(cart));
        }
    }

    static String[] withBuyers(List<Seat> seats, String... description) {
        var lines = new ArrayList<>(List.of(description));
        for (var seat : seats) {
            if (seat.c4()) lines.add("§6C4 · §f" + seat.name() + (seat.ready() ? " §a已准备" : " §e配装中"));
        }
        if (lines.size() == description.length) lines.add("§c队内无人选购 C4");
        return lines.toArray(String[]::new);
    }

    private List<Seat> seats = List.of();
    private final List<Integer> bagSlots = new ArrayList<>();
    private boolean warned, ready, roster, bag;

    static List<Integer> purchasedSlots(RaidKit.Cart cart) {
        var list = new ArrayList<Integer>();
        for (int i = 0; i < RaidKit.SLOT_COUNT; i++) {
            var offer = RaidKit.offer(i);
            if (offer != null && cart.count(i) > 0 && offer.price() > 0) list.add(i);
        }
        return list;
    }

    private static String bagNote(int slot, int count) {
        if (slot < 18) return (slot < 16 ? "主武器" : "副武器") + " · 与基础盒共占 2 格";
        if (slot <= 21) return "出击时自动穿戴，不占背包格";
        if (slot <= 26) return "决定解锁格数，与护甲独立";
        if (slot == RaidKit.MASK_SLOT) return "出击时自动启用，不占头盔";
        if (slot == RaidKit.VISION_SLOT) return "默认关闭，不占头盔";
        if (slot == RaidKit.C4_SLOT) return "炸开锁链门 · 占 " + count + " 格";
        if (slot == 36 || slot == 37) return "并入随枪钻石盒，不额外占格";
        if (slot == RaidKit.REPAIR_SLOT) return "持续右键 10 秒修满全身护甲 · 占 " + count + " 格";
        return "消耗品入背包 · 占 " + count + " 格";
    }

    static String teamTitle(List<Seat> seats) {
        if (seats.isEmpty()) return "小队 0/4 · 等待加入";
        return "小队 " + seats.size() + "/4 · 已准备 " + seats.stream().filter(Seat::ready).count() + "/" + seats.size();
    }

    private void controls() {
        put(EXIT, new ItemStack(Items.OAK_DOOR), "§c退出小队", "§7退出战前准备，释放当前席位",
                "§7按 Esc 只关闭界面，仍在队内");
        put(TEAM, new ItemStack(Items.PLAYER_HEAD, Math.max(1, seats.size())), "§b" + teamTitle(seats),
                withBuyers(seats, roster ? "§7队友状态会实时更新" : "§e左键查看队友状态"));
    }

    private void drawRoster() {
        if (cart == null) {
            previewStatus = RaidLoop.lobbyStatus(owner);
            put(4, new ItemStack(Items.NETHER_STAR), "§b" + teamTitle(seats), "§f" + previewStatus,
                    "§7高难 · 1–4 人 · 限时 50 分钟", "§7仅查看不占位，加入后开始配装");
            put(LOBBY, new ItemStack(Items.ARROW), "§b返回战术撤离");
            put(31, new ItemStack(Items.WRITABLE_BOOK), "§b出击指南",
                    "§7选择装备，余款汇入小队。全员准备后出击。",
                    "§7靠近倒地队友，右键救援 20 秒。",
                    "§7第三阶段带绿色信号棒到 H 区撤离。");
            if (owner.server != null) {
                var info = TerminalAccess.summary(owner.server, owner.getUUID());
                drawTicket(info);
            }
            boolean full = seats.size() >= 4;
            put(JOIN, new ItemStack(full ? Items.BARRIER : Items.LIME_CONCRETE),
                    full ? "§c小队已满" : "§a加入小队", "§7" + previewStatus,
                    "§7确认加入后释放原大厅席位并放弃未提交的草稿");
        } else {
            put(4, new ItemStack(Items.NETHER_STAR), "§b" + teamTitle(seats), "§7每人预算 " + budget + " 分",
                    "§7人员变动后重新确认准备");
            put(BACK, new ItemStack(Items.ARROW), "§a返回", "保留当前配装和准备状态");
        }
        for (int i = 0; i < 4; i++) {
            int slot = 19 + i * 2;
            if (i >= seats.size()) {
                put(slot, new ItemStack(Items.GRAY_STAINED_GLASS_PANE), "§7空位");
                continue;
            }
            var s = seats.get(i);
            boolean showC4 = cart != null && s.c4(); // Keep equipment private in the public preview.
            var icon = new ItemStack(s.ready() ? Items.LIME_CONCRETE : Items.ORANGE_CONCRETE);
            if (showC4) icon.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
            put(slot, icon, "§f" + s.name() + (s.name().equals(owner.getScoreboardName()) ? " §b· 我" : "")
                            + (showC4 ? " §6[C4]" : ""),
                    s.ready() ? "§a已准备" : "§e配装中");
        }
    }

    private void drawTicket(net.minecraft.nbt.CompoundTag info) {
        if (info.getBoolean("Unavailable")) {
            put(TICKET, new ItemStack(Items.PAPER), "§6终点站 · 港口通行证", "§7" + info.getString("Message"));
            return;
        }
        int tickets = info.getInt("Tickets"), max = info.getInt("MaxTickets"), reserved = info.getInt("Reserved");
        long pts = info.getLong("ExchangePoints");
        int cost = info.getInt("ExchangeCost");
        String t = info.getBoolean("TidalCleared") ? "§a✓" : "§7○";
        String r = info.getBoolean("RainportCleared") ? "§a✓" : "§7○";
        String h = info.getBoolean("HuntCleared") ? "§a✓" : "§7○";
        var pass = new ItemStack(tickets > 0 ? Items.NAME_TAG : Items.PAPER);
        if (info.getBoolean("Alpha1Unlocked")) pass.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        put(TICKET, pass, "§6终点站 · 港口通行证 §e" + tickets + "/" + max
                        + (reserved > 0 ? " §7· 对局预扣 " + reserved : ""),
                "§7可兑换藏品积分 §f" + pts + " §7/ 单价 §e" + cost,
                "§7Alpha-1 罪证箱 " + info.getInt("ClearedCount") + "/3 · "
                        + t + " §f潮汐  " + r + " §f雨港  " + h + " §f猎场",
                tickets + reserved >= max ? "§e已达门票持有上限"
                        : pts >= cost ? "§a左键立即兑换 1 张门票" : "§7撤离带出收藏品攒够积分后可兑换");
    }

    RaidKitMenu(int id, Inventory inv, ServerPlayer owner, RaidKit.Cart cart, int budget) {
        super(MenuType.GENERIC_9x6, id, inv, new SimpleContainer(54), 6);
        this.owner = owner;
        this.cart = cart;
        this.budget = budget;
        if (cart != null) {
            try {
                if (RaidRecords.get(owner.server).firstVisit(owner.getUUID())) cart.guide = true;
            } catch (TerminalLedger.Unavailable ignored) {
                cart.guide = true;
            }
        }
        draw();
    }

    private void put(int slot, ItemStack stack, String title, String... lines) {
        stack.set(DataComponents.CUSTOM_NAME, Component.literal(title));
        stack.set(DataComponents.LORE, new ItemLore(Arrays.stream(lines).<Component>map(Component::literal).toList()));
        getContainer().setItem(slot, stack);
    }

    private ItemStack icon(int slot, RaidKit.Offer offer) {
        if (slot < 18) return RaidKit.gun(offer);
        if (slot >= 19 && slot <= 21) return RaidKit.armor(owner, slot, EquipmentSlot.CHEST);
        if (RaidKit.carriedSupply(slot)) return RaidKit.supply(offer.id().replace("cs2:", ""));
        return new ItemStack(switch (slot) {
            case 18 -> Items.ARMOR_STAND;
            case 23 -> Items.LEATHER;
            case 24 -> Items.CHEST;
            case 25 -> Items.BARREL;
            case 26 -> Items.ENDER_CHEST;
            case RaidKit.MASK_SLOT -> Items.TINTED_GLASS;
            case RaidKit.VISION_SLOT -> Items.SPYGLASS;
            default -> Items.DIAMOND;
        });
    }

    private String note(int slot) {
        if (slot < 18) return (slot < 16 ? "主武器" : "副武器") + " · 附 " + RaidKit.baseGroups() + " 组钻石盒备弹";
        if (slot < 22) return slot == 18 ? "不穿戴防具" : "含全套四件护甲，不影响背包容量；6 级甲附保护 I";
        if (slot < 27) return RaidKit.unlocked(owner) < 0 ? "未启用锁格，当前可用 36 格" : "固定解锁格数，与护甲独立";
        if (slot == RaidKit.MASK_SLOT) return "与夜视仪二选一 · 默认开启 · /cs2raid mask 切换";
        if (slot == RaidKit.VISION_SLOT) return "与防毒面具二选一 · 默认关闭";
        if (slot == RaidKit.C4_SLOT) return "炸开锁链门，前往 Wedge 战区";
        if (slot >= 29 && slot <= 33) {
            var limit = RaidKit.limit(Math.max(1, seats.size()));
            String group = slot <= 30 ? "伤害雷 " + limit.damage() : "战术弹 " + limit.tactical();
            return "占 1 格 · 锁链门前全队最多搜到" + group + " 枚，自购不计入";
        }
        if (slot < 36) return "每份占用 1 格";
        if (slot == RaidKit.REPAIR_SLOT) return "持续右键 10 秒修满全身护甲耐久 · 每份占用 1 格";
        return "先选对应武器，备弹并入随枪钻石盒";
    }

    private void draw() {
        getContainer().clearContent();
        seats = RaidLoop.seats();
        if (cart == null) {
            drawRoster();
            return;
        }
        warned = cart.warned;
        ready = cart.ready;
        controls();
        put(50, new ItemStack(Items.ARROW), "§b返回战术撤离", "§7保留配装与小队席位");
        if (roster) {
            drawRoster();
            return;
        }
        if (bag) {
            drawBag();
            return;
        }
        if (cart.guide) {
            put(4, new ItemStack(Items.NETHER_STAR), "§b破冰船 · 黑狐突袭", "§c高难 · 1–4 人 · 限时 50 分钟",
                    "§7悬停查看四步引导，本次预算 " + budget + " 分");
            for (var step : RaidGuide.steps()) put(step.slot(), new ItemStack(step.icon()), "§e" + step.title(),
                    "§f" + step.first(), "§7" + step.second());
            put(31, new ItemStack(Items.MAP), "§b撤离提示", "§7标准地图扣除全队 1500 分，留在 H 区 15 秒。",
                    "§7倒地或离开区域会中断。当局以提示为准。");
            put(45, new ItemStack(Items.ARROW), "§7跳过引导", "配装页可回看，也可使用 /cs2raid guide");
            put(49, new ItemStack(Items.CHEST), "§a返回战备配装", "不会自动准备或变更已选装备");
            return;
        }
        for (int i = 0; i < RaidKit.SLOT_COUNT; i++) {
            var offer = RaidKit.offer(i);
            if (offer == null) continue;
            if (i < 18 && !RaidKit.registered(offer)) {
                put(i, new ItemStack(Items.BARRIER), "§c" + offer.name(), "服务器缺少枪包或配件，暂不可选");
                continue;
            }
            if (i == RaidKit.VISION_SLOT && !RaidVisionWire.supported(owner)) {
                put(i, new ItemStack(Items.BARRIER), "§c夜视仪", "更新破冰船客户端模组后可选");
                continue;
            }
            var preview = icon(i, offer);
            int n = cart.count(i);
            if (n > 0) preview.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
            String prefix = n > 0 ? "§a✓ " : "§f";
            String[] tooltip = {"§7" + note(i), "§b已选 " + n + "   §7左键选择 · 右键撤回"};
            put(i, preview, prefix + offer.name() + "  §6" + offer.price() + " 分",
                    i == RaidKit.C4_SLOT ? withBuyers(seats, tooltip) : tooltip);
        }
        int cost = RaidKit.cost(cart), left = budget - cost;
        int used = RaidKit.used(cart), limit = RaidKit.capacity(owner, cart);
        String space = "已占格 " + used + " / 解锁格 " + limit;
        put(45, new ItemStack(Items.GOLD_INGOT), "§6预算 " + budget + "  ·  已花 " + cost,
                (left < 0 ? "§c超出 " + -left + " 分" : "§a留存 " + left + " 分并入全队行动积分池"),
                "§7停机坪撤离需要绿色信号棒和全队 1500 分");
        put(47, new ItemStack(Items.BOOK), "§b战备说明", "上两行选择主、副武器，第三行选择护甲和背包",
                "第四行选择道具，第五行购买同口径备弹与维修套件（限 4 份）", "左键加购，右键退回，重复选择武器将替换同类");
        put(49, new ItemStack(Items.CHEST), (used > limit ? "§c" : "§a") + space,
                "枪与基础盒各占一格，额外备弹并入盒内", "预留空间用于搜刮与任务物品", "§e左键查看已购入物品清单");
        put(51, new ItemStack(Items.WRITABLE_BOOK), "§b回看突袭引导", "预算、准备、救援和撤离", "/cs2raid guide");
        drawReadyButton(used, limit, left, space);
    }

    private void drawReadyButton(int used, int limit, int left, String space) {
        if (used > limit || left < 0) {
            put(53, new ItemStack(Items.RED_CONCRETE), "§c无法出击",
                    used > limit ? "§c格数不足，请升级背包或减少道具" : "§c超出预算，请减少装备", space);
        } else if (ready) {
            put(53, new ItemStack(Items.LIME_STAINED_GLASS_PANE), "§a已准备，等待全员确认", "改变配装将取消准备");
        } else if (warned) {
            put(53, new ItemStack(Items.TNT), "§c全队无 C4 · 再次点击继续出击",
                    "§c无法炸开锁链门进入 Wedge 与舰桥", "§e只能搜寻信号棒并花费留存积分在停机坪撤离");
        } else {
            put(53, new ItemStack(Items.LIME_CONCRETE), "§a确认准备 · 出击", space, "§6留存 " + left + " 分");
        }
    }

    private void drawBag() {
        bagSlots.clear();
        var bought = purchasedSlots(cart);
        int cell = 0;
        for (int offerSlot : bought) {
            if (cell >= 45) break;
            var offer = RaidKit.offer(offerSlot);
            int n = cart.count(offerSlot);
            var preview = icon(offerSlot, offer);
            preview.setCount(Math.min(n, Math.max(1, preview.getMaxStackSize())));
            preview.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
            put(cell, preview, "§a" + offer.name() + "  §b×" + n,
                    "§6小计 " + (offer.price() * n) + " 分 §7（单价 " + offer.price() + " 分）",
                    "§7" + bagNote(offerSlot, n),
                    "§7右键退回 1 件");
            bagSlots.add(offerSlot);
            cell++;
        }
        if (bagSlots.isEmpty()) {
            put(22, new ItemStack(Items.PAPER), "§7暂未购入任何战备",
                    "§7当前默认：无护甲 · 9 格基础背包",
                    "§7点击下方箭头返回配装页选购");
        }
        int cost = RaidKit.cost(cart), left = budget - cost;
        int used = RaidKit.used(cart), limit = RaidKit.capacity(owner, cart);
        String space = "已占格 " + used + " / 解锁格 " + limit;
        put(45, new ItemStack(Items.GOLD_INGOT), "§6预算 " + budget + "  ·  已花 " + cost,
                (left < 0 ? "§c超出 " + -left + " 分" : "§a留存 " + left + " 分并入全队行动积分池"),
                "§7已购入 " + bought.size() + " 种战备");
        put(47, new ItemStack(Items.CHEST), (used > limit ? "§c" : "§a") + space,
                "§7不含免费默认项（无护甲 / 9 格背包）",
                "§7右键任意已购物品可退回 1 件");
        put(BACK, new ItemStack(Items.ARROW), "§a返回战备配装", "保留当前配装和准备状态");
        drawReadyButton(used, limit, left, space);
    }

    @Override public void broadcastChanges() {
        if (owner != null && cart == null && owner.tickCount % 10 == 0) {
            if (!RaidLoop.staging()) {
                owner.closeContainer();
                owner.sendSystemMessage(Component.literal(RaidLoop.lobbyStatus(owner)));
                return;
            }
            if (!seats.equals(RaidLoop.seats()) || !RaidLoop.lobbyStatus(owner).equals(previewStatus)) draw();
        }
        if (cart != null && (cart.ready != ready || cart.warned != warned
                || owner.tickCount % 5 == 0 && !seats.equals(RaidLoop.seats()))) draw();
        super.broadcastChanges();
    }

    @Override public ItemStack quickMoveStack(Player player, int slot) { return ItemStack.EMPTY; }

    @Override public void clicked(int slot, int button, ClickType type, Player player) {
        if (player != owner || owner.containerMenu != this) return;
        if (cart == null) {
            if (joinClick(slot, button, type)) RaidLoop.joinFromPreview(owner);
            else if (type == ClickType.PICKUP && button == 0 && slot == TICKET) {
                TerminalCommands.exchange(owner);
                draw();
            } else if (type == ClickType.PICKUP && button == 0 && slot == LOBBY) {
                RaidOwnership.returnToExtractions(owner);
            }
            if (owner.containerMenu == this) sendAllDataToRemote();
            return;
        }
        if (type == ClickType.PICKUP && (button == 0 || button == 1)) {
            if (button == 0 && slot == 50) {
                RaidOwnership.returnToExtractions(owner);
                return;
            }
            if (button == 0 && slot == EXIT) {
                RaidLoop.leaveStaging(owner, cart);
                return;
            } else if (roster) {
                if (button == 0 && slot == BACK) roster = false;
            } else if (bag) {
                if (button == 0 && slot == BACK) {
                    bag = false;
                } else if (button == 0 && slot == TEAM) {
                    bag = false;
                    roster = true;
                } else if (button == 0 && slot == 53) {
                    RaidLoop.ready(owner);
                } else if (button == 1 && slot >= 0 && slot < bagSlots.size()) {
                    int offerSlot = bagSlots.get(slot);
                    int previous = cart.count(offerSlot);
                    cart.change(offerSlot, false, RaidKitAmmo.maxGroups());
                    if (cart.count(offerSlot) != previous) RaidLoop.changed(owner);
                }
            } else if (button == 0 && slot == TEAM) {
                roster = true;
            } else if (cart.guide) {
                if (button == 0 && (slot == 45 || slot == 49)) cart.guide = false;
            } else if (button == 0 && slot == BACK) {
                bag = true;
            } else if (slot == 51 && button == 0) {
                cart.guide = true;
            } else if (slot == 53 && button == 0) {
                RaidLoop.ready(owner);
            } else if (slot >= 0 && slot < RaidKit.SLOT_COUNT && RaidKit.offer(slot) != null) {
                if (slot == RaidKit.VISION_SLOT && button == 0 && !RaidVisionWire.supported(owner)) return;
                if (slot < 18 && button == 0 && !RaidKit.registered(RaidKit.offer(slot))) {
                    owner.sendSystemMessage(Component.literal("§c服务器缺少对应枪包或配件"));
                } else {
                    int previous = cart.count(slot);
                    cart.change(slot, button == 0, RaidKitAmmo.maxGroups());
                    if (cart.count(slot) != previous) RaidLoop.changed(owner);
                }
            }
        }
        if (owner.containerMenu == this) {
            draw();
            sendAllDataToRemote();
        }
    }
}
