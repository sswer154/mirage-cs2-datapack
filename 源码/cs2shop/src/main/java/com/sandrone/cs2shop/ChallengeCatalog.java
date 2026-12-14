package com.sandrone.cs2shop;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.regex.Pattern;

/** Only the item argument is read from a deathmatch function. Never run its commands or use its price. */
final class ChallengeCatalog {
    private static final List<Integer> SLOTS = List.of(10, 11, 12, 19, 20, 21, 28, 29, 30, 37, 38, 39, 14, 15);
    private static final Pattern DELIVERY = Pattern.compile(
            "execute store result score #shop_purchase cs2_counts run cs2shop buy_gun (primary|secondary) [0-9]+ (\\S.*)");
    interface Resources { String read(String path) throws IOException; }

    record Offer(String sku, int slot, int cost, int unlock, String source, String item) {
        boolean primary() { return sku.startsWith("A"); }
        boolean unlocked(int upcomingWave) { return upcomingWave >= unlock; }
    }

    static List<Offer> load(Resources resources) throws IOException {
        var rows = JsonParser.parseString(resources.read("challenge/shop.json")).getAsJsonObject().getAsJsonArray("stock");
        var offers = new ArrayList<Offer>();
        var sources = new HashSet<String>();
        var slots = new HashSet<Integer>();
        for (var element : rows) {
            var row = element.getAsJsonObject();
            int slot = row.get("slot").getAsBigDecimal().intValueExact();
            int index = SLOTS.indexOf(slot);
            String sku = row.get("sku").getAsString();
            String source = row.get("source").getAsString();
            int cost = row.get("cost").getAsBigDecimal().intValueExact();
            int unlock = row.get("unlock").getAsBigDecimal().intValueExact();
            if (index < 0 || !sku.equals(String.format(java.util.Locale.ROOT, index < 12 ? "A%02d" : "B%02d", index % 12 + 1))
                    || !slots.add(slot) || !sources.add(source) || !source.matches("[a-z0-9_]+") || cost <= 0 || unlock <= 0)
                throw new IllegalArgumentException("无效或重复的挑战商品 " + sku);
            var lines = resources.read("function/deathmatch/shop/items/" + source + ".mcfunction").lines()
                    .map(String::strip).filter(line -> !line.startsWith("#") && line.contains("cs2shop buy_gun ")).toList();
            if (lines.size() != 1) throw new IllegalArgumentException("发货模板不唯一 " + sku);
            var match = DELIVERY.matcher(lines.getFirst());
            if (!match.matches() || !match.group(1).equals(index < 12 ? "primary" : "secondary"))
                throw new IllegalArgumentException("发货模板不匹配 " + sku);
            offers.add(new Offer(sku, slot, cost, unlock, source, match.group(2)));
        }
        if (offers.size() != SLOTS.size()) throw new IllegalArgumentException("挑战商品未配齐");
        return List.copyOf(offers);
    }

    record Window(int session, int wave, int deadline) {
        // Unanimous readiness can only shorten this rest. Never accept a later or foreign window.
        boolean accepts(Window live, int now) {
            return live.session == session && live.wave == wave && live.deadline <= deadline && live.active(now);
        }

        boolean active(int now) { return session != 0 && wave > 0 && deadline - now > 0; }
    }

    static int balanceAfter(int balance, int refund, int price) {
        long result = (long) balance + refund - price;
        return result < 0 ? -1 : (int) Math.min(result, Integer.MAX_VALUE);
    }

    static boolean currentClick(int state, int layout, int request) {
        int age = (state - request) & 0x7fff;
        return request >= 0 && request <= 0x7fff && age < 0x4000 && age <= ((state - layout) & 0x7fff);
    }

    private ChallengeCatalog() {}
}
