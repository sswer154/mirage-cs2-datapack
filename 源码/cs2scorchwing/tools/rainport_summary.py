"""Summarise Rainport V0.9.x server reports with Python 3.10+.

python -B tools/rainport_summary.py runs extra.json dot-evidence.json --out summary.md
"""

import argparse
from collections import defaultdict
from glob import has_magic, iglob
import json
from math import isfinite
from pathlib import Path
from statistics import median
import sys


DIFFICULTY = ("普通", "困难", "地狱")
OUTCOMES = {"win": "胜利", "loss": "战败", "abort": "中止"}
PARAMETERS = {"baseline": "基准", "mobHealth": "敌人生命", "mobDamage": "敌人伤害",
              "batchInterval": "批次间隔", "bossHealth": "灼翼生命"}
STAGES = ("全程", "雨夜泊位", "箱城龙息", "罐林火雨", "天台终局", "灼翼决战",
          "灼翼 P1", "灼翼 P2", "灼翼 P3")
# Four-player normal first-clear targets, in seconds. The boss is part of act four.
TARGETS = ((3000, 3600), (600, 720), (780, 900), (960, 1140), (660, 840), (180, 240))
MIN_RUNS = 5
TAIL_FIELDS = ("tailSpawnSeconds", "tailCombatSeconds", "tailCleanupSeconds")


def paths(items):
    for item in items:
        path = Path(item)
        if path.is_dir():
            yield from sorted(path.rglob("*.json"))
        elif not path.is_file() and has_magic(item):
            yield from sorted(map(Path, iglob(item, recursive=True)))
        else:
            yield path


def uint(value):
    return type(value) is int and 0 <= value <= 2**63 - 1


def reports(payload):
    """Accept a single report or the named anonymous groups in a Dot evidence bundle."""
    if not isinstance(payload, dict) or "anonymous_game_runs" not in payload:
        yield payload
        return
    # Never search arbitrary fields for runs. In particular, logs are not reports.
    groups = payload["anonymous_game_runs"]
    if isinstance(groups, dict):
        groups = groups.values()
    elif not isinstance(groups, list):
        yield None
        return
    for batch in groups:
        if isinstance(batch, list):
            yield from batch
        else:
            yield batch


def valid(doc):
    """Read only the schema fields used by the report. No free-form text is rendered."""
    if not isinstance(doc, dict) or doc.get("schema") != 9:
        return False
    if not isinstance(doc["runId"], str) or not doc["runId"].strip():
        return False
    if not uint(doc["party"]) or doc["party"] not in range(1, 5):
        return False
    if doc["difficulty"] not in DIFFICULTY or doc["outcome"] not in OUTCOMES:
        return False
    if type(doc.get("completeRun", True)) is not bool:
        return False
    if type(doc["simulated"]) is not bool or type(doc["training"]) is not bool or not all(
            uint(doc[k]) for k in ("retries", "cleared", "totalSeconds", "bossSeconds", "flags")):
        return False
    for key, size in (("actSeconds", 4), ("phaseSeconds", 3)):
        series = doc[key]
        if not isinstance(series, list) or len(series) != size or not all(map(uint, series)):
            return False
    tuning = doc["tuning"]
    if tuning["parameter"] not in PARAMETERS or not uint(tuning["act"]) or not uint(tuning["percent"]):
        return False
    if tuning["parameter"] == "baseline":
        if (tuning["act"], tuning["percent"]) != (0, 100):
            return False
    elif not (1 <= tuning["act"] <= 4 and 80 <= tuning["percent"] <= 120):
        return False
    members = doc["members"]
    if not isinstance(members, list) or not 1 <= len(members) <= doc["party"]:
        return False
    if len({m["slot"] for m in members}) != len(members):
        return False
    for m in members:
        if not all(uint(m[k]) for k in ("slot", "downs", "rescues", "tickets", "refills", "income", "spent")):
            return False
        if type(m["quit"]) is not bool or type(m["offline"]) is not bool:
            return False
    if not isinstance(doc["waves"], list):
        return False
    for wave in doc["waves"]:
        if not uint(wave["wave"]) or not 1 <= wave["wave"] <= 15 or not uint(wave["attempt"]):
            return False
        if type(wave["cleared"]) is not bool or type(wave["rolledBack"]) is not bool:
            return False
        for k in ("seconds", "tailSeconds", *TAIL_FIELDS):
            if k in TAIL_FIELDS and k not in wave:
                continue
            value = wave[k]
            if type(value) not in (int, float) or not isfinite(value) or not 0 <= value <= 2**63 - 1:
                return False
    return True


def complete_win(doc):
    """An explicit negative flag vetoes a run. A positive flag still needs wave evidence."""
    if (doc["outcome"] != "win" or not doc.get("completeRun", True) or doc["cleared"] != 15
            or doc["totalSeconds"] <= 0 or doc["bossSeconds"] <= 0):
        return False
    accepted = [w for w in doc["waves"] if not w["rolledBack"]]
    return all(w["cleared"] for w in accepted) and [w["wave"] for w in accepted] == list(range(1, 16))


def cohort(doc):
    tuning = doc["tuning"]
    partial = len(doc["members"]) != doc["party"] or any(
        m["quit"] or m["offline"] for m in doc["members"])
    return (doc["simulated"], doc["training"], tuning["parameter"], tuning["act"], tuning["percent"],
            doc["outcome"], complete_win(doc), doc["retries"], partial, doc["party"],
            DIFFICULTY.index(doc["difficulty"]))


def collect(inputs):
    seen, groups = set(), defaultdict(list)
    duplicate = ignored = 0
    for path in paths(inputs):
        try:
            if path.suffix.lower() != ".json" or not path.is_file():
                ignored += 1
                continue
            payload = json.loads(path.read_text(encoding="utf-8-sig"))
        except (OSError, ValueError, OverflowError, RecursionError):
            ignored += 1
            continue
        for doc in reports(payload):
            # One malformed record must not discard later groups in the same attachment.
            try:
                if not valid(doc):
                    ignored += 1
                    continue
                group = cohort(doc)
                key = doc["runId"].strip()
            except (ValueError, KeyError, TypeError, OverflowError, RecursionError):
                ignored += 1
                continue
            if key in seen:
                duplicate += 1
                continue
            seen.add(key)
            groups[group].append(doc)
    return groups, duplicate, ignored


def number(value):
    return f"{value:.2f}".rstrip("0").rstrip(".")


def duration(seconds):
    minutes, rest = divmod(seconds, 60)
    return f"{int(minutes):02d}:{int(rest):02d}" + (".5" if rest % 1 else "")


def sample(n):
    return str(n) if n >= MIN_RUNS else f"{n}（样本不足）"


def describe(values):
    if not values:
        return "—"
    return f"{number(median(values))}（{sample(len(values))}）"


def timing(runs, compare):
    yield "| 环节 | 有效局数 | 用时中位数 |" + (" 首通目标 | 目标中点 | 对照 |" if compare else "")
    yield "|---|---:|---:|" + ("---:|---:|---|" if compare else "")
    times = [(r["totalSeconds"], *r["actSeconds"], r["bossSeconds"], *r["phaseSeconds"]) for r in runs]
    for i, name in enumerate(STAGES):
        values = [row[i] for row in times if row[i] > 0]
        actual = duration(median(values)) if values else "—"
        row = f"| {name} | {sample(len(values))} | {actual} |"
        if not compare:
            yield row
            continue
        interval = midpoint = note = "—"
        if i < len(TARGETS):
            low, high = TARGETS[i]
            interval = f"{duration(low)}–{duration(high)}"
            midpoint = duration((low + high) / 2)
            if len(values) >= MIN_RUNS:
                t = median(values)
                note = "偏短" if t < low else "偏长" if t > high else "区间内"
        yield row + f" {interval} | {midpoint} | {note} |"


def wave_timing(runs):
    per_wave = defaultdict(list)
    rollback = incomplete = 0
    for run in runs:
        # If multiple clear records survive, retain only the final successful attempt per wave.
        final = {}
        for wave in run["waves"]:
            if wave["rolledBack"]:
                rollback += 1
            elif not wave["cleared"]:
                incomplete += 1
            else:
                n = wave["wave"]
                if n not in final or wave["attempt"] >= final[n]["attempt"]:
                    final[n] = wave
        for n, wave in final.items():
            per_wave[n].append(wave)
    yield f"已排除 {rollback} 条回滚波次和 {incomplete} 条未清波记录。"
    if not per_wave:
        yield "没有有效清波记录。"
        return
    yield ""
    yield "各项为中位秒数，括号内为样本数。从剩余配额降至两名以内开始计时，包含等待敌人生成、战斗和清场。"
    yield ""
    yield "| 波次 | 清波用时 | 收尾总计 | 等待最后一名生成 | 全部生成至最后一名阵亡 | 敌人清空至放行 |"
    yield "|---:|---:|---:|---:|---:|---:|"
    for n, rows in sorted(per_wave.items()):
        times = [w["seconds"] for w in rows]
        tails = [w["tailSeconds"] for w in rows
                 if w["tailSeconds"] > 0 or any(field in w for field in TAIL_FIELDS)]
        segments = [describe([w[field] for w in rows if field in w]) for field in TAIL_FIELDS]
        yield "| " + " | ".join([str(n), describe(times), describe(tails), *segments]) + " |"


def section(key, runs):
    simulated, training, param, act, percent, outcome, complete, retries, partial, party, difficulty = key
    standard = complete and not simulated and not training and param == "baseline" and retries == 0 and not partial
    tuning = "基准" if param == "baseline" else f"试调第 {act} 幕{PARAMETERS[param]} ×{percent}%"
    labels = [f"{party} 人{DIFFICULTY[difficulty]}", OUTCOMES[outcome], f"重试 {retries} 次", tuning]
    if simulated:
        labels.append("含模拟玩家")
    if outcome == "win" and not complete:
        labels.append("通关记录不完整")
    if training:
        labels.append("训练局")
    if partial:
        labels.append("离队或结算时缺员")
    yield "## " + " · ".join(labels)
    yield ""
    state = "，样本不足" if len(runs) < MIN_RUNS else ""
    yield f"共 {len(runs)} 局{state}。以下均按局取中位数。"
    yield ""
    yield from timing(runs, standard and party == 4 and difficulty == 0)
    yield ""

    def metric(field, per_member=False):
        values = []
        for run in runs:
            team = run["members"]
            total = sum(m[field] for m in team)
            values.append(total / len(team) if per_member else total)
        return number(median(values))

    yield "| 清波数 | 团队补弹 | 倒地 | 救援 | 用券复活 | 人均收入 | 人均消费 |" + (" 全归属人均参考 |" if standard else "")
    yield "|---:|---:|---:|---:|---:|---:|---:|" + ("---:|" if standard else "")
    reference = (4800, 4400, 4200, 4000)[party - 1] + 262 * difficulty
    cleared = number(median(min(r["cleared"], 15) for r in runs))
    yield (f"| {cleared} | {metric('refills')} | {metric('downs')} | {metric('rescues')} | "
           f"{metric('tickets')} | {metric('income', True)} | {metric('spent', True)} |"
           + (f" {reference} |" if standard else ""))
    yield ""
    yield "下表按席位记录首次发生时间，单位为秒，括号内为样本数。空盒指至少一种口径的备弹耗尽，枪内可能仍有子弹。首次购买含后来撤销的交易。"
    yield ""
    yield "| 首次买甲 | 首次购券 | 首次空盒 | 空盒累计 | 打开商店累计 | 倒地累计 |"
    yield "|---:|---:|---:|---:|---:|---:|"
    def numeric(v):
        return type(v) in (int, float) and 0 <= v <= 2**53
    def first(item):
        for run in runs:
            firsts = {}
            entries = run.get("transactions")
            if not isinstance(entries, list):
                continue
            for row in entries:
                if (isinstance(row, dict) and row.get("item") == item and uint(row.get("slot"))
                        and numeric(row.get("elapsed"))):
                    firsts.setdefault(row["slot"], row["elapsed"])
            yield from firsts.values()
    members = [m for run in runs for m in run["members"]]
    cells = [describe(list(first(item))) for item in ("armor", "ticket")]
    for key in ("firstEmptyReserveSecond", "emptyReserveSeconds", "shopSeconds", "downSeconds"):
        cells.append(describe([m[key] for m in members if numeric(m.get(key))]))
    yield "| " + " | ".join(cells) + " |"
    yield ""
    yield from wave_timing(runs)
    yield ""


def markdown(groups, duplicate, ignored):
    count = sum(map(len, groups.values()))
    yield "# 雨夜临港 V0.9.3 联测汇总"
    yield ""
    yield f"纳入 {count} 局，按局号跳过 {duplicate} 份重复报告，忽略 {ignored} 份无效记录或其他格式文件。"
    yield ""
    if not count:
        yield "没有可汇总的第 9 版战役报告。请提供服务器 runs 目录、单局 JSON 或 Dot 证据 JSON。"
        return
    yield "- 按人数、难度、结局、重试次数和试调参数分组，训练或缺员局单列。每组或每项少于 5 局仅供观察。"
    yield "- 同局号保留第一份有效报告。只统计已清空且未回滚的波次，每波保留最后一次成功记录。"
    yield "- 分幕和灼翼时长按分钟和秒显示，含重试。灼翼计入第四幕。旧版未记录的收尾分段显示为 —，新版分段为 0 秒时计入中位数。"
    yield "- 完整通关要求按顺序清空 15 波，整局和灼翼用时均大于零。模拟局和记录不完整的胜利局均单列，不与首通目标和收入基准比较。"
    yield "- 首通目标只适用于四人普通难度、全员在场、无重试的真人标准通关局。目标中点来自设计区间。"
    yield "- 补弹、倒地、救援、用券为全队次数。收入和消费按当局记录席位求平均，再取各局中位数。"
    yield "- 人均参考假设全部主线击杀均有归属。环境击杀等会降低实得，低于参考值不能单独认定为异常。"
    yield ""
    for key, runs in sorted(groups.items()):
        yield from section(key, runs)


def main():
    parser = argparse.ArgumentParser(description="汇总雨夜临港 V0.9.x 匿名联测数据。")
    parser.add_argument("inputs", nargs="+", help="战役报告 JSON、Dot 证据 JSON、通配符或 runs 目录")
    parser.add_argument("--out", type=Path, help="UTF-8 Markdown 文件，默认输出到终端")
    args = parser.parse_args()
    if args.out and args.out.suffix.lower() == ".json":
        parser.error("请将汇总输出到 Markdown 文件，避免覆盖原始记录。")
    try:
        groups, duplicate, ignored = collect(args.inputs)
        result = "\n".join(markdown(groups, duplicate, ignored)).rstrip() + "\n"
        if args.out:
            args.out.parent.mkdir(parents=True, exist_ok=True)
            args.out.write_text(result, encoding="utf-8", newline="\n")
        else:
            if hasattr(sys.stdout, "reconfigure"):
                sys.stdout.reconfigure(encoding="utf-8")
            sys.stdout.write(result)
    except OSError:
        parser.exit(2, "无法读写报告，请检查输入和输出路径。\n")
    return 0 if groups else 1


if __name__ == "__main__":
    raise SystemExit(main())
