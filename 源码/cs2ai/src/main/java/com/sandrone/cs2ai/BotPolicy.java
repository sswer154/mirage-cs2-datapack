package com.sandrone.cs2ai;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.phys.Vec3;
import java.util.List;

/** Only a live expedition may install an author-defined policy. */
record BotPolicy(String identity, boolean patrol, boolean collect, String task, String phase, String guard) {
    static final BotPolicy DEFAULT = new BotPolicy("", true, true, "", "", "");
    static final List<String> IDENTITIES = List.of("", "scav", "raider", "pmc", "boss", "guard");
    static BotPolicy read(CompoundTag row) {
        String id = row.getString("identity");
        if (!IDENTITIES.contains(id) || row.isEmpty()) return DEFAULT;
        return new BotPolicy(id, option(row, "patrol", !id.equals("boss") && !id.equals("guard")),
                option(row, "collect", id.isEmpty() || id.equals("scav") || id.equals("pmc")),
                row.getString("task"), row.getString("phase"), row.getString("guard"));
    }
    private static boolean option(CompoundTag row, String key, boolean fallback) {
        return switch (row.getString(key)) { case "on" -> true; case "off" -> false; default -> fallback; };
    }
    static BotPolicy forBot(TrainingBot bot) {
        return bot.mode == TrainingBot.Mode.EXPEDITION ? bot.expeditionPolicy : DEFAULT;
    }
    boolean enabled(String current) { return phase.isEmpty() || phase.equals(current); }
    double leash() {
        return switch (identity) { case "guard" -> 3; case "raider" -> 5; case "pmc" -> 7; default -> 4; };
    }
    // Future demolition controller delegates transactions to the authoritative shop.
    interface Demolition {
        record Objective(String phase, String team, String site, Vec3 position, boolean carrying, boolean dropped) {}
        record Account(int balance, int income, int spent) {}
        record Offer(String id, int price) {}
        enum Task { CHOOSE_SITE, PICK_UP, CARRY, PLANT, GUARD, DEFUSE }
        Objective objective(TrainingBot bot);
        Task decide(TrainingBot bot, Objective objective);
        Account account(TrainingBot bot);
        List<Offer> offers(TrainingBot bot, Objective objective, Account budget, List<String> equipped);
        boolean buyOrReplace(TrainingBot bot, Offer offer);
        void settleRound(boolean sideSwap);
        void resetRound();
    }
}
