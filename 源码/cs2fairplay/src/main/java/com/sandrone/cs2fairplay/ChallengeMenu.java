package com.sandrone.cs2fairplay;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;

/** Vanilla 3-row chest GUI for challenge perk picks and active skill triggers (no client mod required). */
final class ChallengeMenu extends ChestMenu {
    private static final int ROWS = 3;
    private static final int SIZE = ROWS * 9;
    private final Consumer<Integer> onSlotClick;

    private ChallengeMenu(int id, Inventory playerInventory, Container container, Consumer<Integer> onSlotClick) {
        super(MenuType.GENERIC_9x3, id, playerInventory, container, ROWS);
        this.onSlotClick = onSlotClick;
    }

    @Override
    public void clicked(int slotId, int button, ClickType clickType, Player player) {
        if (slotId >= 0 && slotId < SIZE && player instanceof ServerPlayer) {
            onSlotClick.accept(slotId);
        }
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        return ItemStack.EMPTY;
    }

    private static ItemStack icon(Item item, String title, boolean glint, String... lines) {
        var stack = new ItemStack(item);
        stack.set(DataComponents.CUSTOM_NAME, Component.literal(title));
        if (glint) stack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        if (lines.length > 0) {
            var lore = new ArrayList<Component>(lines.length);
            for (String line : lines) lore.add(Component.literal(line));
            stack.set(DataComponents.LORE, new ItemLore(lore));
        }
        return stack;
    }

    static void openPerks(ServerPlayer player, ChallengePerks perks) {
        List<ChallengePerks.Perk> options = perks.pendingOptions();
        if (options.isEmpty()) return;
        var container = new SimpleContainer(SIZE);
        var filler = icon(Items.GRAY_STAINED_GLASS_PANE, " ", false);
        for (int i = 0; i < SIZE; i++) container.setItem(i, filler.copy());

        int[] slots = switch (options.size()) {
            case 1 -> new int[]{13};
            case 2 -> new int[]{12, 14};
            default -> new int[]{11, 13, 15};
        };
        for (int i = 0; i < options.size(); i++) {
            var perk = options.get(i);
            int currentRank = perks.level(perk);
            int nextRank = currentRank + 1;
            boolean upgrade = currentRank > 0;
            String title = (upgrade ? "§e升级 · " : "§b新选 · ") + perk.name + " " + nextRank + "/" + perk.cap();
            String currentLine = upgrade ? "§7当前效果: " + perk.effectText(currentRank) : "§7尚未持有该强化";
            String nextLine = "§a选择后: " + perk.effectText(nextRank);
            container.setItem(slots[i], icon(iconFor(perk), title, upgrade, currentLine, nextLine, "§f点击选择此强化"));
        }

        var ownedLines = new ArrayList<String>();
        perks.ownedLevels().forEach((perk, rank) -> ownedLines.add(
                (rank == perk.cap() ? "§a" : "§b") + perk.label(rank)));
        if (ownedLines.isEmpty()) ownedLines.add("§7暂无已持有强化");
        container.setItem(22, icon(Items.BOOK, "§6当前已持有强化 (" + perks.ownedLevels().size() + ")",
                false, ownedLines.toArray(String[]::new)));

        player.openMenu(new SimpleMenuProvider(
                (id, inv, p) -> new ChallengeMenu(id, inv, container, slot -> {
                    for (int i = 0; i < slots.length; i++) {
                        if (slot == slots[i]) {
                            ChallengeMode.pickFromMenu(player, i + 1);
                            return;
                        }
                    }
                }),
                Component.literal("§6选择本局强化（点击领取）")));
    }

    static void openSkills(ServerPlayer player, ChallengePerks perks) {
        var container = new SimpleContainer(SIZE);
        var filler = icon(Items.GRAY_STAINED_GLASS_PANE, " ", false);
        for (int i = 0; i < SIZE; i++) container.setItem(i, filler.copy());

        container.setItem(11, skillItem(perks, ChallengePerks.Perk.MEDKIT, perks.medkit, "§a随身急救",
                "立即恢复 " + perks.amount(ChallengePerks.Perk.MEDKIT) + " HP"));
        container.setItem(13, skillItem(perks, ChallengePerks.Perk.BARRIER, perks.barrier, "§b集体屏障",
                "为全队行动中队员增加 " + perks.amount(ChallengePerks.Perk.BARRIER) + " 点护盾"));
        container.setItem(15, skillItem(perks, ChallengePerks.Perk.FREEZE, perks.freeze, "§3时间冻结",
                "冻结普通与特殊敌人 " + perks.amount(ChallengePerks.Perk.FREEZE) + " 秒"));

        player.openMenu(new SimpleMenuProvider(
                (id, inv, p) -> new ChallengeMenu(id, inv, container, slot -> {
                    String action = switch (slot) {
                        case 11 -> "heal";
                        case 13 -> "barrier";
                        case 15 -> "freeze";
                        default -> null;
                    };
                    if (action != null) {
                        player.closeContainer();
                        ChallengeMode.triggerSkillFromMenu(player, action);
                    }
                }),
                Component.literal("§b本波主动技能（点击释放）")));
    }

    private static ItemStack skillItem(ChallengePerks perks, ChallengePerks.Perk perk, boolean ready,
                                       String title, String effect) {
        if (!perks.has(perk)) {
            return icon(Items.BARRIER, "§8" + perk.name + "（未获得）", false, "§7需在强化池中选择此能力");
        }
        if (!ready) {
            return icon(Items.GRAY_DYE, "§7" + perk.name + "（本波已使用）", false, "§8下一波开始时自动重置");
        }
        return icon(iconFor(perk), title + " §a[可用]", true, "§f" + effect, "§e点击立即释放");
    }

    private static Item iconFor(ChallengePerks.Perk perk) {
        return switch (perk) {
            case HEALTH -> Items.GOLDEN_APPLE;
            case SPEED -> Items.FEATHER;
            case BONUS -> Items.GOLD_INGOT;
            case REGEN -> Items.GLISTERING_MELON_SLICE;
            case MEDIC -> Items.RED_DYE;
            case SHIELD -> Items.SHIELD;
            case LAST -> Items.TOTEM_OF_UNDYING;
            case LIFE -> Items.NETHER_STAR;
            case AURA -> Items.BEACON;
            case FREEZE -> Items.BLUE_ICE;
            case BRACE -> Items.ANVIL;
            case STEP -> Items.LEATHER_BOOTS;
            case JUMP -> Items.RABBIT_FOOT;
            case LANDING -> Items.HAY_BLOCK;
            case OPENING -> Items.TURTLE_HELMET;
            case RECHARGE -> Items.AMETHYST_SHARD;
            case RECOVERY -> Items.HONEY_BOTTLE;
            case GRIT -> Items.IRON_CHESTPLATE;
            case MEDKIT -> Items.POTION;
            case BARRIER -> Items.DIAMOND_CHESTPLATE;
            case STIPEND -> Items.EMERALD;
            case INTEREST -> Items.GOLD_BLOCK;
            case VITALITY -> Items.GOLDEN_CARROT;
            case RESCUE -> Items.HEART_OF_THE_SEA;
        };
    }
}
