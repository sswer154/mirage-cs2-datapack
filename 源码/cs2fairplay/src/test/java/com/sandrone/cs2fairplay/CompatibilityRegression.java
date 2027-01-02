package com.sandrone.cs2fairplay;

import java.util.List;
import java.util.Map;

public final class CompatibilityRegression {
    public static void main(String[] args) throws Exception {
        for (var version : List.of("0.1.2", "0.1.2+build.9", "0.1.20", "0.2.0-alpha.2", "1.0.0", "1.1.0", "2.0.0-alpha+git.7")) {
            if (!Cs2FairPlay.footstepsCompatible(version)) throw new AssertionError("rejected " + version);
        }
        for (var version : new String[]{null, "", "0.1", "0.01.2", "0.1.1", "0.1.1+build", "0.1.2-alpha", "0.0.9", "a.1.2",
                "1.0.0.4", "1.-1.0", "1.0.0-", "1.0.0+", "1.0.0-01"}) {
            if (Cs2FairPlay.footstepsCompatible(version)) throw new AssertionError("accepted " + version);
        }
        // No mod loader or cMagic in this headless regression. No server state should be touched.
        for (int i = 0; i < 3; i++) {
            RoundBloodDecals.tickPve(null);
            RoundBloodDecals.stop(null);
        }
        for (var name : List.of("ACTIVE_PVE", "PVE", "DEATHMATCH")) {
            var field = RoundBloodDecals.class.getDeclaredField(name);
            field.setAccessible(true);
            var map = (Map<?, ?>) field.get(null);
            if (!(map instanceof java.util.WeakHashMap<?, ?>) || !map.isEmpty()) throw new AssertionError(name);
        }
        System.out.println("CompatibilityRegression passed");
    }
}
