package com.sandrone.cs2fairplay;

/** The mod owns one live session per PvE activity. Lobby claims alone never grant a camera. */
final class SpectatorRules {
    private SpectatorRules() {}

    enum Arena { NONE, CHALLENGE, EXPEDITION, RAID, RAINPORT, HUNT, TERMINAL }

    record Seat(Arena arena, boolean dead, boolean down, boolean spectator) {
        static final Seat NONE = new Seat(Arena.NONE, false, false, false);

        boolean member() { return arena != Arena.NONE; }
        boolean watching() { return member() && dead && !down && spectator; }
        boolean standing() { return member() && !dead && !down && !spectator; }
        boolean follows(Seat target) { return watching() && target.standing() && arena == target.arena; }
    }

    static Seat raid(boolean member, boolean inShip, boolean down, boolean spectator) {
        return member && inShip ? new Seat(Arena.RAID, spectator && !down, down, spectator) : Seat.NONE;
    }

    static Seat terminal(boolean member, boolean playing, boolean spectator) {
        return member && playing ? new Seat(Arena.TERMINAL, spectator, false, spectator) : Seat.NONE;
    }

    static Seat rainport(boolean member, boolean down, boolean spectator) {
        return member ? new Seat(Arena.RAINPORT, spectator && !down, down, spectator) : Seat.NONE;
    }

    static Seat hunt(boolean member, boolean down, boolean spectator) {
        return member ? new Seat(Arena.HUNT, spectator && !down, down, spectator) : Seat.NONE;
    }

    static boolean enterCaster(boolean firstTick, boolean spectator) {
        return firstTick && !spectator;
    }

    static boolean suppressesCompetitiveHud(boolean caster, Arena sessionArena,
                                            boolean competitiveActive, boolean pveActive) {
        return caster && (sessionArena != Arena.NONE || (!competitiveActive && pveActive));
    }

    static String castReadyFailure(boolean installed, boolean versionMatches, String expectedVersion,
                                   String admissionRestriction, boolean hasWatchChannel) {
        if (!installed) return "未安装 cs2fairplay（需要 " + expectedVersion + "）。";
        if (!versionMatches) return "cs2fairplay 版本与服务器不一致（需要 " + expectedVersion + "）。";
        if (admissionRestriction != null && !admissionRestriction.isEmpty()) return admissionRestriction;
        if (!hasWatchChannel) return "客户端未启用公平模组观战通道（可能存在受限本地模组或协议不兼容）。";
        return null;
    }

    static String castFollowFailure(boolean caster, boolean spectator, String readyFailure, boolean followPhase,
                                    boolean sameTarget, boolean participant, boolean livingParticipant,
                                    boolean arenaMismatch, boolean nonCasterPvp) {
        if (!spectator) return "请先切换到旁观模式后再附身。";
        if (!caster) return "当前不是解说席位或没有观战权限。";
        if (readyFailure != null && !readyFailure.isEmpty()) return "无法附身：" + readyFailure;
        if (!followPhase) return "当前不在比赛进行阶段，无法进入解说跟随。";
        if (sameTarget) return "无法附身自己。";
        if (!participant) return "目标不是当前对局的参赛者。";
        if (arenaMismatch) return "当前正在观战其他活动，请先解除跟随后再切换。";
        if (nonCasterPvp) return "只有解说席位可以附身竞技对局参赛者。";
        if (!livingParticipant) return "目标已阵亡或倒地，无法附身。";
        return "只能附身本回合存活的参赛者。";
    }
}
