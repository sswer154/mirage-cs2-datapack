package com.sandrone.scorchwing;

import java.util.List;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.phys.Vec3;

/** All gameplay state is owned by one transient, server-ticked boss. */
final class Encounter {
    static final List<String> CASTS=List.of("charge","flash","breath","salvo","barrage","sonic","pillarburn","rally","strafe","overheat","execute","dive");
    private static final Vec3 FORWARD=new Vec3(0,0,1);
    final ScorchwingEntity boss;
    final Arena arena;
    final Attacks attacks;
    int phase=1,age;
    boolean debug,safe,automatic;
    long protectedUntil;
    private String action="standby";
    private int duration,sequence,majors,barrageWaves=BossRules.BARRAGE_WAVES_HARD,strafeSign=1;
    private Vec3 origin;
    private Vec3 heading=FORWARD;
    private boolean rageAnnounced,impactStun,barrageCruising;
    private float barrageEngineDamage,rallyHeadDamage;
    private int emptyTicks;
    private double orbitAngle;
    Encounter(ScorchwingEntity boss){
        this.boss=boss;
        arena=Arena.of(boss.level());
        origin=arena.CENTER;
        attacks=new Attacks(boss,this);
    }

    void reset(ServerLevel l){
        attacks.reset();
        automatic=false;debug=false;safe=false;
        phase=1;sequence=majors=emptyTicks=0;
        protectedUntil=0;orbitAngle=0;rageAnnounced=false;barrageCruising=false;
        barrageEngineDamage=rallyHeadDamage=0f;barrageWaves=BossRules.BARRAGE_WAVES_HARD;
        var players=Arena.players(l);
        int fighters=(int)players.stream().filter(p->!p.isCreative()).count();
        boss.setPool(fighters==0?players.size():fighters,1);
        boss.place(arena.CENTER.add(0,4,0),FORWARD);
        standby();
    }
    void start(ServerLevel l) {
        boolean show=debug, demo=safe;
        reset(l); debug=show;safe=demo;automatic=true;
        boss.place(arena.CENTER,FORWARD);
        enter("takeoff","takeoff",42,false);
    }
    void forcePhase(int n) {
        attacks.cancel();
        phase=n;majors=sequence=0;rageAnnounced=false;
        boss.setPoolValue(n==1 ? boss.capacity() : BossRules.floor(n-1,boss.capacity()));
        enter("phase","phase",60,false);
    }
    void enter(String name,String clip,int ticks,boolean reverse){
        impactStun=name.equals("stun") && action.equals("impact");
        action=name;age=0;duration=ticks;origin=boss.position();
        heading=Arena.planar(boss.getLookAngle());
        barrageCruising=false;barrageEngineDamage=rallyHeadDamage=0f;
        boss.animate(clip,reverse);
    }
    void standby(){enter("standby","hover",0,false);}
    void land(){
        automatic=false;
        attacks.cancel();
        enter("landing","takeoff",42,true);
    }
    void preview(String clip){
        automatic=false;attacks.cancel();
        int i=ScorchwingEntity.CLIPS.indexOf(clip);
        boolean grounded=clip.equals("takeoff")||clip.equals("stun")||clip.equals("execute");
        boss.place(arena.CENTER.add(0,grounded?0:5,0),FORWARD);
        enter("preview",clip,ScorchwingEntity.DURATIONS[i],false);
    }
    String label(){return action;}
    boolean taskStun(){return action.equals("stun")&&!impactStun;}
    boolean canReceiveDamage(){
        return switch(action){case "preview","death","phase","crash" -> false;default -> true;};
    }
    boolean executing(){return action.equals("execute");}
    void finish(){
        attacks.cancel();automatic=false;enter("death","death",53,false);
        var level=(ServerLevel)boss.level();
        var campaign=Rainport.current(level);
        if(campaign!=null)campaign.onBossSlain(boss);
        new Signals(level).announce("最后一击 · 炉芯崩解");
    }
    void crossThreshold(){
        attacks.cancel();sequence=majors=0;
        if(phase<3){
            phase++;
            enter("phase","phase",60,false);
            var level=(ServerLevel)boss.level();
            if(PortHints.forLevel(level).phaseText())
                new Signals(level).announce(phase==2?"P2 · 冲撞后将进行首次齐射":"P3 · 每两次大招后炉芯过热");
        } else crash();
    }
    private void crash(){
        attacks.cancel();automatic=false;
        boss.setPoolValue(1);
        enter("crash","crash",45,false);
    }
    boolean protectedNow(){return boss.level().getGameTime()<protectedUntil;}
    boolean cast(String command,boolean manual){
        if(!CASTS.contains(command)|| (protectedNow()&&(command.equals("charge")||command.equals("salvo"))))return false;
        if(manual){
            if(action.equals("death")||action.equals("crash")||action.equals("execute"))return false;
            automatic=false;attacks.cancel();
            boss.place(arena.CENTER.add(0,4,0),FORWARD);
        }
        if(command.equals("execute")){crash();return true;}
        var level=(ServerLevel)boss.level();var fx=new Signals(level);
        String next=command.equals("flash")?"blackflash":command;
        String clip=switch(next){
            case "barrage" -> "takeoff";
            case "sonic","pillarburn","rally" -> "roar";
            case "strafe" -> strafeSign>0?"bank_l":"bank_r";
            default -> next;
        };
        int length;
        if(next.equals("barrage")){
            Campaign c=Rainport.current(level);
            int diff=c==null?1:c.difficulty;
            barrageWaves=BossRules.barrageWaves(diff,c!=null&&c.cacheDestroyed());
            length=BossRules.barrageDuration(barrageWaves);
        }else{
            length=switch(next){
                case "sonic" -> 64;
                case "pillarburn" -> 56;
                case "rally" -> 51;
                case "strafe" -> 76;
                default -> ScorchwingEntity.DURATIONS[ScorchwingEntity.CLIPS.indexOf(next)];
            };
        }
        if(next.equals("strafe"))strafeSign=-strafeSign;
        enter(next,clip,length,false);
        attacks.prepare(level,fx,next,barrageWaves,strafeSign);
        if(next.equals("overheat")){
            if(PortHints.forLevel(level).attackText())fx.announce("炉芯过热 · 瞄准胸口下半部");
            fx.sound(boss.position(),SoundEvents.BEACON_ACTIVATE,.65f);
        }
        if(next.equals("dive")){
            heading=Arena.planar(attacks.diveAim(level).subtract(arena.CENTER));
        }
        return true;
    }
    void afterAttack(){
        attacks.endCast();
        if(phase==3 && !action.equals("blackflash"))majors++;
        if(automatic&&phase==3&&majors>=2){
            majors=0;cast("overheat",false);
        } else recover();
    }
    private void recover(){
        if(!automatic){enter("return","hover",32,false);return;}
        enter("recover","hover",BossRules.gap(phase,boss.remaining()<=boss.capacity()*.15f),false);
    }
    void onDamage(String part,float applied){
        if(applied<=0||!Float.isFinite(applied))return;
        var level=(ServerLevel)boss.level();
        if(action.equals("barrage")&&(part.equals("engine_l")||part.equals("engine_r"))){
            barrageEngineDamage+=applied;
            if(barrageEngineDamage>=BossRules.barrageBreakThreshold(boss.capacity())){
                attacks.cancel();
                var fx=new Signals(level);
                fx.burst(boss.part(part));
                fx.sound(boss.position(),SoundEvents.ANVIL_LAND,1.2f);
                fx.announce("引擎受损 · 高空轰炸被打断！");
                boss.place(new Vec3(boss.getX(),arena.Y,boss.getZ()),heading);
                enter("stun","stun",BossRules.BARRAGE_BREAK_STUN,false);
            }
        }else if(action.equals("rally")&&part.equals("head")&&age<46){
            rallyHeadDamage+=applied;
            if(rallyHeadDamage>=BossRules.rallyInterruptThreshold(boss.capacity())){
                attacks.cancel();
                var fx=new Signals(level);
                fx.burst(boss.part("head"));
                fx.sound(boss.position(),SoundEvents.IRON_GOLEM_DAMAGE,1.0f);
                fx.announce("战吼被打断！");
                enter("flinch","flinch",ScorchwingEntity.DURATIONS[ScorchwingEntity.CLIPS.indexOf("flinch")],false);
            }
        }
    }
    private void nextCast(){
        if(!automatic){standby();return;}
        if(phase==3 && !rageAnnounced && boss.remaining()<=boss.capacity()*.15f){
            rageAnnounced=true;enter("rage","rage",60,false);return;
        }
        Campaign c=Rainport.current((ServerLevel)boss.level());
        String[] order=BossRules.rotation(phase,c==null?0:c.difficulty);
        String next=order[sequence%order.length];
        if(next.equals("salvo") && c!=null && c.divertSalvo())next="dive";
        if(cast(next,false))sequence++;
    }
    private void move(double fraction,Vec3 to,Vec3 look){
        double u=Math.clamp(fraction,0d,1d);
        boss.place(origin.lerp(to,u*u*(3-2*u)),look);
    }
    private void showClip(){
        double f=(double)age/duration;
        double a=f*Math.PI*2;
        switch(boss.clip()){
            case "cruise","bank_l","bank_r" ->
                boss.place(arena.CENTER.add(8*Math.sin(a),9,8*Math.cos(a)),new Vec3(Math.cos(a),0,-Math.sin(a)));
            case "takeoff" -> boss.place(arena.CENTER.add(0,6*f*f,0),FORWARD);
            case "crash" -> move(f*2,arena.CENTER,FORWARD);
            case "rush" -> boss.place(arena.CENTER.add(0,1.6,20*f-10),FORWARD);
            default -> {}
        }
        if(age>=duration){enter("return","hover",32,false);}
    }
    private void circle(){
        double u=(double)age/duration;
        orbitAngle+=.025;
        Vec3 at=arena.CENTER.add(8*Math.sin(orbitAngle),rageAnnounced?5.5:9.0,8*Math.cos(orbitAngle));
        move(u,at,new Vec3(Math.cos(orbitAngle),0,-Math.sin(orbitAngle)));
    }
    void tick(ServerLevel level){
        Signals fx=new Signals(level);
        if(debug)fx.overlay(boss);
        if(automatic && Rainport.current(level)==null && Arena.players(level).isEmpty()){
            if(++emptyTicks>120){reset(level);return;}
        }else emptyTicks=0;
        age++;
        switch(action){
            case "standby" -> {}
            case "preview" -> showClip();
            case "landing" -> {
                move(age/42d,arena.CENTER,heading);
                if(age==32)fx.sound(arena.CENTER,SoundEvents.IRON_GOLEM_DAMAGE,.65f);
                if(age>=42)enter("landed","stun",0,false);
            }
            case "landed" -> {}
            case "takeoff" -> {
                move(age/42d,arena.CENTER.add(0,9,0),heading);
                if(age==12)fx.sound(boss.position(),SoundEvents.ENDER_DRAGON_FLAP,1);
                if(age>=duration) {
                    if(automatic)enter("orbit","cruise",48,false);
                    else recover();
                }
            }
            case "orbit" -> {circle();if(age>=duration)nextCast();}
            case "recover","return" -> {
                Vec3 dest=arena.CENTER.add(0,automatic?(rageAnnounced?4.5:6):4,0);
                move(age/(double)duration,dest,heading);
                if(age>=duration)nextCast();
            }
            case "phase" -> {
                move(age/55d,arena.CENTER.add(0,2.5,0),FORWARD);
                if(age==1)fx.sound(boss.position(),SoundEvents.ENDER_DRAGON_GROWL,.65f);
                if(age>=duration)nextCast();
            }
            case "charge" -> attacks.charge(level,fx,age,origin);
            case "rush" -> {
                attacks.rush(level,fx);
                if(action.equals("rush") && age>=duration)afterAttack();
            }
            case "impact","wall" -> {
                move(age/12d,new Vec3(origin.x,arena.Y,origin.z),heading);
                if(age>=duration) {
                    if(action.equals("impact")){
                        if(PortHints.forLevel(level).attackText())fx.announce("撞柱失衡 · 4 秒弱点窗口");
                        enter("stun","stun",BossRules.STUN,false);
                    } else afterAttack();
                }
            }
            case "stun" -> {
                if(age>=duration){
                    if(phase==3 && impactStun)majors++;
                    if(automatic && majors>=2){majors=0;cast("overheat",false);}
                    else enter("takeoff","takeoff",42,false);
                }
            }
            case "breath" -> {
                attacks.breath(level,fx,age,origin);
                if(age>=duration)afterAttack();
            }
            case "blackflash" -> {
                attacks.flash(level,fx,age);
                if(age>=duration)afterAttack();
            }
            case "salvo" -> {
                attacks.salvo(level,fx,age);
                if(age>=duration)afterAttack();
            }
            case "barrage" -> {
                if(!barrageCruising && age>=BossRules.BARRAGE_ASCENT){
                    barrageCruising=true;
                    boss.animate("cruise",false);
                }
                orbitAngle+=.045;
                attacks.barrage(level,fx,age,origin,orbitAngle,barrageWaves);
                if(age>=duration)afterAttack();
            }
            case "sonic" -> {
                attacks.sonic(level,fx,age,origin);
                if(age>=duration)afterAttack();
            }
            case "pillarburn" -> {
                attacks.pillarBurn(level,fx,age,origin);
                if(age>=duration)afterAttack();
            }
            case "rally" -> {
                attacks.rally(level,fx,age,origin);
                if(age>=duration)afterAttack();
            }
            case "strafe" -> {
                attacks.strafe(level,fx,age,origin);
                if(age>=duration)afterAttack();
            }
            case "flinch" -> {
                move(age/(double)duration,arena.CENTER.add(0,3.5,0),heading);
                if(age>=duration)recover();
            }
            case "overheat" -> {
                move(age/18d,arena.limit(new Vec3(origin.x,arena.Y+.65,origin.z),25),heading);
                if(age%3==0){
                    Vec3 core=boss.part("core");
                    if(PortHints.forLevel(level).otherAttackRings())
                        fx.ring(core,.85,Signals.CYAN,12,age*.12,false);
                    Signals.particles(level,ParticleTypes.CLOUD,core.x,core.y,core.z,4,.4,.35,.4,.03);
                }
                if(age>=duration)recover();
            }
            case "dive" -> {
                double u=age/60d;
                Vec3 dest=arena.CENTER.add(heading.scale(-9*Math.cos(Math.PI*u)))
                    .add(0,9-7*Math.sin(Math.PI*u),0);
                move(u*4,dest,heading);
                attacks.dive(level,fx,age);
                if(age==30)fx.sound(boss.position(),SoundEvents.ENDER_DRAGON_FLAP,1.15f);
                if(age>=duration)afterAttack();
            }
            case "rage" -> {
                if(age==1){
                    if(PortHints.forLevel(level).phaseText())fx.announce("最终狂暴 · 炉芯持续暴露");
                    fx.sound(boss.position(),SoundEvents.ENDER_DRAGON_GROWL,1);
                }
                if(age>=duration)nextCast();
            }
            case "crash" -> {
                move(age/21d,arena.CENTER,heading);
                if(age==21)fx.burst(arena.CENTER);
                if(age>=duration){
                    enter("execute","execute",0,false);fx.announce("灼翼已坠地 · 由玩家完成最后一击");
                }
            }
            case "execute" -> {
                if(age%40==0)fx.announce("等待最后一击");
            }
            case "death" -> {
                if(age==13 || age==31)fx.burst(boss.part("core"));
                if(age>=duration){
                    fx.announce("灼翼已被击败");
                    var campaign=Rainport.current(level);
                    if(campaign!=null)campaign.defeated(boss);
                    boss.discard();return;
                }
            }
            default -> throw new IllegalStateException(action);
        }
        attacks.residue(level,fx);
    }
}
