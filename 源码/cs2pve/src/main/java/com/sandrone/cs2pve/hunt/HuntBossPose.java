package com.sandrone.cs2pve.hunt;

/** Absolute server tick times let a player entering tracking range pick up a wind-up mid-motion. */
public record HuntBossPose(Kind kind, Motion motion, long startedAt, int duration, int flags,
                           float yaw, float width, float height) {
    public static final int EXPOSED = 1;
    public static final int ENRAGED = 2;
    public static final int CORE_BROKEN = 4;
    public static final int ARM_BROKEN = 8;

    public enum Kind {
        BUTCHER(2f, 2.4f), ARCHON(2.6f, 2.85f),
        BARRICADE(5f, 3f), NEST(1.65f, 1.85f), PILLAR(1.5f, 3.6f), BARREL(0.96f, 1.45f), CRYO(0.96f, 1.45f);

        public final float width, height;
        Kind(float width, float height) {
            this.width = width;
            this.height = height;
        }

        public boolean isBoss() { return this == BUTCHER || this == ARCHON; }
    }

    public enum Motion { IDLE, BRACE, CHARGE, SLAM, SWEEP, CHANNEL, SUMMON, STUN, IMPACT }

    public boolean has(int flag) { return (flags & flag) != 0; }

    public float progress(long gameTime, float partialTick) {
        if (duration <= 0) return 0;
        return Math.clamp((gameTime - startedAt + partialTick) / duration, 0f, 1f);
    }
}
