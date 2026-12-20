package com.sandrone.cs2ai;

import java.util.List;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;

final class RaidRecordRegression {
    private static void check(boolean ok, String name) {
        if (!ok) throw new AssertionError(name);
    }

    private static RaidRecords.Result outcome(String result, String version, int party, int stage, int ticks,
                                              boolean clear, boolean arrived, boolean everyone) {
        return new RaidRecords.Result(UUID.randomUUID(), version, party, stage, ticks, result, clear, arrived,
                everyone, 3, 2, 0, 5, 7, new RaidCollectibles.Tally(3, 1200));
    }

    static void run() {
        var id = UUID.randomUUID();
        var other = UUID.randomUUID();
        var records = new RaidRecords();
        check(records.firstVisit(id) && !records.firstVisit(id), "guide once per player");
        check(RaidGuide.steps().size() == 4 && RaidGuide.steps().stream().map(RaidGuide.Step::slot)
                .distinct().count() == 4, "separate tutorial cards");
        check(RaidStatus.summary(4, 2, false, "").contains("已满")
                && RaidStatus.summary(4, 2, true, "").contains("继续配装")
                && RaidStatus.summary(2, 1, false, "突袭进行中").contains("进行中")
                && RaidStatus.summary(0, 0, false, "地图未就绪").contains("未就绪")
                && RaidStatus.summary(1, 0, false, "").contains("可加入"), "live join state");
        var win = outcome("撤离", "3.1-doors", 2, 7, 1201, true, true, true);
        var first = records.record(id, win);
        check(first.getString("Time").equals("01:00.05") && first.getString("Awards").contains("全员撤离")
                && first.getString("Awards").contains("无倒地") && first.getInt("Helped") == 2
                && first.getInt("Rescues") == 3 && first.getInt("Searched") == 5, "personal contributions");
        check(first.getInt("CollectionCount") == 3 && first.getInt("CollectionPoints") == 1200, "personal haul");
        check(records.record(id, win) == null && records.history(id).getInt("Runs") == 1
                && records.history(id).getLong("CollectionPoints") == 1200, "settle once");
        for (var reason : List.of("团灭", "超时", "放弃", "管理终止", "退出", "停服", "异常")) {
            var fail = outcome(reason, "3.1-doors", 2, 7, 10, false, false, false);
            var row = records.record(id, fail);
            check(row.getString("Awards").isEmpty() && row.getString("Result").equals(reason)
                    && row.getInt("Stage") == 7 && row.getInt("CollectionPoints") == 0
                    && row.getInt("CollectionCount") == 0, "failure retained without cargo: " + reason);
        }
        var absent = outcome("他人撤离", "3.1-doors", 2, 7, 20, true, false, false);
        check(records.record(other, absent).getString("Awards").isEmpty() && !records.firstVisit(other)
                && records.history(other).getCompound("Best").isEmpty()
                && records.history(other).getLong("CollectionPoints") == 0, "no award by proxy");
        records = RaidRecords.load(records.save(new CompoundTag(), null));
        check(records.history(id).getLong("CollectionPoints") == 1200
                && records.history(id).getLong("CollectionCount") == 3, "persistent personal haul");
        check(!records.firstVisit(id) && records.history(id).getCompound("Best").getInt(win.category()) == 1201,
                "reload and no PB on failure");
        for (var alternate : List.of(outcome("撤离", "4.1", 2, 7, 110, true, true, false),
                outcome("撤离", "3.1-doors", 1, 7, 150, true, true, true),
                outcome("撤离", "3.1-doors", 2, 3, 200, true, true, true))) records.record(id, alternate);
        check(records.history(id).getCompound("Best").getAllKeys().size() == 4, "separate comparable categories");
        var pb = records.record(id, outcome("撤离", "3.1-doors", 2, 7, 1200, true, true, false));
        check(pb.getString("Comparison").contains("00:00.05") && !pb.getString("Awards").contains("全员撤离"),
                "improvement and no group achievement");
        for (int i = 0; i < 25; i++) records.record(id, outcome("撤离", "3.1-doors", 2, 7, 1500, true, true, false));
        var saved = RaidRecords.load(records.save(new CompoundTag(), null)).history(id);
        check(saved.getLong("CollectionPoints") == 30L * 1200, "career haul persists beyond recent window");
        check(saved.getCompound("Best").getInt(win.category()) == 1200
                && saved.getList("Recent", Tag.TAG_COMPOUND).size() == 20, "bounded history keeps older best");
        System.out.println("RaidRecordRegression PASS (guide, queue, failures, achievements, PB, persistence)");
    }
}
