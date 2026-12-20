package com.sandrone.scorchwing;

import java.util.Locale;

/** Normal difficulty, #1184. Attributes are keyed to the ordinary unit of the current act. */
enum PortKind {
    VOLATILE(1.20, .90), BULWARK(1.15, .75), HUNTER(.85, 1.25), CINDER(1.10, .95),
    SPOTTER(.80, .95), WINCH(1.15, .90), BREAKER(1.65, .75);

    final String id = name().toLowerCase(Locale.ROOT);
    final double health, speed;
    PortKind(double health, double speed) {this.health=health; this.speed=speed;}
    boolean heavy() {return this==BULWARK || this==BREAKER;}
    static int base(int act) {return 30+act*15;}
    float hp(int act) {return (float)(base(act)*health);}
    double movement() {return .3045*speed;}
    int armor(int act) {return heavy() ? 6+2*act : Math.min(5,2*(act-1));}
    static float melee(int act) {return 3.5f+.5f*act;}
    int windup() {
        return switch(this) {
            case VOLATILE -> 50;
            case BULWARK -> 12;
            case HUNTER -> 20;
            case SPOTTER -> 60;
            default -> 30;
        };
    }
    int skill() {
        return switch(this) {
            case VOLATILE -> 16;
            case HUNTER -> 11;
            case CINDER -> 24;
            case WINCH -> 20;
            case BREAKER -> 17;
            default -> 12;
        };
    }
    int ticks(String clip) {
        return switch(clip) {
            case "windup" -> windup();
            case "skill" -> skill();
            case "attack" -> 14;
            case "hit" -> 6;
            case "death" -> 16;
            case "walk" -> this==HUNTER ? 11 : heavy() || this==WINCH ? 19 : 14;
            case "idle" -> this==HUNTER ? 48 : 64;
            case "stun" -> 20;
            default -> throw new IllegalArgumentException(clip);
        };
    }
}
