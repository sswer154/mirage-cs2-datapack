package com.sandrone.cs2grenade;

import net.minecraft.world.phys.Vec3;

/** Check curve boundaries, interpolation and isolation independently of the game bootstrap. */
public final class WaveRegression {
    private static void expect(double actual, double expected) {
        if (Math.abs(actual - expected) > .00001 || !Double.isFinite(actual))
            throw new AssertionError(actual + " != " + expected);
    }

    public static void main(String[] args) throws Exception {
        var rules = WaveRules.current();
        rules.validate();
        int[] distance = {0,10,15,20,25,28,30,32,35,40,45,50,55,60};
        int[] damage = {50,50,44,37,30,25,23,20,17,13,10,5,2,0};
        for (int i = 0; i < distance.length; i++) {
            expect(rules.hp(distance[i],false,1),damage[i]);
            expect(rules.hp(distance[i],true,1),damage[i] * .8);
        }
        expect(rules.hp(37.5,false,1),15);
        expect(rules.hp(28,true,1),20);
        expect(rules.hp(100,false,1),0);
        expect(rules.hp(35,true,rules.wall()),4.76);
        expect(rules.hp(35,true,rules.floor()),1.088);
        expect(rules.hp(0,false,0),0);
        var pair = new WaveRules.Isolation("test","minecraft:overworld",
                new int[]{-5,60,-5,5,65,5}, new int[]{-5,50,-5,5,55,5});
        var a = new Vec3(.5,65.5,.5);
        var b = new Vec3(.5,50,.5);
        if (!pair.separates("test","minecraft:overworld",a,b)
                || !pair.separates("test","minecraft:overworld",b,a)
                || pair.separates("test","minecraft:overworld",a,a)
                || pair.separates("other","minecraft:overworld",a,b)
                || pair.separates("test","minecraft:the_nether",a,b)) throw new AssertionError("region isolation");
        if (GrenadeManager.shouldRunSweep(false, false, false, false)
                || !GrenadeManager.shouldRunSweep(true, false, false, false)
                || !GrenadeManager.shouldRunSweep(false, true, false, false)
                || !GrenadeManager.shouldRunSweep(false, false, true, false)
                || !GrenadeManager.shouldRunSweep(false, false, false, true)) {
            throw new AssertionError("shouldRunSweep rules");
        }
        if (GrenadeManager.shouldSweepDimension(false, false, false)
                || !GrenadeManager.shouldSweepDimension(true, false, false)
                || !GrenadeManager.shouldSweepDimension(false, true, false)
                || !GrenadeManager.shouldSweepDimension(false, false, true)) {
            throw new AssertionError("shouldSweepDimension rules");
        }
        System.out.println("Wave regression passed");
        RaidGrenadeRegression.run();
    }
}
