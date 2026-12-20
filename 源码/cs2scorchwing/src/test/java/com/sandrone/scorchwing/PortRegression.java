package com.sandrone.scorchwing;

import com.sandrone.scorchwing.client.RosterRigTest;
import java.util.List;

/** Read the actual jar resources without loading a world or rendering a Minecraft frame. */
final class PortRegression {
    static void run() throws Exception {
        int[] hp={45,60,75,90}, light={0,2,4,5}, heavy={8,10,12,14};
        double[] life={1.2,1.15,.85,1.1,.8,1.15,1.65}, speed={.90,.75,1.25,.95,.95,.90,.75};
        int[] windups={50,12,20,30,60,30,30};
        int frames=0;
        for(PortKind k:PortKind.values()){
            int i=k.ordinal();
            if(k.windup()!=windups[i] || Math.abs(k.movement()-.3045*speed[i])>.00001)
                throw new AssertionError(k.id);
            for(int act=1;act<=4;act++){
                if(Math.abs(k.hp(act)-hp[act-1]*life[i])>.0001 ||
                        k.armor(act)!=(i==1||i==6?heavy:light)[act-1])throw new AssertionError(k.id+act);
            }
            var rig=new RosterRigTest(k.id);
            for(String clip:List.of("idle","walk","attack","hit","stun","windup","skill","death"))
                frames+=rig.check(clip,k.ticks(clip));
        }
        System.out.println("Rainport regression OK, 7 units x 4 acts, 56 clips, "+frames+" pose samples");
    }
}
