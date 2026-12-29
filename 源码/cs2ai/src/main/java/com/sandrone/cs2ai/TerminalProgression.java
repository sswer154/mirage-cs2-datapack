package com.sandrone.cs2ai;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

/** Authoritative per-UUID Terminal tickets, spendable exchange balance, Alpha-1 unlocks and run escrow. */
final class TerminalProgression extends SavedData {
    static final String STORAGE_KEY = "cs2_terminal_progression";
    static final int MAX_TICKETS = 5;
    static final int MIN_SQUAD = 1;
    static final int MAX_SQUAD = 3;
    static final int DEFAULT_EXCHANGE_COST = 1500;
    static final int MIN_EXCHANGE_COST = 100;
    static final int MAX_SETTLED_MATCHES = 64;

    enum TicketGrant { GRANTED, ALREADY_AT_CAP, DUPLICATE_MATCH }
    enum ExchangeCode { OK, AT_CAP, INSUFFICIENT_POINTS }

    record ExchangeResult(ExchangeCode code, int tickets, long exchangePoints, int cost) {
        boolean success() { return code == ExchangeCode.OK; }
    }

    record RefundReport(UUID runId, List<UUID> refundedMembers) {}

    record ActiveEscrow(UUID runId, List<UUID> members, boolean truthRoute,
                        List<UUID> alpha1Carriers, long startedAtMs) {
        CompoundTag save() {
            var tag = new CompoundTag();
            tag.putUUID("RunId", runId);
            tag.putBoolean("TruthRoute", truthRoute);
            tag.putLong("StartedAt", startedAtMs);
            tag.put("Members", writeUuids(members));
            tag.put("Alpha1Carriers", writeUuids(alpha1Carriers));
            return tag;
        }

        static ActiveEscrow load(CompoundTag tag) {
            if (!tag.hasUUID("RunId")) return null;
            return new ActiveEscrow(
                    tag.getUUID("RunId"),
                    List.copyOf(readUuids(tag.getList("Members", Tag.TAG_INT_ARRAY))),
                    tag.getBoolean("TruthRoute"),
                    List.copyOf(readUuids(tag.getList("Alpha1Carriers", Tag.TAG_INT_ARRAY))),
                    tag.getLong("StartedAt"));
        }
    }

    static final class Profile {
        int tickets;
        long exchangePoints;
        boolean legacySynced;
        boolean tidalCleared;
        boolean rainportCleared;
        boolean huntCleared;
        int normalClears;
        int truthClears;
        int terminalRuns;
        final Deque<UUID> settledTickets = new ArrayDeque<>();
        final Deque<UUID> settledPoints = new ArrayDeque<>();

        boolean alpha1Unlocked() { return tidalCleared && rainportCleared && huntCleared; }

        int clearedCount() {
            return (tidalCleared ? 1 : 0) + (rainportCleared ? 1 : 0) + (huntCleared ? 1 : 0);
        }

        CompoundTag save(UUID id) {
            var row = new CompoundTag();
            row.putUUID("Player", id);
            row.putInt("Tickets", Math.clamp(tickets, 0, MAX_TICKETS));
            row.putLong("ExchangePoints", Math.max(0L, exchangePoints));
            row.putBoolean("LegacySynced", legacySynced);
            row.putBoolean("TidalCleared", tidalCleared);
            row.putBoolean("RainportCleared", rainportCleared);
            row.putBoolean("HuntCleared", huntCleared);
            row.putInt("NormalClears", normalClears);
            row.putInt("TruthClears", truthClears);
            row.putInt("TerminalRuns", terminalRuns);
            row.put("SettledTickets", writeUuids(settledTickets));
            row.put("SettledPoints", writeUuids(settledPoints));
            return row;
        }

        static Profile load(CompoundTag row) {
            var p = new Profile();
            p.tickets = Math.clamp(row.getInt("Tickets"), 0, MAX_TICKETS);
            p.exchangePoints = Math.max(0L, row.getLong("ExchangePoints"));
            p.legacySynced = row.getBoolean("LegacySynced");
            p.tidalCleared = row.getBoolean("TidalCleared");
            p.rainportCleared = row.getBoolean("RainportCleared");
            p.huntCleared = row.getBoolean("HuntCleared");
            p.normalClears = Math.max(0, row.getInt("NormalClears"));
            p.truthClears = Math.max(0, row.getInt("TruthClears"));
            p.terminalRuns = Math.max(0, row.getInt("TerminalRuns"));
            p.settledTickets.addAll(readUuids(row.getList("SettledTickets", Tag.TAG_INT_ARRAY)));
            p.settledPoints.addAll(readUuids(row.getList("SettledPoints", Tag.TAG_INT_ARRAY)));
            return p;
        }
    }

    private final Map<UUID, Profile> profiles = new HashMap<>();
    private final Map<UUID, ActiveEscrow> escrows = new LinkedHashMap<>();

    static TerminalProgression get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(
                new SavedData.Factory<>(TerminalProgression::new, (root, provider) -> load(root)),
                STORAGE_KEY);
    }

    static TerminalProgression load(CompoundTag root) {
        var data = new TerminalProgression();
        for (var tag : root.getList("Players", Tag.TAG_COMPOUND)) {
            var row = (CompoundTag) tag;
            if (row.hasUUID("Player")) data.profiles.put(row.getUUID("Player"), Profile.load(row));
        }
        for (var tag : root.getList("Escrows", Tag.TAG_COMPOUND)) {
            var escrow = ActiveEscrow.load((CompoundTag) tag);
            if (escrow != null) data.escrows.put(escrow.runId, escrow);
        }
        return data;
    }

    @Override public CompoundTag save(CompoundTag root, HolderLookup.Provider provider) {
        var players = new ListTag();
        profiles.forEach((id, profile) -> players.add(profile.save(id)));
        root.put("Players", players);
        var active = new ListTag();
        escrows.values().forEach(e -> active.add(e.save()));
        root.put("Escrows", active);
        return root;
    }

    private Profile profile(UUID id) {
        return profiles.computeIfAbsent(id, ignored -> new Profile());
    }

    private static ListTag writeUuids(Collection<UUID> ids) {
        var list = new ListTag();
        for (var id : ids) list.add(NbtUtils.createUUID(id));
        return list;
    }

    private static List<UUID> readUuids(ListTag list) {
        var out = new ArrayList<UUID>(list.size());
        for (var tag : list) out.add(NbtUtils.loadUUID(tag));
        return out;
    }

    private static void remember(Deque<UUID> queue, UUID value) {
        queue.addLast(value);
        while (queue.size() > MAX_SETTLED_MATCHES) queue.removeFirst();
    }

    void syncLegacyPoints(UUID id, long legacyLifetimePoints) {
        var p = profile(id);
        if (p.legacySynced) return;
        p.exchangePoints = Math.max(0L, p.exchangePoints + Math.max(0L, legacyLifetimePoints));
        p.legacySynced = true;
        setDirty();
    }

    boolean addExchangePoints(UUID id, UUID match, int delta) {
        if (delta <= 0 || match == null) return false;
        var p = profile(id);
        if (p.settledPoints.contains(match)) return false;
        p.exchangePoints += delta;
        remember(p.settledPoints, match);
        setDirty();
        return true;
    }

    void addPointsManual(UUID id, long delta) {
        if (delta == 0) return;
        var p = profile(id);
        p.exchangePoints = Math.max(0L, p.exchangePoints + delta);
        setDirty();
    }

    TicketGrant grantIcebreakerTicket(UUID id, UUID match) {
        if (match == null) return TicketGrant.DUPLICATE_MATCH;
        var p = profile(id);
        if (p.settledTickets.contains(match)) return TicketGrant.DUPLICATE_MATCH;
        remember(p.settledTickets, match);
        if (p.tickets >= MAX_TICKETS) {
            setDirty();
            return TicketGrant.ALREADY_AT_CAP;
        }
        p.tickets++;
        setDirty();
        return TicketGrant.GRANTED;
    }

    ExchangeResult recordExchange(UUID id, int cost) {
        int unitCost = Math.max(MIN_EXCHANGE_COST, cost);
        var p = profile(id);
        if (p.tickets >= MAX_TICKETS) return new ExchangeResult(ExchangeCode.AT_CAP, p.tickets, p.exchangePoints, unitCost);
        if (p.exchangePoints < unitCost)
            return new ExchangeResult(ExchangeCode.INSUFFICIENT_POINTS, p.tickets, p.exchangePoints, unitCost);
        p.exchangePoints -= unitCost;
        p.tickets++;
        setDirty();
        return new ExchangeResult(ExchangeCode.OK, p.tickets, p.exchangePoints, unitCost);
    }

    int tickets(UUID id) { return profile(id).tickets; }
    long exchangePoints(UUID id) { return profile(id).exchangePoints; }
    boolean alpha1Unlocked(UUID id) { return profile(id).alpha1Unlocked(); }
    int pendingEscrowCount() { return escrows.size(); }

    Profile readProfile(UUID id) {
        var existing = profiles.get(id);
        return existing == null ? new Profile() : Profile.load(existing.save(id));
    }

    int setTickets(UUID id, int amount) {
        var p = profile(id);
        p.tickets = Math.clamp(amount, 0, MAX_TICKETS);
        setDirty();
        return p.tickets;
    }

    int giveTickets(UUID id, int delta) {
        var p = profile(id);
        p.tickets = Math.clamp((long) p.tickets + delta, 0, MAX_TICKETS);
        setDirty();
        return p.tickets;
    }

    int takeTickets(UUID id, int delta) {
        return giveTickets(id, -Math.max(0, delta));
    }

    static String normalizeSource(String raw) {
        if (raw == null) return "";
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "tidal", "tidal_station", "潮汐研究站" -> "tidal";
            case "rainport", "scorchwing", "雨夜临港" -> "rainport";
            case "hunt", "metro_zero", "僵尸猎场" -> "hunt";
            case "all" -> "all";
            default -> "";
        };
    }

    boolean recordHardPlusClear(UUID id, String rawSource) {
        String source = normalizeSource(rawSource);
        var p = profile(id);
        boolean changed = switch (source) {
            case "tidal" -> !p.tidalCleared && (p.tidalCleared = true);
            case "rainport" -> !p.rainportCleared && (p.rainportCleared = true);
            case "hunt" -> !p.huntCleared && (p.huntCleared = true);
            default -> false;
        };
        if (changed) setDirty();
        return changed;
    }

    boolean setClearFlag(UUID id, String rawSource, boolean value) {
        String source = normalizeSource(rawSource);
        if (source.isEmpty()) return false;
        var p = profile(id);
        switch (source) {
            case "tidal" -> p.tidalCleared = value;
            case "rainport" -> p.rainportCleared = value;
            case "hunt" -> p.huntCleared = value;
            case "all" -> p.tidalCleared = p.rainportCleared = p.huntCleared = value;
        }
        setDirty();
        return true;
    }

    List<String> missingUnlockLabels(UUID id) {
        var p = readProfile(id);
        var missing = new ArrayList<String>(3);
        if (!p.tidalCleared) missing.add("潮汐研究站（困难及以上）");
        if (!p.rainportCleared) missing.add("雨夜临港（困难及以上）");
        if (!p.huntCleared) missing.add("僵尸猎场（困难及以上）");
        return missing;
    }

    TerminalAccess.PreflightResult preflight(List<TerminalAccess.SquadMember> squad) {
        var errors = new ArrayList<String>();
        var missingTickets = new ArrayList<UUID>();
        var carriers = new ArrayList<UUID>();
        if (squad == null || squad.size() < MIN_SQUAD || squad.size() > MAX_SQUAD) {
            errors.add("终点站小队人数须为 1–3 人");
            return new TerminalAccess.PreflightResult(false, errors, false, carriers, missingTickets);
        }
        var seen = new HashSet<UUID>();
        for (var member : squad) {
            if (!seen.add(member.id())) {
                errors.add("小队存在重复成员：" + member.name());
                continue;
            }
            var p = readProfile(member.id());
            if (p.tickets < 1) {
                missingTickets.add(member.id());
                errors.add("门票不足：" + member.name() + "（当前 " + p.tickets + "/" + MAX_TICKETS + "）");
            }
            if (member.wantsAlpha1()) {
                if (p.alpha1Unlocked()) {
                    carriers.add(member.id());
                } else {
                    errors.add(member.name() + " 尚未解锁 Alpha-1 罪证箱（缺少：" + String.join("、", missingUnlockLabels(member.id())) + "）");
                }
            }
        }
        boolean ok = errors.isEmpty();
        return new TerminalAccess.PreflightResult(ok, List.copyOf(errors), ok && !carriers.isEmpty(),
                List.copyOf(carriers), List.copyOf(missingTickets));
    }

    TerminalAccess.TerminalRunHandle beginRun(UUID runId, List<TerminalAccess.SquadMember> squad) {
        if (runId == null) throw new IllegalArgumentException("runId is required");
        if (escrows.containsKey(runId)) throw new IllegalStateException("Terminal run already active: " + runId);
        var check = preflight(squad);
        if (!check.ok()) throw new IllegalStateException(String.join("；", check.errors()));
        var members = new ArrayList<UUID>(squad.size());
        for (var member : squad) {
            var p = profile(member.id());
            p.tickets = Math.max(0, p.tickets - 1);
            p.terminalRuns++;
            members.add(member.id());
        }
        var escrow = new ActiveEscrow(runId, List.copyOf(members), check.truthRoute(),
                check.alpha1Carriers(), System.currentTimeMillis());
        escrows.put(runId, escrow);
        setDirty();
        return new TerminalAccess.TerminalRunHandle(runId, escrow.members, escrow.truthRoute, escrow.alpha1Carriers);
    }

    TerminalAccess.SettlementResult settleRun(UUID runId, boolean extracted,
                                              List<UUID> aliveExtractedMembers, boolean alpha1CarriedOut) {
        var escrow = escrows.remove(runId);
        if (escrow == null) return new TerminalAccess.SettlementResult(TerminalAccess.ExtractionEnding.FAILED, List.of(), false);
        var allowed = new HashSet<>(escrow.members);
        var survivors = new ArrayList<UUID>();
        if (extracted && aliveExtractedMembers != null) {
            var seen = new HashSet<UUID>();
            for (var id : aliveExtractedMembers) {
                if (allowed.contains(id) && seen.add(id)) survivors.add(id);
            }
        }
        boolean truth = !survivors.isEmpty() && escrow.truthRoute && alpha1CarriedOut;
        var ending = survivors.isEmpty() ? TerminalAccess.ExtractionEnding.FAILED
                : truth ? TerminalAccess.ExtractionEnding.SAVIOR_TRUTH : TerminalAccess.ExtractionEnding.NORMAL_ESCAPE;
        for (var id : survivors) {
            var p = profile(id);
            if (truth) p.truthClears++;
            else p.normalClears++;
        }
        setDirty();
        return new TerminalAccess.SettlementResult(ending, List.copyOf(survivors), truth);
    }

    RefundReport abortAndRefundRun(UUID runId) {
        var escrow = escrows.remove(runId);
        if (escrow == null) return null;
        for (var id : escrow.members) {
            var p = profile(id);
            p.tickets = Math.min(MAX_TICKETS, p.tickets + 1);
        }
        setDirty();
        return new RefundReport(runId, escrow.members);
    }

    List<RefundReport> refundAllEscrows() {
        if (escrows.isEmpty()) return List.of();
        var ids = new ArrayList<>(escrows.keySet());
        var reports = new ArrayList<RefundReport>(ids.size());
        for (var runId : ids) {
            var report = abortAndRefundRun(runId);
            if (report != null) reports.add(report);
        }
        return reports;
    }
}
