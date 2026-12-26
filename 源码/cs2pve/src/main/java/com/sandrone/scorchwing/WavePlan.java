package com.sandrone.scorchwing;

import java.util.ArrayList;
import java.util.List;
import static com.sandrone.scorchwing.WavePlan.Unit.*;

/** #1184. Wave numbering is global (1..15); the tidal progression restarts at each act. */
final class WavePlan {
    enum Unit {
        WALKER, RUNNER, SHOOTER, HEAVY, ELITE, GUNNER, LEADER,
        VOLATILE(PortKind.VOLATILE), BULWARK(PortKind.BULWARK), HUNTER(PortKind.HUNTER),
        CINDER(PortKind.CINDER), SPOTTER(PortKind.SPOTTER), WINCH(PortKind.WINCH),
        BREAKER(PortKind.BREAKER), GUARD(PortKind.BULWARK);

        final PortKind kind;
        Unit(){this(null);}
        Unit(PortKind kind){this.kind=kind;}
        boolean control(){return this==HUNTER || this==CINDER || this==SPOTTER || this==WINCH;}
        boolean elite(){return this==ELITE || this==GUNNER || this==LEADER || this==GUARD;}
        boolean special(){return this==HEAVY || kind!=null && !elite();}
        boolean ranged(){return this==GUNNER || this==SHOOTER;}
        int value(){return elite()?40:special()?15:10;}
        double hp(int act){
            if(elite())return switch(act){case 2->180;case 3->240;default->280;};
            if(this==HEAVY)return 60+25*act;
            return kind==null?PortKind.base(act):kind.hp(act);
        }
        float damage(int act){return elite()?new float[]{0,0,7,8,8.5f}[act]:PortKind.melee(act);}
        int armor(int act){
            return elite() || this==HEAVY || kind!=null && kind.heavy() ? 6+act*2 : Math.min(5,2*(act-1));
        }
    }

    /** Replacements consume special slots, never the elite or regular allotments. */
    private record Row(int act,int tidal,int runners,int shooters,int elites,int floor,List<Unit> special) {
        Row(int act,int tidal,int runners,int shooters,int elites,int floor,Unit... special){
            this(act,tidal,runners,shooters,elites,floor,List.of(special));
        }
    }
    private static final List<Row> ROWS=List.of(
        new Row(1,1,4,0,0,80),
        new Row(1,2,4,4,0,90),
        new Row(1,3,6,6,0,110),
        new Row(1,4,7,7,0,140,VOLATILE,VOLATILE),
        new Row(2,2,4,5,0,100,VOLATILE,BULWARK),
        new Row(2,3,4,9,0,120,BULWARK,HUNTER,VOLATILE,HEAVY),
        new Row(2,4,5,10,2,150,VOLATILE,BULWARK,HUNTER,HEAVY,VOLATILE,BULWARK),
        new Row(2,5,6,9,3,180,BULWARK,VOLATILE,HUNTER,HEAVY,BULWARK,VOLATILE,HUNTER,HEAVY),
        new Row(3,6,6,7,2,170,HUNTER,CINDER,BULWARK,HEAVY,HUNTER,VOLATILE,BULWARK,HEAVY),
        new Row(3,7,6,8,3,190,SPOTTER,BULWARK,HUNTER,VOLATILE,CINDER,HEAVY,HUNTER,BULWARK,VOLATILE),
        new Row(3,8,7,8,3,210,WINCH,BULWARK,BREAKER,CINDER,HUNTER,HEAVY,SPOTTER,VOLATILE,BULWARK),
        new Row(3,9,7,9,4,240,BREAKER,WINCH,BULWARK,HUNTER,SPOTTER,VOLATILE,HEAVY,HUNTER,CINDER,BULWARK),
        new Row(3,10,6,9,4,280,BULWARK,WINCH,BREAKER,HUNTER,CINDER,HEAVY,SPOTTER,BULWARK,HUNTER,HEAVY,VOLATILE,BREAKER),
        new Row(4,9,7,10,4,260,BULWARK,BREAKER,HUNTER,WINCH,SPOTTER,BULWARK,VOLATILE,HEAVY,BREAKER),
        new Row(4,10,7,10,4,300,BREAKER,BULWARK,VOLATILE,HUNTER,BREAKER,CINDER,SPOTTER,WINCH,BULWARK,HEAVY,BREAKER)
    );
    static final int WAVES=ROWS.size();
    private final int players,difficulty;

    private final PortBalance balance;
    WavePlan(int players,int difficulty){this(players,difficulty,PortBalance.DEFAULT);}
    WavePlan(int players,int difficulty,PortBalance balance){
        this.balance=balance;
        if(players<1||players>4||difficulty<0||difficulty>2)throw new IllegalArgumentException("Invalid party or difficulty");
        this.players=players;
        this.difficulty=difficulty;
    }
    private static Row row(int wave){return ROWS.get(wave-1);}
    static int act(int wave){return row(wave).act;}
    static int floor(int wave){return row(wave).floor;}
    int controlCap(){return Math.min(3,players);}
    double hpScale(){
        return switch(players){case 1->1;case 2->1.55;case 3->1.9;default->2.15;} / 2.15 * (1+difficulty*.10);
    }
    double attackScale(){return 1+difficulty*.15;}
    double hpScale(int act){return hpScale()*balance.factor("mobHealth",act);}
    double attackScale(int act){return attackScale()*balance.factor("mobDamage",act);}
    int interval(int wave){
        int base=switch(act(wave)){case 1,2->120;case 3->110;default->100;};
        return (int)Math.round(base*(1-.05*difficulty)*balance.factor("batchInterval",act(wave)));
    }
    int batch(int wave,boolean first){
        int base=act(wave)+(first?4:3);
        return Math.max(1,scaled(wave,base));
    }
    private static int count(int tidal,int size){
        // Mirrors ChallengeRules.count, including round-half-up on waves 2 and 3.
        double growth=switch(tidal){case 1->2;case 2->2.5;case 3->3.5;default->5;};
        return 4+2*tidal+(int)Math.round(growth*(size-1));
    }
    int count(int wave){return count(row(wave).tidal,players);}
    int cap(int wave){
        int tidal=row(wave).tidal;
        return Math.min(count(wave),5+4*players+(tidal-1)*6/9);
    }
    private int scaled(int wave,int base){
        return (int)Math.round((double)base*count(wave)/count(row(wave).tidal,4));
    }

    List<Unit> roster(int wave){
        Row r=row(wave);
        int n=count(wave),specials=scaled(wave,r.special.size()),elites=scaled(wave,r.elites);
        var list=new ArrayList<Unit>(n);
        for(int i=0;i<n;i++)list.add(WALKER);
        // Interleave distinct lanes throughout the quota. A smaller squad keeps the first
        // introduction of each role, e.g. at least one tank carrier on the valve wave.
        distribute(list,r.special.subList(0,specials),0);
        var command=new ArrayList<Unit>();
        for(int i=0;i<elites;i++)command.add(i==0 && r.elites>=3?LEADER:i%2==1?GUNNER:ELITE);
        distribute(list,command,0);
        distribute(list,java.util.Collections.nCopies(scaled(wave,r.shooters),SHOOTER),0);
        distribute(list,java.util.Collections.nCopies(scaled(wave,r.runners),RUNNER),wave==1?batch(wave,true):0);
        return List.copyOf(list);
    }
    private static void distribute(List<Unit> dest,List<Unit> units,int start){
        var gaps=new ArrayList<Integer>();
        for(int i=start;i<dest.size();i++)if(dest.get(i)==WALKER)gaps.add(i);
        int n=Math.min(units.size(),gaps.size());
        for(int i=0;i<n;i++)dest.set(gaps.get((2*i+1)*gaps.size()/(2*n)),units.get(i));
    }

    /** #1183. A threshold is consumed once even if access to the deck is paused. */
    List<Unit> support(int batch){
        return switch(batch){
            case 0 -> List.of(BULWARK,WALKER,RUNNER,WALKER,BULWARK,RUNNER,WALKER,WALKER).subList(0,2*players);
            case 1 -> List.of(VOLATILE,HUNTER,WALKER,VOLATILE,HUNTER,WALKER).subList(0,(3*players+1)/2);
            case 2 -> List.of(GUARD,BREAKER,HUNTER,HUNTER).subList(0,players);
            default -> throw new IllegalArgumentException("Unknown reinforcement batch");
        };
    }
    int supportCap(){return players*2;}
}
