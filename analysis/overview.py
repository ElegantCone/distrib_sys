import argparse
import csv
from collections import defaultdict
from itertools import product
from pathlib import Path
from statistics import mean, median

if __package__:
    from . import data, figures
else:
    import data
    import figures

import matplotlib.pyplot as plt

BLUE, TEAL = "#3466a2", "#007969"


def describe(items):
    times = [float(r["t90_ms"]) for r in items if r["t90_ms"]]
    return dict(messages=len(items), coverage_pct=100 * mean(float(r["coverage"]) for r in items),
                hit90=len(times), hit100=sum(bool(r["t100_ms"]) for r in items),
                median_t90_ms=median(times) if times else "",
                mean_datagrams=mean(int(r["datagrams_sent"]) for r in items),
                zero=sum(r["reached"] == "0" for r in items),
                missed_copies=sum(int(r["unobserved_copies"]) for r in items))


def by_mode(rows):
    groups = defaultdict(list)
    for row in rows:
        groups[row["algorithm"], data.mode(row)].append(row)
    return {(a, m): groups[a, m] for a, m in product(data.ALGORITHMS, data.MODES)}


def seed_means(rows, field):
    samples = defaultdict(list)
    for row in rows:
        if row[field] != "":
            samples[row["seed"]].append(float(row[field]))
    return [mean(values) for values in samples.values()]


def positions(rows):
    groups = defaultdict(list)
    previous = ""
    for row in rows:
        if int(row["message_index"]) == 1:
            after_gossip = previous.startswith("gossip")
            previous = row["algorithm"]
        if row["algorithm"] in data.DIRECT:
            groups[row["algorithm"], after_gossip, int(row["message_index"])].append(row)

    table = []
    for algorithm, gossip, index in product(data.DIRECT, (True, False), range(1, 6)):
        sample = groups[algorithm, gossip, index]
        if sample:
            table.append(dict(algorithm=algorithm, after_gossip=int(gossip), message_index=index, **describe(sample)))
    return table


def draw_overview(trials, path):
    metrics = [
        ("coverage_mean", "Охват, %", [0, 25, 50, 75, 100]),
        ("t90_ms_success", "Успех T90, %", [0, 25, 50, 75, 100]),
        ("t100_ms_success", "Успех T100, %", [0, 25, 50, 75, 100]),
        ("t90_ms_mean", "T90, мс", [1, 10, 100, 1000]),
        ("datagrams_sent_mean", "Датаграммы", [1, 100, 10000]),
    ]
    groups = by_mode(trials)
    fig, axes = plt.subplots(1, len(metrics), figsize=(17, 8), sharey=True)
    fig.subplots_adjust(left=.15, right=.95, top=.88, wspace=.68)
    labels = [f"{figures.ALGORITHMS[a][0]}   ×{m}" for a, m in groups]
    axes[0].set_yticks(range(len(labels)), labels=labels, fontsize=15)
    axes[0].set_ylim(len(labels) - .4, -.6)
    for ax, (field, title, ticks) in zip(axes, metrics):
        percent = ticks[0] == 0
        ax.set_title(title, fontsize=16, weight="bold", pad=12, color=figures.INK)
        if percent:
            ax.set_xlim(-3, 103)
        else:
            ax.set_xscale("log")
        ax.spines[:].set_visible(False)
        ax.tick_params(which="both", length=0, colors=figures.MUTED, pad=5)
        ax.grid(axis="x", color=figures.GRID)
        ax.set_axisbelow(True)
        for i, ((_, mode), rows) in enumerate(groups.items()):
            color = BLUE if mode == 1 else TEAL
            if mode == 1 and i:
                ax.axhline(i - .5, color=figures.GRID, xmax=1.36, clip_on=False)
            values = [v * (100 if percent else 1) for v in seed_means(rows, field)]
            if not values:
                continue
            avg = mean(values)
            ax.hlines(i, min(values), max(values), color=color, lw=2.3)
            ax.plot(avg, i, "o", color=color, ms=9, markeredgecolor="white")
            digits = 0 if field == "datagrams_sent_mean" else 2 if field == "coverage_mean" else 1
            ax.text(1.45, i, figures.value(avg, digits), transform=ax.get_yaxis_transform(),
                    color=figures.INK, va="center", ha="right", fontsize=15)
        ax.set_xticks(ticks, labels=[figures.value(t, 0) for t in ticks], fontsize=12)
    figures.save(fig, path)


def overview_trials(rows):
    for i, row in enumerate(rows):
        if int(row["pause_ms"]) != (2000 if i else 0):
            raise ValueError(f"Проверьте паузу перед публикацией №{i + 1}")
    return list(data.trial_rows(rows))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("input", type=Path, help="каталог серии с журналами в raw/")
    root = parser.parse_args().input
    processed = root / "processed"
    try:
        rows = list(data.run_rows(root))
        data.group_comparison(data.load_runs(root, rows).values())
        trials = overview_trials(rows)
        processed.mkdir(exist_ok=True)
        stress = [r for r in rows if float(r["failed"]) == .5 and float(r["loss"]) == .3]
        for name, sample in (("overview", rows), ("loss30-failed50", stress)):
            table = [dict(algorithm=a, mode=m, **describe(items)) for (a, m), items in by_mode(sample).items()]
            data.write_csv(processed / f"{name}.csv", table)
        data.write_csv(processed / "position.csv", positions(rows))
        draw_overview(trials, root / "figures/overview.png")
    except (OSError, KeyError, ValueError, csv.Error) as error:
        parser.error(f"Ошибка при построении обзора: {error}")


if __name__ == "__main__":
    main()
