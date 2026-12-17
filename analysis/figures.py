"""Сравнение рассылок на 100 узлах при разных потерях и отказах."""

from bisect import bisect_right
from collections import defaultdict
from statistics import fmean

import matplotlib

matplotlib.use("Agg")
import matplotlib.pyplot as plt
from matplotlib.lines import Line2D

if __package__:
    from . import data
else:
    import data

ALGORITHMS = {
    "unicast": ("Unicast", "#2463b1"),
    "multicast": ("Multicast", "#008474"),
    "broadcast": ("Broadcast", "#da7600"),
    "gossip-push": ("Gossip push", "#c13562"),
    "gossip-push-pull": ("Gossip push-pull", "#7447b5"),
}
FOLDERS = {1: "1-pass", 3: "3-passes"}
INK = "#162940"
MUTED = "#50657e"
GRID = "#dce4ef"


def save(fig, path):
    path.parent.mkdir(parents=True, exist_ok=True)
    fig.savefig(path, dpi=180, bbox_inches="tight", facecolor="white")
    plt.close(fig)


def value(x, digits=1):
    return f"{x:,.{digits}f}".replace(",", " ").replace(".", ",")


def mean_legend(fig):
    items = [Line2D([], [], color=color, marker="o", ms=9, ls="none", label=name)
             for name, color in ALGORITHMS.values()]
    fig.legend(handles=items, loc="upper center", bbox_to_anchor=(.5, .995), ncol=5,
               frameon=False, handlelength=1, fontsize=17, labelcolor=INK)


def decorate(axis):
    axis.set_axisbelow(True)
    axis.grid(axis="y", color=GRID, lw=.7)
    axis.spines[["top", "right"]].set_visible(False)
    axis.spines[["left", "bottom"]].set_color("#bccadd")
    axis.tick_params(colors=MUTED, length=0, pad=5, labelsize=15)


def coverage_curve(runs):
    # Для каждого seed сначала усредняем пять сообщений, включая нулевой охват.
    arrivals = defaultdict(list)
    events = {0}
    for run in runs:
        events.add(run["deadline"])
        times = data.delivery_times(run)
        arrivals[run["seed"]].append((times, run["eligible"]))
        events.update(times)
    x = sorted(events)
    curves = {"mean": [], "min": [], "max": []}
    for t in x:
        means = [fmean(bisect_right(times, t) / n for times, n in messages) for messages in arrivals.values()]
        curves["mean"].append(fmean(means) * 100)
        curves["min"].append(min(means) * 100)
        curves["max"].append(max(means) * 100)
    return x, curves


def time_position(ms):
    # Первые 100 мс занимают 40% шкалы двухсекундного окна comparison.
    if ms <= 100:
        return .4 * ms / 100
    return .4 + .6 * (ms - 100) / 1900


def coverage_sheet(groups, mode, path):
    fig = plt.figure(figsize=(18, 12))
    fig.supxlabel("Время после публикации, мс", color=INK, fontsize=15)
    fig.supylabel("Охват, %", color=INK, fontsize=15, x=.005)
    ticks = [0, 100, 2000]
    # Отдельная ячейка на алгоритм, чтобы диапазоны не перекрывали друг друга.
    for col, loss in enumerate(data.LOSSES):
        left = .07 + col * .315
        grid = fig.add_gridspec(5, 3, left=left, right=left+.278, top=.91, bottom=.08,
                                hspace=.20, wspace=.14)

        for row, (algorithm, (name, color)) in enumerate(ALGORITHMS.items()):
            for j, failed in enumerate(data.FAILURES):
                ax = fig.add_subplot(grid[row, j])
                decorate(ax)
                sample = groups[mode, 100, loss, failed, algorithm]
                times, curves = coverage_curve(sample.values())
                x = [time_position(t) for t in times]
                ax.fill_between(x, curves["min"], curves["max"], step="post",
                                color=color, alpha=.22, lw=0)
                ax.axvline(.4, color=MUTED, lw=.8, ls=":")
                ax.step(x, curves["mean"], where="post", color=color, lw=2)
                ax.set(yticks=[0, 50, 100], ylim=(-5, 105), xlim=(0, 1))
                ax.set_xticks([time_position(t) for t in ticks], labels=ticks)
                ax.tick_params(labelbottom=row == len(ALGORITHMS) - 1, labelleft=j == 0, labelsize=14, pad=2)
                if row == len(ALGORITHMS) - 1:
                    ax.get_xticklabels()[-1].set_ha("right")
                if row == 0:
                    loss_label = f"Потери {loss:.0%}\n" if j == 1 else ""
                    ax.set_title(f"{loss_label}Отказы {failed:.0%}", fontsize=15, pad=7, color=INK)
                if col == 0 and j == 0:
                    ax.set_ylabel(name.removeprefix("Gossip "), labelpad=4, weight="bold", color=color, fontsize=15)
    save(fig, path)


def draw_means(axis, series, metric, index, color):
    scale = 100 if metric == "coverage" or metric.endswith("_success") else 1
    for i, row in enumerate(series):
        if row[metric + "_mean"] == "":
            continue
        x = i + (index - 2) * .16
        low, mean, high = (row[f"{metric}_{field}"] * scale for field in ("min", "mean", "max"))
        axis.vlines(x, low, high, color=color, linewidth=1.8, alpha=.8)
        axis.plot(x, mean, "o", ms=8, color=color, markeredgecolor="white", markeredgewidth=1, zorder=3)


def metrics_sheet(rows, mode, metrics, path):
    fig, axes = plt.subplots(len(metrics), len(data.LOSSES), figsize=(18, 12), sharey="row")
    fig.subplots_adjust(left=.065, right=.985, top=.88, bottom=.09, hspace=.30, wspace=.22)
    mean_legend(fig)
    for row, (metric, title) in enumerate(metrics):
        for col, loss in enumerate(data.LOSSES):
            ax = axes[row, col]
            decorate(ax)
            if row == 0:
                ax.set_title(f"Потери {loss:.0%}", weight="bold", fontsize=18, color=INK, pad=9)
            if col == 0:
                ax.set_ylabel(title, color=INK, fontsize=17)
            for index, (algorithm, (_, color)) in enumerate(ALGORITHMS.items()):
                series = [rows[mode, 100, loss, failed, algorithm] for failed in data.FAILURES]
                draw_means(ax, series, metric, index, color)
            ax.set_xticks(range(len(data.FAILURES)), labels=[f"{f:.0%}" for f in data.FAILURES])
            ax.set_xlim(-.48, 2.48)
            if metric == "coverage" or metric.endswith("_success"):
                ax.set(ylim=(-5, 105), yticks=[0, 25, 50, 75, 100])
            for boundary in (.5, 1.5):
                ax.axvline(boundary, color=GRID, lw=.8, zorder=0)
        if metric in data.TIMES or metric == "datagrams_sent":
            # Единая шкала для всех потерь, даже если на панели достигнут только один порог.
            ticks = [0, 1, 10, 100, 1000]
            if metric in data.TIMES:
                ticks[-1] = 2000
            else:
                maximum = max(r["datagrams_sent_max"] for r in rows.values() if data.mode(r) == mode)
                while ticks[-1] < maximum:
                    ticks.append(ticks[-1] * 10)
            ax = axes[row, 0]
            ax.set_yscale("symlog", linthresh=1)
            ax.set_yticks(ticks, labels=[value(t, 0) for t in ticks])
            ax.set_ylim(-.12, ticks[-1] * 1.5)
    fig.supxlabel("Доля отключённых узлов", color=INK, y=.01, fontsize=17)
    save(fig, path)


def node_traffic(runs, path):
    fig, axes = plt.subplots(len(runs), 2, squeeze=False, figsize=(15, 3.9 * len(runs) + 1.15),
                             sharey="col", layout="constrained")
    for row, run in zip(axes, runs):
        ids = range(run["nodes"])
        disabled = data.failed_nodes(run)
        for axis, key, heading in zip(row, ("outgoing", "incoming"), ("Отправлено", "Прочитано")):
            decorate(axis)
            axis.set_title(f'№ {run["id"]}  ·  {heading} {value(sum(run[key]), 0)}', weight="bold", color=INK, fontsize=16)
            axis.set(xlim=(-1, run["nodes"] - .2))
            axis.bar(ids, run[key], color=["#ef9b19"] + ["#2463b1"] * (len(ids) - 1), width=.76)
            axis.scatter(disabled, [0] * len(disabled), marker="x", s=36, color=MUTED, zorder=3, clip_on=False)
            axis.set_xticks(range(0, len(ids), max(1, len(ids) // 5)))
            axis.locator_params(axis="y", integer=True, nbins=6)
    for axis, key in zip(axes[0], ("outgoing", "incoming")):
        axis.set_ylim(0, max(1, max(max(run[key]) for run in runs) * 1.08))
    fig.supxlabel("ID узла", fontsize=16)
    fig.supylabel("Датаграммы, шт.", fontsize=16)
    save(fig, path)


def comparison(groups, summaries, output):
    rows = {data.comparison_key(row): row for row in summaries}
    for mode, directory in FOLDERS.items():
        folder = output / directory
        coverage_sheet(groups, mode, folder / "coverage.png")
        metrics_sheet(rows, mode, [("coverage", "Охват, %"), ("t90_ms_success", "Доля успехов T90, %"),
                                   ("t100_ms_success", "Доля успехов T100, %")], folder / "robustness.png")
        metrics_sheet(rows, mode, [("t90_ms", "T90, мс"), ("t100_ms", "T100, мс"),
                                   ("datagrams_sent", "Датаграммы")], folder / "timing-traffic.png")
    for algorithm in ("broadcast", "gossip-push"):
        runs = [groups[mode, 100, .15, .25, algorithm][2, 1] for mode in data.MODES]
        node_traffic(runs, output / "traffic" / f"{algorithm}.png")
