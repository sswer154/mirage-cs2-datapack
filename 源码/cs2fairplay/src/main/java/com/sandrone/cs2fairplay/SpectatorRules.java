package com.sandrone.cs2fairplay;

/** The mod owns one live session per PvE activity. Lobby claims alone never grant a camera. */
final class SpectatorRules {
    private SpectatorRules() {}

    enum Arena { NONE, CHALLENGE, EXPEDITION, RAID, RAINPORT }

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

    static Seat rainport(boolean member, boolean down, boolean spectator) {
        return member ? new Seat(Arena.RAINPORT, spectator && !down, down, spectator) : Seat.NONE;
    }

    static boolean enterCaster(boolean bomb, boolean firstTick, boolean spectator) {
        return !spectator && (bomb || firstTick);
    }
}
