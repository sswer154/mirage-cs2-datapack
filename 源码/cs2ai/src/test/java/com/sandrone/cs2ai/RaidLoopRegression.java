package com.sandrone.cs2ai;

import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.minecraft.core.BlockPos;

public final class RaidLoopRegression {
    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
    }

    public static void main(String[] args) throws Exception {
        var map = JsonParser.parseString(Files.readString(Path.of(
                "../../数据包/cs2_bomb_datapack/data/cs2/icebreaker/raid_v4.json"))).getAsJsonObject();
        for (int i = 1; i <= 4; ++i) {
            check(RaidRules.budget(i) == List.of(5200,4500,4200,4000).get(i-1), "budget");
        }
        var r = new RaidRules(map, 1499);
        check(r.gates.values().stream().map(RaidRules.Gate::ticks).toList()
                .equals(List.of(60,160,80,80,100,60,80)), "gate durations");
        var p = new BlockPos(5,104,38);
        var ret = r.gates.get("return");
        check(r.denied(ret,p,true,true,true,true) != null, "sequence");
        r.opened.add("frozen");
        check(r.denied(ret,p,false,false,false,true) == null, "bridge");
        check(r.denied(ret,p.east(),true,true,true,true) != null, "one way");
        check(r.denied(r.gates.get("engine"),p,false,true,true,true) != null, "key");
        check(r.denied(r.gates.get("chain"),p,false,true,true,true) != null, "no skip");
        check(r.denied(r.gates.get("code_2"),p,true,true,true,true) != null, "crew");
        check(r.stations.get(new BlockPos(-8,57,-26)) == r.stations.get(new BlockPos(-8,61,-26)), "torch alias");
        check(r.stations.values().stream().filter(s -> s.id().equals("armory")).count()==5, "armory");
        r.stage = 2;
        check(r.walk(new BlockPos(0,76,-78))==3, "pad");
        r.stage = 3;
        check(r.walk(new BlockPos(0,76,-78))==3 && r.walk(new BlockPos(11,72,-52))==4, "fork");
        check(!r.signal(true, true) && !r.paid && r.points == 1499, "short");
        r.stage = 5;
        r.award(false);
        check(r.points == 1499, "no award");
        r.award(true);
        r.award(true);
        check(r.points == 3499, "single award");
        check(!r.signal(false,true) && !r.signal(true,false) && r.signal(true,true)
                && !r.signal(true,true) && r.points==1999 && r.extractTicks==300, "single payment");
        check(RaidRules.blastDamage(2)>=20 && RaidRules.blastDamage(3)>RaidRules.blastDamage(5)
                && RaidRules.blastDamage(5)>0 && RaidRules.blastDamage(5.01)==0, "radius");
        check(r.left == 60000 && RaidRules.BLEED==2400 && RaidRules.RESCUE==400, "limits");
        System.out.println("RaidLoopRegression passed");
    }
}
