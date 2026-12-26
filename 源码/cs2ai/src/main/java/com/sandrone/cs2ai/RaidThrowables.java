package com.sandrone.cs2ai;

import com.google.gson.JsonObject;
import com.sandrone.cs2grenade.GrenadeManager;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.random.RandomGenerator;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;

/** One allowance for the whole opening squad. Charge at generation, never on pickup or use. */
final class RaidThrowables {
    static final int WEDGE_STAGE = 5;
    static final String LOOSE_AMMO = "loose_58";

    record Limit(int damage, int tactical) {
        Limit {
            if (damage < 0 || tactical < 0) throw new IllegalArgumentException("Negative raid throwable limit");
        }
    }

    private static final List<Limit> DEFAULTS = List.of(
            new Limit(2, 3), new Limit(2, 3), new Limit(3, 4), new Limit(3, 4));

    static List<Limit> limits(JsonObject loadout) {
        if (!loadout.has("beforeWedge")) return DEFAULTS; // Older loadout overrides.
        if (!loadout.get("beforeWedge").isJsonObject()) throw new IllegalArgumentException("Invalid beforeWedge");
        var section = loadout.getAsJsonObject("beforeWedge");
        var damage = section.get("damage");
        var tactical = section.get("tactical");
        if (damage == null || !damage.isJsonArray() || damage.getAsJsonArray().size() != 4
                || tactical == null || !tactical.isJsonArray() || tactical.getAsJsonArray().size() != 4) {
            throw new IllegalArgumentException("Expected four beforeWedge limits for each category");
        }
        var result = new ArrayList<Limit>();
        for (int i = 0; i < 4; i++) result.add(new Limit(RaidRules.integer(damage.getAsJsonArray().get(i)),
                RaidRules.integer(tactical.getAsJsonArray().get(i))));
        return List.copyOf(result);
    }

    private enum Kind { DAMAGE, TACTICAL, OTHER }

    private static Kind kind(String id) {
        return switch (id) {
            case "he", "impact", "he_impact" -> Kind.DAMAGE;
            case "flash", "smoke", "teargas" -> Kind.TACTICAL;
            default -> Kind.OTHER;
        };
    }

    final Limit limit;
    private int damageLeft, tacticalLeft;
    private final Set<BlockPos> behindChain = new HashSet<>();

    RaidThrowables(Limit limit) {
        this.limit = limit;
        damageLeft = limit.damage();
        tacticalLeft = limit.tactical();
    }

    boolean locked(BlockPos pos, int stage) {
        return stage < WEDGE_STAGE && behindChain.contains(pos);
    }

    private record Drop(Map<Integer, String> contents, int slot, Kind kind) {}

    // Select from the actual rolls across the whole route, not the first barrels in JSON order.
    // Reserve opportunities for ordinary Black Fox loot. Never reroll a collectible or a full supply.
    void limitCaches(Map<RaidWorldPlan.Cache, Map<Integer, String>> stock, RandomGenerator random) {
        var candidates = new ArrayList<Drop>();
        stock.forEach((cache, contents) -> {
            if (cache.behindChain()) {
                behindChain.add(cache.pos());
                return;
            }
            contents.forEach((slot, id) -> {
                var kind = kind(id);
                if (kind != Kind.OTHER) candidates.add(new Drop(contents, slot, kind));
            });
        });
        Collections.shuffle(candidates, random);
        int damage = Math.min(1, damageLeft);
        int tactical = Math.min(2, tacticalLeft);
        for (var drop : candidates) {
            if (drop.kind == Kind.DAMAGE && damage > 0) {
                damage--;
                damageLeft--;
            } else if (drop.kind == Kind.TACTICAL && tactical > 0) {
                tactical--;
                tacticalLeft--;
            } else {
                drop.contents.remove(drop.slot);
                if (drop.contents.isEmpty()) drop.contents.put(drop.slot, LOOSE_AMMO);
            }
        }
    }

    // Called only for rolled loot from ordinary enemies in stage 1–4 zones.
    void limitDrops(ArrayDeque<ItemStack> stock) {
        for (var it = stock.iterator(); it.hasNext();) {
            var item = it.next();
            var id = GrenadeManager.utilityGrenadeId(item);
            if (id == null || !id.getNamespace().equals("cs2")) continue;
            int keep;
            switch (kind(id.getPath())) {
                case DAMAGE -> {
                    keep = Math.min(damageLeft, item.getCount());
                    damageLeft -= keep;
                }
                case TACTICAL -> {
                    keep = Math.min(tacticalLeft, item.getCount());
                    tacticalLeft -= keep;
                }
                default -> { continue; }
            }
            if (keep == 0) it.remove();
            else item.setCount(keep);
        }
    }
}
