package com.sandrone.cs2pve.fx;

import java.util.List;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import org.joml.Vector3f;

/** Fixed wire order. Never resolve an arbitrary registry id supplied by a peer. */
final class Palette {
    static final int FLAME = 0, SMOKE = 1, FLASH = 10, SONIC = 19;
    private static final List<ParticleOptions> SIMPLE = List.of(
            ParticleTypes.FLAME, ParticleTypes.SMOKE, ParticleTypes.CAMPFIRE_COSY_SMOKE, ParticleTypes.CLOUD,
            ParticleTypes.CRIT, ParticleTypes.DAMAGE_INDICATOR, ParticleTypes.DRIPPING_LAVA, ParticleTypes.ELECTRIC_SPARK,
            ParticleTypes.END_ROD, ParticleTypes.EXPLOSION, ParticleTypes.FLASH, ParticleTypes.HAPPY_VILLAGER,
            ParticleTypes.HEART, ParticleTypes.ITEM_SLIME, ParticleTypes.LAVA, ParticleTypes.POOF, ParticleTypes.PORTAL,
            ParticleTypes.SMALL_FLAME, ParticleTypes.SNOWFLAKE, ParticleTypes.SONIC_BOOM, ParticleTypes.SOUL_FIRE_FLAME);

    static int ink(ParticleOptions options) {
        if (options instanceof DustParticleOptions dust) {
            Vector3f v = dust.getColor();
            return Math.clamp(Math.round(dust.getScale()*64),1,255) << 24 | component(v.x) << 16
                    | component(v.y) << 8 | component(v.z);
        }
        int index = SIMPLE.indexOf(options);
        if (index < 0) throw new IllegalArgumentException("Unsupported PvE particle");
        return index;
    }

    private static int component(float value) { return Math.clamp(Math.round(value*255),0,255); }

    static ParticleOptions particle(int ink) {
        if (ink >>> 24 == 0) return SIMPLE.get(ink);
        return new DustParticleOptions(new Vector3f(((ink >>> 16)&255)/255f,
                ((ink >>> 8)&255)/255f,(ink&255)/255f),(ink >>> 24)/64f);
    }

    private Palette() {}
}
