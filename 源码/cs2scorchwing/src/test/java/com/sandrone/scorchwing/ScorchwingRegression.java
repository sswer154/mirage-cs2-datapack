package com.sandrone.scorchwing;

import java.io.DataInputStream;
import java.util.zip.GZIPInputStream;
import java.util.Objects;
import java.util.List;
import java.util.HashSet;

/** Standalone checks run during gradle check, no bootstrapped registry required. */
public final class ScorchwingRegression {
    private static int checks;
    private static void eq(double got,double expected){
        if(!Double.isFinite(got)||Math.abs(got-expected)>.0001)
            throw new AssertionError("got "+got+", expected "+expected);
        checks++;
    }
    public static void main(String[] args) throws Exception {
        PortVisualRegression.verify();
        for(int i=0;i<=5;i++){
            int total=BossRules.maxHp(i);
            eq(total,Math.max(1,Math.min(4,i))*3000);
            eq(BossRules.floor(1,total),total*.70);
            eq(BossRules.floor(2,total),total*.40);
            eq(BossRules.floor(3,total),1);
        }
        eq(BossRules.LOCK,24); eq(BossRules.IMPACT-BossRules.LOCK,30);
        eq(BossRules.WINDUP,36); eq(BossRules.STUN,80); eq(BossRules.HEAT,90);
        eq(BossRules.FLASH,44);eq(BossRules.PROTECTION,30);
        eq(BossRules.missile(0),40);eq(BossRules.missile(1.5),40);
        eq(BossRules.missile(3),20);eq(BossRules.missile(4.5),0);eq(BossRules.missile(10),0);
        double peak=0;
        for(double d:new double[]{3,1,2,4.5})peak=Math.max(peak,BossRules.missile(d));
        eq(peak,40);
        for(int i=0;i<500;i++)if(BossRules.missile(i/100d)<BossRules.missile((i+1)/100d))throw new AssertionError();
        eq(BossRules.multiplier("head","breath",false,false),1.5);
        eq(BossRules.multiplier("head","stun",false,false),1.875);
        eq(BossRules.multiplier("engine_l","overheat",false,false),1.5);
        eq(BossRules.multiplier("engine_r","overheat",false,false),1.5);
        eq(BossRules.multiplier("core","overheat",true,false),1.95);
        eq(BossRules.multiplier("core","hover",true,false),1.5);
        eq(BossRules.multiplier("head","wall",false,false),1);
        eq(BossRules.multiplier("body","stun",false,false),1.25);
        eq(BossRules.multiplier("body","support",false,false),1);
        eq(BossRules.multiplier("head","support",false,false),1.5);
        eq(BossRules.multiplier("head","dive",false,false),1.5);
        eq(CampaignStats.score(true,15,7,0,0,4),100);
        eq(CampaignStats.score(false,15,7,0,0,4),45);
        eq(CampaignStats.score(true,15,7,1,2,4),91);
        eq(CampaignStats.rank(CampaignStats.grade(95)),4);
        eq(CampaignStats.rank(CampaignStats.grade(94)),3);
        eq(CampaignStats.rank(CampaignStats.grade(59)),0);
        if(!CampaignStats.rankedWin(true,true,false,false,true)
                ||CampaignStats.rankedWin(true,true,false,true,true)
                ||CampaignStats.rankedWin(true,true,false,false,false)
                ||CampaignStats.rankedWin(true,true,true,false,true)
                ||CampaignStats.rankedWin(true,false,false,false,true)
                ||CampaignStats.rankedWin(false,true,false,false,true))throw new AssertionError("diagnostic credit");
        var replay=new java.util.ArrayList<PortTimeline.Wave>();
        for(int w=1;w<=15;w++){
            if(w==9){
                var trial=new PortTimeline.Wave(w,1,0);
                trial.rolledBack=true;trial.end(9,false);replay.add(trial);
            }
            var wave=new PortTimeline.Wave(w,w==9?2:1,0);
            wave.observe(12,2,1);wave.observe(120,1,1);wave.observe(126,0,0);
            wave.end(144,true);
            eq(wave.tailSeconds,6.6);eq(wave.tailSpawnSeconds,5.4);
            eq(wave.tailCombatSeconds,.3);eq(wave.tailCleanupSeconds,.9);
            replay.add(wave);
        }
        if(!PortTimeline.orderedClears(replay))throw new AssertionError("valid retry rejected");
        replay.removeFirst();
        if(PortTimeline.orderedClears(replay))throw new AssertionError("skipped wave accepted");
        for(int players=1;players<=4;players++)for(int difficulty=0;difficulty<3;difficulty++){
            var baseline=new WavePlan(players,difficulty);
            var tuning=new PortBalance("batchInterval",3,90);
            var variant=new WavePlan(players,difficulty,tuning);
            for(int wave=1;wave<=15;wave++){
                int act=WavePlan.act(wave);
                eq(variant.hpScale(act),baseline.hpScale());
                eq(variant.attackScale(act),baseline.attackScale());
                eq(variant.interval(wave),act==3?Math.round(110*(1-.05*difficulty)*.9):baseline.interval(wave));
                if(!variant.roster(wave).equals(baseline.roster(wave)))throw new AssertionError("changed roster");
            }
            eq(tuning.boss(players,difficulty),PortBalance.DEFAULT.boss(players,difficulty));
            eq(new PortBalance("bossHealth",4,120).boss(players,difficulty),
                    Math.round(PortBalance.DEFAULT.boss(players,difficulty)*1.2));
        }
        eq(BossRules.multiplier("core","overheat",false,true),1);
        eq(BossRules.gap(3,false),50);eq(BossRules.gap(3,true),43);
        for(String path:List.of("/scorchwing/parts.bin.gz","/assets/cs2scorchwing/models/entity/scorchwing.bin.gz")){
            try(var in=new DataInputStream(new GZIPInputStream(Objects.requireNonNull(ScorchwingRegression.class.getResourceAsStream(path))))){
                byte[] bytes=in.readAllBytes();
                if(bytes.length<10000)throw new AssertionError(path);
                String data=new String(bytes,java.nio.charset.StandardCharsets.ISO_8859_1);
                for(String name:"hover cruise bank_l bank_r dive roar charge rush impact stun takeoff breath blackflash salvo flinch phase overheat falter rage crash execute death".split(" ")){
                    if(!data.contains(name))throw new AssertionError("missing "+name+" from "+path);
                    checks++;
                }
            }
        }
        eq(PortPrices.frag(0),60); eq(PortPrices.frag(2),60);
        eq(PortPrices.frag(3.5),30); eq(PortPrices.frag(5),0); eq(PortPrices.frag(6),0);
        var box=new net.minecraft.world.phys.AABB(0,0,0,2,2,2);
        eq(PortFrag.boxDistance(new net.minecraft.world.phys.Vec3(1,1,1),box),0);
        eq(PortFrag.boxDistance(new net.minecraft.world.phys.Vec3(3,1,1),box),1);
        eq(PortFrag.boxDistance(new net.minecraft.world.phys.Vec3(5,6,2),box),5);
        // PortHints defaults & JSON override checks (#1196)
        if(!PortHints.defaults(0).phaseText()||!PortHints.defaults(0).attackText()
                ||!PortHints.defaults(0).chargeGuides()||!PortHints.defaults(0).otherAttackRings()
                ||!PortHints.defaults(0).missileRings()||!PortHints.defaults(0).hunterPounceRing())
            throw new AssertionError("normal hints default");
        if(PortHints.defaults(1).phaseText()||!PortHints.defaults(1).attackText()
                ||!PortHints.defaults(1).chargeGuides()||!PortHints.defaults(1).hunterPounceRing())
            throw new AssertionError("hard hints default");
        if(PortHints.defaults(2).phaseText()||PortHints.defaults(2).attackText()
                ||PortHints.defaults(2).chargeGuides()||PortHints.defaults(2).otherAttackRings()
                ||PortHints.defaults(2).hunterPounceRing()||!PortHints.defaults(2).missileRings())
            throw new AssertionError("hell hints default");
        var customHell=PortHints.parse("{\"hell\":{\"attackText\":true,\"missileRings\":false}}",2);
        if(!customHell.attackText()||customHell.missileRings()||customHell.phaseText())
            throw new AssertionError("hints JSON override");
        if(!PortHints.parse("{bad-json",2).equals(PortHints.HELL))
            throw new AssertionError("hints bad JSON fallback");
        // Hell one-way region lock geometry checks (#1196)
        var testMap=new PortMap(34,65,283);
        eq(testMap.sector(testMap.SPAWN),0);
        eq(testMap.sector(testMap.YARD),1);
        eq(testMap.sector(testMap.OUTPOST),2);
        eq(testMap.sector(testMap.GANTRY),3);
        eq(testMap.sector(testMap.DEPOT),5);
        eq(testMap.sector(testMap.PLATFORM),11);
        for(int s=0;s<=11;s++){
            if(testMap.sector(testMap.sectorAnchor(s))<s)throw new AssertionError("anchor behind sector "+s);
            checks++;
        }
        eq(testMap.approachingOneWay(testMap.at(52,65,245),0,0),-1);
        eq(testMap.approachingOneWay(testMap.at(52,65,245),0,1),0);
        eq(testMap.approachingOneWay(testMap.at(40,65,245),0,1),-1);
        eq(testMap.approachingOneWay(testMap.at(58,65,245),0,1),-1);
        // PortAtmosphere packet & checkpoint transitions (#1198)
        var midnight=PortAtmosphere.timePacket(PortAtmosphere.Phase.MIDNIGHT_DRY,100L,0L);
        eq(midnight.getDayTime(),-18000L);
        var sunrise=PortAtmosphere.timePacket(PortAtmosphere.Phase.SUNRISE_CLEAR,120L,100L);
        eq(sunrise.getDayTime(),PortAtmosphere.SUNRISE_START+120L);
        if(PortAtmosphere.nextForCheckpoint(1)!=PortAtmosphere.Phase.MIDNIGHT_DRY
                ||PortAtmosphere.nextForCheckpoint(2)!=PortAtmosphere.Phase.MIDNIGHT_DRY
                ||PortAtmosphere.nextForCheckpoint(3)!=PortAtmosphere.Phase.MIDNIGHT_RAIN
                ||PortAtmosphere.nextForCheckpoint(5)!=PortAtmosphere.Phase.MIDNIGHT_RAIN)
            throw new AssertionError("atmosphere checkpoint mapping");
        if(PortAtmosphere.timePacket(PortAtmosphere.Phase.INACTIVE,100L,0L)!=null)
            throw new AssertionError("inactive atmosphere packet");
        if(!"cs2_rainport_down".equals(CampaignTeam.DOWN_TAG)||"cs2_raid_down".equals(CampaignTeam.DOWN_TAG))
            throw new AssertionError("rainport down tag must be distinct");
        if(!"cs2_rainport_member".equals(CampaignTeam.MEMBER_TAG)||"cs2_raid_member".equals(CampaignTeam.MEMBER_TAG))
            throw new AssertionError("rainport member tag must be distinct");
        System.out.println("Scorchwing regression OK, "+checks+" checks plus 500 falloff intervals");
        PortRegression.run();
        WaveRegression.run();
        EconomyRegression.run();
    }
}
