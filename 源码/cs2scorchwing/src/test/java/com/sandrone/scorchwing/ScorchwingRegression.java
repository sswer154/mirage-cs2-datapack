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
        System.out.println("Scorchwing regression OK, "+checks+" checks plus 500 falloff intervals");
        PortRegression.run();
        WaveRegression.run();
        EconomyRegression.run();
    }
}
