package com.sandrone.cs2ai;

import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

/** Verify Terminal tickets, captain cabin ticket guarantees, point exchange, Alpha-1 unlocks and escrow refunds. */
public final class TerminalProgressionRegression {
    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
    }

    private static void ticketCapAndPersistence() {
        var data = new TerminalProgression();
        var a = UUID.randomUUID();
        var b = UUID.randomUUID();
        for (int i = 0; i < 4; i++) {
            var match = UUID.randomUUID();
            check(data.grantIcebreakerTicket(a, match) == TerminalProgression.TicketGrant.GRANTED, "grant " + i);
            check(data.grantIcebreakerTicket(a, match) == TerminalProgression.TicketGrant.DUPLICATE_MATCH, "dedupe match");
        }
        check(data.tickets(a) == 4, "four tickets after four matches");
        var fifth = UUID.randomUUID();
        check(data.grantIcebreakerTicket(a, fifth) == TerminalProgression.TicketGrant.GRANTED, "grant fifth");
        check(data.tickets(a) == 5, "cap at 5");
        var sixth = UUID.randomUUID();
        check(data.grantIcebreakerTicket(a, sixth) == TerminalProgression.TicketGrant.ALREADY_AT_CAP, "at cap reported");
        check(data.grantIcebreakerTicket(b, sixth) == TerminalProgression.TicketGrant.GRANTED, "teammate unaffected");
        check(data.tickets(a) == 5 && data.tickets(b) == 1, "cap does not overflow or block teammate");

        var reloaded = TerminalProgression.load(data.save(new CompoundTag(), null));
        check(reloaded.tickets(a) == 5 && reloaded.tickets(b) == 1, "ticket persistence round-trip");
        check(reloaded.grantIcebreakerTicket(a, fifth) == TerminalProgression.TicketGrant.DUPLICATE_MATCH,
                "dedupe persisted across restart");
        reloaded.setTickets(a, 99);
        check(reloaded.tickets(a) == 5, "admin set clamps upper bound");
        reloaded.setTickets(a, -3);
        check(reloaded.tickets(a) == 0, "admin set clamps lower bound");
    }

    private static void captainCabinTicketAndPlayerBox() throws Exception {
        var base = JsonParser.parseString(Files.readString(
                Path.of("../../数据包/cs2_bomb_datapack/data/cs2/icebreaker/raid_v3.json"))).getAsJsonObject();
        var loot = JsonParser.parseString(Files.readString(
                Path.of("../../数据包/cs2_bomb_datapack/data/cs2/icebreaker/loot.json"))).getAsJsonObject();
        check(TerminalAccess.parseExchangeCost(loot) == 1500, "shipped loot.json exchange cost");
        var customLoot = loot.deepCopy();
        customLoot.addProperty("ticketExchangePoints", 2000);
        check(TerminalAccess.parseExchangeCost(customLoot) == 2000, "custom exchange cost");
        customLoot.addProperty("ticketExchangePoints", 10);
        check(TerminalAccess.parseExchangeCost(customLoot) == TerminalProgression.MIN_EXCHANGE_COST, "min exchange cost");

        for (int invalid = 0; invalid < 3; invalid++) {
            var altered = base.deepCopy();
            var rows = altered.getAsJsonArray("loot");
            var config = loot.deepCopy();
            if (invalid == 0) rows.get(rows.size() - 1).getAsJsonObject().remove("id");
            if (invalid == 1) rows.get(0).getAsJsonObject().addProperty("id", "cache_33");
            if (invalid == 2) config.addProperty("maxRolls", 27);
            try {
                RaidWorldPlan.parse(altered, config).withCabin(altered, p -> true).requireCaptainCache();
                throw new AssertionError("invalid captain plan accepted " + invalid);
            } catch (IllegalArgumentException expected) {
                check(expected.getMessage().contains("船长室"), "explain invalid captain plan");
            }
        }
        var noCollectibles = loot.deepCopy();
        var odds = noCollectibles.getAsJsonObject("collectibles").getAsJsonObject("captain");
        for (var key : List.of("low", "medium", "high")) odds.addProperty(key, 0);
        var plain = base.deepCopy();
        RaidWorldPlan.parse(plain, noCollectibles).withCabin(plain, p -> true).requireCaptainCache();
        var plan = RaidWorldPlan.parse(base, loot).withCabin(base, p -> true);
        plan.requireCaptainCache();
        var cabinCount = plan.caches().stream().filter(RaidWorldPlan.Cache::captainSite).count();
        check(cabinCount == 1, "exactly one captain cache receives guaranteed ticket");

        var stock = plan.stock(new Random(2026), new RaidThrowables(new RaidThrowables.Limit(3, 4)));
        var cabinEntry = stock.entrySet().stream()
                .filter(e -> e.getKey().captainSite()).findFirst().orElseThrow();
        var occupied = cabinEntry.getValue();
        int freeSlot = TerminalItems.captainTicketSlot(occupied, new Random(42));
        check(freeSlot >= 0 && freeSlot < 27 && !occupied.containsKey(freeSlot), "ticket chooses unused slot");

        var match = UUID.randomUUID();
        var ticket = TerminalItems.createRaidTicket(match);
        var alpha1 = TerminalItems.createAlpha1Case(match);
        var issued = TerminalItems.serial(ticket, TerminalItems.TICKET_SERIAL);
        var seal = TerminalItems.serial(alpha1, TerminalItems.ALPHA1_SERIAL);
        check(TerminalItems.isRaidTicket(ticket) && !TerminalItems.isAlpha1Case(ticket)
                && TerminalItems.matchesRaidTicket(ticket, match, issued)
                && !TerminalItems.matchesRaidTicket(ticket, UUID.randomUUID(), issued)
                && !TerminalItems.matchesRaidTicket(ticket, match, UUID.randomUUID())
                && !TerminalItems.matchesRaidTicket(new ItemStack(Items.NAME_TAG), match, issued), "ticket matching");
        check(TerminalItems.isAlpha1Case(alpha1) && !TerminalItems.isRaidTicket(alpha1)
                && TerminalItems.matchesAlpha1Case(alpha1, match, seal)
                && !TerminalItems.matchesAlpha1Case(alpha1, match, UUID.randomUUID())
                && !TerminalItems.matchesAlpha1Case(alpha1, UUID.randomUUID(), seal), "alpha1 matching");
        check(RaidLoop.token(ticket).isEmpty() && RaidLoop.token(alpha1).isEmpty(), "separate from ship gate tokens");

        var bag = new Inventory(null);
        bag.setItem(10, ticket);
        check(!TerminalItems.hasValidRaidTicket(bag, 9, match, issued), "locked slot excluded");
        check(TerminalItems.hasValidRaidTicket(bag, 11, match, issued), "unlocked slot counts");
        bag.setItem(10, alpha1);
        check(!TerminalItems.hasValidAlpha1Case(bag, 9, match, seal), "locked case excluded");
        check(TerminalItems.hasValidAlpha1Case(bag, 11, match, seal), "unlocked case counts");
        bag.setItem(10, ticket.copyWithCount(2));
        check(!TerminalItems.hasValidRaidTicket(bag, 11, match, issued), "invalid stack count rejected");
        bag.setItem(10, ItemStack.EMPTY);
        for (int slot = Inventory.INVENTORY_SIZE; slot < bag.getContainerSize(); slot++) {
            bag.setItem(slot, ticket);
            check(TerminalItems.hasValidRaidTicket(bag, 41, match, issued) == (slot == Inventory.SLOT_OFFHAND),
                    "offhand counts, armor excluded for ticket " + slot);
            bag.setItem(slot, alpha1);
            check(TerminalItems.hasValidAlpha1Case(bag, 41, match, seal) == (slot == Inventory.SLOT_OFFHAND),
                    "offhand counts, armor excluded for case " + slot);
            bag.setItem(slot, ItemStack.EMPTY);
        }

        var grid = new net.minecraft.world.SimpleContainer(4);
        var menu = net.minecraft.world.inventory.ChestMenu.oneRow(1, bag);
        for (int slot = 0; slot < 4; slot++) {
            grid.setItem(slot, alpha1.copy());
            var pos = PlayerItemSlot.find(bag, 9, grid, menu,
                    stack -> TerminalItems.matchesAlpha1Case(stack, match, seal));
            check(pos != null && pos.stack() == grid.getItem(slot), "personal grid " + slot);
            pos.clear();
            check(grid.isEmpty(), "remove from exact input");
        }
        menu.getSlot(0).set(ticket.copy());
        check(PlayerItemSlot.find(bag, 9, grid, menu, TerminalItems::isRaidTicket) == null,
                "an open chest is not carried inventory");
        menu.setCarried(ticket.copy());
        var held = PlayerItemSlot.find(bag, 9, grid, menu,
                stack -> TerminalItems.matchesRaidTicket(stack, match, issued));
        check(held != null && held.stack() == menu.getCarried(), "active cursor");
        held.clear();
        check(menu.getCarried().isEmpty() && menu.getSlot(0).hasItem(), "only cursor cleared");

        var rules = new RaidRules(base, 0);
        var gear = List.of(new ItemStack(Items.BREAD), ticket, alpha1);
        var box = new CorpseLoot.PlayerBox(rules, "Tester", Vec3.ZERO, gear);
        var ordered = new java.util.ArrayList<ItemStack>();
        box.forEach(ordered::add);
        check(ordered.size() == 3
                && TerminalItems.isRaidTicket(ordered.get(0))
                && TerminalItems.isAlpha1Case(ordered.get(1))
                && ordered.get(2).is(Items.BREAD), "terminal mission items placed first in PlayerBox");
    }

    private static void pointsExchangeSeparatedFromLifetime() {
        var player = UUID.randomUUID();
        var records = new RaidRecords();
        var legacyMatch = UUID.randomUUID();
        records.record(player, new RaidRecords.Result(legacyMatch, "3.1-doors", 1, 7, 1000,
                "撤离", true, true, true, 0, 0, 0, 1, 1, new RaidCollectibles.Tally(2, 1600)));

        var data = new TerminalProgression();
        long legacy = records.history(player).getLong("CollectionPoints");
        data.syncLegacyPoints(player, legacy);
        data.syncLegacyPoints(player, legacy);
        check(data.exchangePoints(player) == 1600, "legacy points synced exactly once");

        var newMatch = UUID.randomUUID();
        check(data.addExchangePoints(player, newMatch, 1500), "new haul added to spendable balance");
        check(!data.addExchangePoints(player, newMatch, 1500), "duplicate haul ignored");
        check(data.exchangePoints(player) == 3100, "balance is 3100");

        var bought = data.recordExchange(player, 1500);
        check(bought.success() && bought.tickets() == 1 && bought.exchangePoints() == 1600, "exchange 1");
        check(records.history(player).getLong("CollectionPoints") == 1600, "lifetime history untouched");

        var tooExpensive = data.recordExchange(player, 2000);
        check(!tooExpensive.success() && tooExpensive.code() == TerminalProgression.ExchangeCode.INSUFFICIENT_POINTS
                && data.exchangePoints(player) == 1600 && data.tickets(player) == 1, "insufficient points rejected");

        data.setTickets(player, 5);
        var capped = data.recordExchange(player, 1500);
        check(!capped.success() && capped.code() == TerminalProgression.ExchangeCode.AT_CAP
                && data.exchangePoints(player) == 1600 && data.tickets(player) == 5, "cap blocks exchange without spending");
    }

    private static void alpha1UnlocksAndSquadEscrow() {
        var data = new TerminalProgression();
        var p1 = UUID.randomUUID();
        var p2 = UUID.randomUUID();
        var p3 = UUID.randomUUID();
        var p4 = UUID.randomUUID();

        check(!data.alpha1Unlocked(p1), "locked initially");
        check(data.recordHardPlusClear(p1, "tidal"), "tidal recorded");
        check(!data.recordHardPlusClear(p1, "tidal"), "tidal idempotent");
        check(!data.alpha1Unlocked(p1), "1/3 still locked");
        check(data.recordHardPlusClear(p1, "rainport"), "rainport recorded");
        check(!data.alpha1Unlocked(p1), "2/3 still locked");
        check(data.recordHardPlusClear(p1, "hunt"), "hunt recorded");
        check(data.alpha1Unlocked(p1), "3/3 unlocked");

        data.setTickets(p1, 2);
        data.setTickets(p2, 2);
        data.setTickets(p3, 2);
        data.setTickets(p4, 2);

        // Squad size bounds (1-3)
        check(!data.preflight(List.of()).ok(), "empty squad rejected");
        check(!data.preflight(List.of(
                new TerminalAccess.SquadMember(p1, "P1", false),
                new TerminalAccess.SquadMember(p2, "P2", false),
                new TerminalAccess.SquadMember(p3, "P3", false),
                new TerminalAccess.SquadMember(p4, "P4", false))).ok(), "4-player squad rejected");

        // Missing ticket blocks launch and names player without charging others
        data.setTickets(p3, 0);
        var missing = data.preflight(List.of(
                new TerminalAccess.SquadMember(p1, "P1", false),
                new TerminalAccess.SquadMember(p2, "P2", false),
                new TerminalAccess.SquadMember(p3, "MissingGuy", false)));
        check(!missing.ok() && missing.missingTicketMembers().equals(List.of(p3))
                && missing.errors().stream().anyMatch(e -> e.contains("MissingGuy")), "missing ticket names player");
        check(data.tickets(p1) == 2 && data.tickets(p2) == 2, "no partial deduction on rejection");

        // Locked player cannot request Alpha-1
        data.setTickets(p3, 2);
        var lockedReq = data.preflight(List.of(
                new TerminalAccess.SquadMember(p2, "LockedGuy", true)));
        check(!lockedReq.ok() && lockedReq.errors().stream().anyMatch(e -> e.contains("LockedGuy")),
                "locked member cannot opt into Alpha-1");

        // Option A deduction + truth ending settlement
        var runTruth = UUID.randomUUID();
        var squad = List.of(
                new TerminalAccess.SquadMember(p1, "P1", true),
                new TerminalAccess.SquadMember(p2, "P2", false),
                new TerminalAccess.SquadMember(p3, "P3", false));
        var handle = data.beginRun(runTruth, squad);
        check(handle.truthRoute() && handle.alpha1Carriers().equals(List.of(p1)), "truth route enabled");
        check(data.tickets(p1) == 1 && data.tickets(p2) == 1 && data.tickets(p3) == 1, "option A deducts 1 each");
        check(data.pendingEscrowCount() == 1, "escrow tracked");

        data.issueCase(runTruth, UUID.randomUUID());
        rejected(() -> data.issueCase(runTruth, UUID.randomUUID()), "second case");
        var truthResult = data.settleRun(runTruth, true, List.of(p1, p2), true);
        check(truthResult.ending() == TerminalAccess.ExtractionEnding.SAVIOR_TRUTH
                && truthResult.alpha1Extracted()
                && truthResult.extractedMembers().equals(List.of(p1, p2)), "savior truth ending");
        check(data.settleRun(runTruth, false, List.of(), false).equals(truthResult), "duplicate settle returns receipt");
        check(data.readProfile(p1).truthClears == 1 && data.readProfile(p2).truthClears == 1
                && data.readProfile(p3).truthClears == 0 && data.pendingEscrowCount() == 0, "truth stats committed");

        // Normal escape when case is left behind + failure keeps unlock
        var runNormal = UUID.randomUUID();
        data.beginRun(runNormal, List.of(new TerminalAccess.SquadMember(p1, "P1", true)));
        var normalResult = data.settleRun(runNormal, true, List.of(p1), true);
        check(normalResult.ending() == TerminalAccess.ExtractionEnding.NORMAL_ESCAPE
                && data.readProfile(p1).normalClears == 1 && data.tickets(p1) == 0, "normal escape consumes ticket");

        // Failure consumes ticket and retains Alpha-1 unlock
        data.setTickets(p1, 1);
        var runFail = UUID.randomUUID();
        data.beginRun(runFail, List.of(new TerminalAccess.SquadMember(p1, "P1", true)));
        var failResult = data.settleRun(runFail, false, List.of(), false);
        check(failResult.ending() == TerminalAccess.ExtractionEnding.FAILED
                && data.tickets(p1) == 0 && data.alpha1Unlocked(p1), "failure retains Alpha-1 unlock");

        // Crash restart auto-refund
        data.setTickets(p1, 1);
        data.setTickets(p2, 2);
        var crashRun = UUID.randomUUID();
        data.beginRun(crashRun, List.of(
                new TerminalAccess.SquadMember(p1, "P1", false),
                new TerminalAccess.SquadMember(p2, "P2", false)));
        check(data.tickets(p1) == 0 && data.tickets(p2) == 1, "deducted before crash");
        var restarted = TerminalProgression.load(data.save(new CompoundTag(), null));
        var refunds = restarted.refundAllEscrows();
        check(refunds.size() == 1 && restarted.tickets(p1) == 1 && restarted.tickets(p2) == 2
                && restarted.pendingEscrowCount() == 0, "restart refunds interrupted run");

        // Admin revoke / grant
        restarted.setClearFlag(p1, "hunt", false);
        check(!restarted.alpha1Unlocked(p1), "admin revoke works");
        restarted.setClearFlag(p1, "all", true);
        check(restarted.alpha1Unlocked(p1), "admin grant all works");
    }

    private static void rejected(Runnable work, String what) {
        try {
            work.run();
            throw new AssertionError("accepted " + what);
        } catch (IllegalStateException expected) {
            check(expected.getMessage() != null, what);
        }
    }

    private static void reservedAndReceipts() {
        var data = new TerminalProgression();
        var player = UUID.randomUUID();
        var member = new TerminalAccess.SquadMember(player, "P", false);
        var squad = List.of(member);
        var run = UUID.randomUUID();
        data.setTickets(player, 5);
        data.addPointsManual(player, 3000);
        data.beginRun(run, squad);
        check(data.reserved(player) == 1 && data.tickets(player) == 4, "one reserved");
        check(!data.recordExchange(player, 1500).success() && data.exchangePoints(player) == 3000, "no overspend");
        check(data.setTickets(player, 5) == 4 && data.giveTickets(player, 5) == 4, "admin honors refund room");
        check(data.grantIcebreakerTicket(player, UUID.randomUUID()) == TerminalProgression.TicketGrant.ALREADY_AT_CAP,
                "squad award respects escrow");
        rejected(() -> data.beginRun(UUID.randomUUID(), squad), "overlapping player");
        check(!data.preflight(List.of(member, member)).ok(), "duplicate member");
        var saved = data.save(new CompoundTag(), null);
        var restart = TerminalProgression.load(saved);
        check(restart.refundAllEscrows().size() == 1 && restart.tickets(player) == 5, "refund once");
        check(restart.abortAndRefundRun(run) == null, "repeat refund");
        rejected(() -> restart.beginRun(run, squad), "reuse refunded run");
        check(restart.readProfile(player).terminalRuns == 1, "no duplicate run stats");
        var done = UUID.randomUUID();
        restart.beginRun(done, squad);
        var outcome = restart.settleRun(done, true, List.of(player, player, UUID.randomUUID()), false);
        var request = UUID.randomUUID();
        var order = restart.recordExchange(player, 1500, request);
        check(order.success(), "spend released slot");
        var next = TerminalProgression.load(restart.save(new CompoundTag(), null));
        rejected(() -> next.beginRun(done, squad), "reuse settled run");
        rejected(() -> next.beginRun(run, squad), "reuse refunded run after restart");
        check(next.settleRun(done, false, List.of(), false).equals(outcome)
                && next.readProfile(player).normalClears == 1, "outcome survives restart");
        next.takeTickets(player, 1);
        check(next.recordExchange(player, 1500, request).equals(order)
                && next.exchangePoints(player) == 1500 && next.tickets(player) == 4, "purchase replay after restart");

        // Legacy ledger already allowed a sixth ticket. Never silently drop the refund.
        saved.getList("Players", 10).getCompound(0).putInt("Tickets", 5);
        var legacy = TerminalProgression.load(saved);
        legacy.refundAllEscrows();
        check(legacy.tickets(player) == 5 && legacy.readProfile(player).deferredReturns == 1, "carry old debt");
        legacy.beginRun(done, squad);
        legacy.settleRun(done, false, List.of(), false);
        check(legacy.tickets(player) == 5 && legacy.readProfile(player).deferredReturns == 0, "release old debt");
    }

    public static void main(String[] args) throws Exception {
        RaidDoorRegression.bootstrap();
        ticketCapAndPersistence();
        captainCabinTicketAndPlayerBox();
        pointsExchangeSeparatedFromLifetime();
        alpha1UnlocksAndSquadEscrow();
        reservedAndReceipts();
        TerminalLedgerRegression.verify();
        System.out.println("TerminalProgressionRegression PASS (captain ticket, slots, Alpha-1, reservation, replay, recovery, paired history)");
    }
}
