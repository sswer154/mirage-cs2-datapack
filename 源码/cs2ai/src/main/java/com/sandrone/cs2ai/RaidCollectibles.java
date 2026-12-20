package com.sandrone.cs2ai;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.util.Unit;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.Rarity;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemLore;

/** Inert souvenirs. Only a successful personal extraction credits the local raid history. */
enum RaidCollectibles {
    LOW("collectible_low", 100, ChatFormatting.GREEN, Rarity.UNCOMMON),
    MEDIUM("collectible_medium", 300, ChatFormatting.AQUA, Rarity.RARE),
    HIGH("collectible_high", 800, ChatFormatting.LIGHT_PURPLE, Rarity.EPIC);

    private static final String KEY = "cs2ai_collectible";
    private static final String VARIANT = "cs2ai_collection_variant";
    private static final String RUN = "cs2ai_collection_run";
    private static final String SERIAL = "cs2ai_collection_serial";
    final String id;
    final int points;
    final ChatFormatting color;
    final Rarity rarity;

    RaidCollectibles(String id, int points, ChatFormatting color, Rarity rarity) {
        this.id = id;
        this.points = points;
        this.color = color;
        this.rarity = rarity;
    }

    // Keep the item registry lazy. Plans can be read before Minecraft bootstraps its items.
    enum Relic {
        RECORD(LOW, "record", Items.DISC_FRAGMENT_5, "旧航海唱片残片", "标签上写着「过北纬七十度时播放」。"),
        PORT_SEAL(LOW, "port_seal", Items.IRON_NUGGET, "旧港铅封", "编号 033，封线已被剪断。"),
        LUCKY_CHARM(LOW, "lucky_charm", Items.RABBIT_FOOT, "轮机长的兔脚", "绳结里还渗着机油。"),
        ANGLER(LOW, "angler", Items.ANGLER_POTTERY_SHERD, "渔村陶片", "鱼钩纹下刻着一座已淹没的港口。"),
        SCRAPER(LOW, "scraper", Items.FLINT, "磨损的刮冰片", "边缘刻了二十七道短线。"),
        SONAR(MEDIUM, "sonar", Items.ECHO_SHARD, "声呐晶片", "最后一道回波来自船底正下方。"),
        ICE_CORE(MEDIUM, "ice_core", Items.PRISMARINE_CRYSTALS, "冰芯样本", "冰层里封着几粒黑色火山灰。"),
        VISOR(MEDIUM, "visor", Items.SHULKER_SHELL, "深潜头盔面罩", "内侧贴着一张褪色的全家福。"),
        PROW(MEDIUM, "prow", Items.NETHERITE_SCRAP, "破冰艏装甲样块", "裂纹止于第二层铆钉。"),
        LENS(MEDIUM, "lens", Items.GHAST_TEAR, "灯塔棱镜", "透过棱镜能看见倒悬的灯塔。"),
        HEART(HIGH, "heart", Items.HEART_OF_THE_SEA, "船长的海洋之心", "背面的经纬度指向一片空海。"),
        AURORA(HIGH, "aurora", Items.DRAGON_BREATH, "极光观测瓶", "瓶塞上系着末班观测员的签名。"),
        CHART(HIGH, "chart", Items.TIDE_ARMOR_TRIM_SMITHING_TEMPLATE, "密航海图母版", "冰架下的航线只在斜光中显现。"),
        QUARTZ(HIGH, "quartz", Items.AMETHYST_SHARD, "极夜紫晶", "切面里映着极夜中最后一线暮光。"),
        KEEL(HIGH, "keel", Items.PRISMARINE_SHARD, "沉船玉雕", "玉雕上的船名与这艘破冰船相同。");

        final RaidCollectibles tier;
        final String key;
        final Item icon;
        final String label;
        final String story;

        Relic(RaidCollectibles tier, String key, Item icon, String label, String story) {
            this.tier = tier;
            this.key = key;
            this.icon = icon;
            this.label = label;
            this.story = story;
        }

        ItemStack create(UUID match) {
            var stack = new ItemStack(icon);
            stack.set(DataComponents.MAX_STACK_SIZE, 1);
            stack.set(DataComponents.HIDE_ADDITIONAL_TOOLTIP, Unit.INSTANCE);
            stack.set(DataComponents.ITEM_NAME, Component.literal(label).withStyle(tier.color));
            stack.set(DataComponents.RARITY, tier.rarity);
            stack.set(DataComponents.LORE, new ItemLore(List.of(
                    Component.literal(story).withStyle(ChatFormatting.GRAY),
                    Component.literal("个人撤离得分 +" + tier.points).withStyle(ChatFormatting.GOLD),
                    Component.literal("放入背包并在 H 区站立撤离 · 仅计战绩").withStyle(ChatFormatting.GRAY))));
            CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> {
                tag.putString(KEY, tier.id);
                tag.putString(VARIANT, key);
                tag.putUUID(RUN, match);
                tag.putUUID(SERIAL, UUID.randomUUID());
            });
            return stack;
        }

        static boolean matches(RaidCollectibles tier, String key, ItemStack stack) {
            for (var relic : values()) {
                if (relic.tier != tier || !stack.is(relic.icon)) continue;
                // The first three souvenirs predate the variant field.
                return relic.key.equals(key) || key.isEmpty() && (relic == RECORD || relic == SONAR || relic == HEART);
            }
            return false;
        }
    }

    /** One set of shuffled lists per raid. Only select a model after the normal loot roll. */
    static final class Stock {
        private final UUID match;
        private final Random random;
        private final EnumMap<RaidCollectibles, List<Relic>> remaining = new EnumMap<>(RaidCollectibles.class);
        private final EnumMap<RaidCollectibles, Relic> last = new EnumMap<>(RaidCollectibles.class);

        Stock(UUID match) {
            this.match = match;
            // Do not consume any rolls from the supply, rarity or slot RNG.
            this.random = new Random(match.getMostSignificantBits() ^ match.getLeastSignificantBits());
        }

        ItemStack next(RaidCollectibles tier) {
            var pool = remaining.computeIfAbsent(tier, ignored -> new ArrayList<>());
            if (pool.isEmpty()) {
                for (var relic : Relic.values()) if (relic.tier == tier) pool.add(relic);
                Collections.shuffle(pool, random);
                if (pool.size() > 1 && pool.getLast() == last.get(tier))
                    Collections.swap(pool, pool.size() - 1, random.nextInt(pool.size() - 1));
            }
            var selected = pool.removeLast();
            last.put(tier, selected);
            return selected.create(match);
        }
    }

    static RaidCollectibles tier(String id) {
        for (var tier : values()) if (tier.id.equals(id)) return tier;
        return null;
    }

    static boolean marked(ItemStack stack) {
        var data = stack.get(DataComponents.CUSTOM_DATA);
        return data != null && data.copyTag().contains(KEY);
    }

    record Tally(int count, int points) {
        static final Tally EMPTY = new Tally(0, 0);
    }

    // Only carried items count. Exclude the cursor, crafting slots and open containers.
    static Tally carried(Inventory inventory, int unlocked, UUID match, Set<UUID> credited) {
        int count = 0, points = 0;
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            if (slot >= unlocked && slot != Inventory.SLOT_OFFHAND) continue;
            var stack = inventory.getItem(slot);
            var data = stack.get(DataComponents.CUSTOM_DATA);
            if (data == null || stack.getCount() != 1 || stack.getMaxStackSize() != 1) continue;
            var tag = data.copyTag();
            if (!tag.hasUUID(RUN) || !match.equals(tag.getUUID(RUN)) || !tag.hasUUID(SERIAL)) continue;
            var tier = tier(tag.getString(KEY));
            if (tier == null || !Relic.matches(tier, tag.getString(VARIANT), stack)
                    || !credited.add(tag.getUUID(SERIAL))) continue;
            count++;
            points += tier.points;
        }
        return new Tally(count, points);
    }
}
