package com.sandrone.cs2ai;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

final class BotActions {
    enum Layer { IDLE, PATROL, SUPPLY, SEARCH, COMBAT, ORDER, EMERGENCY }
    private Layer layer = Layer.IDLE;
    private int since;
    private String reason = "初始", interrupted = "-", path = "-";
    private LivingEntity close;
    private int until;

    void change(Layer next, String why, int now) {
        if (next == layer && reason.equals(why)) return;
        interrupted = reason;
        since = now;
        layer = next;
        reason = why;
    }
    void path(String result) { path = result; }
    String describe(int now, int next) {
        return "优先级 " + layer.ordinal() + " " + reason + " " + Math.max(0, now - since)
                + "t 上一动作 " + interrupted + " 路径 " + path + " 下次决策 " + next;
    }
    boolean inCloseRange(LivingEntity target) { return close != null && close == target; }
    void leaveClose() { close = null; }
    boolean spacing(LivingEntity target, double distance, int now, boolean hold) {
        if (hold || target != close || !target.isAlive()) close = null;
        if (hold || !target.isAlive()) return false;
        if (close == null && distance < 1.5) {
            close = target;
            until = now + 10;
        }
        if (now >= until && distance > 2.25 || distance > 3) close = null;
        return close != null;
    }
    static Vec3 space(TrainingBot bot, LivingEntity target, java.util.function.Predicate<Vec3> allowed) {
        Vec3 away = bot.position().subtract(target.position()).multiply(1, 0, 1).normalize();
        if (away.lengthSqr() < .01) away = bot.getLookAngle().multiply(-1, 0, -1).normalize();
        for (double angle : new double[]{0, Math.PI / 3, -Math.PI / 3}) {
            Vec3 point = bot.position().add(away.yRot((float)angle).scale(2.5));
            if (allowed.test(point)) return point;
        }
        return null;
    }
}
