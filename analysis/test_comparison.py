import unittest
from unittest.mock import patch
from itertools import product
from pathlib import Path
from tempfile import TemporaryDirectory

from analysis import data, figures, overview, plot


def series():
    messages = []
    for seed, algorithm, mode, loss, failed in product(
            range(1, 6), figures.ALGORITHMS, (1, 3), (0, .15, .30), (0, .25, .50)):
        settings = {"contacts": mode, "gossip_interval_ms": 20} if algorithm.startswith("gossip") else {
            "passes": mode, "pass_interval_ms": 20}
        if algorithm == "multicast":
            settings["groups"] = 4
        count = round(100 * failed)
        for index in range(1, 6):
            messages.append(dict(id=len(messages) + 1, trial_id=len(messages) // 5 + 1, message_index=index,
                                 nodes=100, deadline=2000, algorithm=algorithm, seed=str(seed),
                                 loss=loss, failed=failed, times=[0] + [-1] * count + [None] * (99 - count),
                                 **settings))
    return messages


class ComparisonTest(unittest.TestCase):
    def test_overview_keeps_zeroes_and_ignores_missing_times(self):
        samples = [{"seed": "1", "value": v} for v in (0, 10, "")]
        samples.append({"seed": "2", "value": ""})
        self.assertEqual(overview.seed_means(samples, "value"), [5])

    def test_previous_algorithm_applies_to_the_whole_trial(self):
        rows = [dict(algorithm=a, message_index=i, coverage="1", seed="1", reached="1",
                     t90_ms="1", t100_ms="1", datagrams_sent="1", unobserved_copies="0")
                for a in ("unicast", "gossip-push", "unicast") for i in range(1, 6)]
        rows[10]["coverage"] = "0"
        table = overview.positions(rows)
        self.assertEqual(len(table), 10)
        self.assertEqual([r["coverage_pct"] for r in table if r["after_gossip"]], [0, 100, 100, 100, 100])
        self.assertEqual([r["coverage_pct"] for r in table if not r["after_gossip"]], [100] * 5)

    def test_traffic_plot_only_labels_data(self):
        run = dict(id=1, algorithm="unicast", nodes=3, times=[0, None, -1],
                   outgoing=[2, 0, 0], incoming=[0, 0, 0])
        with patch.object(figures, "save") as save:
            figures.node_traffic([run], Path("traffic.png"))
        fig = save.call_args.args[0]
        self.addCleanup(figures.plt.close, fig)
        self.assertEqual([t.get_text() for t in fig.texts], ["ID узла", "Датаграммы, шт."])
        for axis in fig.axes:
            self.assertFalse(axis.texts)
            self.assertIn("№ 1", axis.get_title())

    def test_matrix(self):
        messages = series()
        groups = data.group_comparison(messages)
        self.assertEqual(len(groups), 90)
        self.assertTrue(all(len(group) == 25 for group in groups.values()))
        with self.assertRaises(ValueError):
            data.group_comparison(messages[:-1])
        for bad in (dict(message_index=1), dict(trial_id=2), dict(seed="2"), dict(nodes=128), dict(deadline=1000)):
            with self.subTest(bad=bad), self.assertRaises(ValueError):
                data.group_comparison([messages[0], messages[1] | bad, *messages[2:]])
        failed = next(m for m in messages if m["failed"] and m["message_index"] == 2)
        failed["times"][1], failed["times"][-1] = None, -1
        with self.assertRaisesRegex(ValueError, "отключённых"):
            data.group_comparison(messages)

    def test_seed_means_and_conditional_times(self):
        rows = []
        for seed, index in product(range(1, 6), repeat=2):
            # Первый seed дал один успех, второй — пять. Остальные не достигли порога.
            time = 10 if seed == index == 1 else 30 if seed == 2 else ""
            rows.append(dict(dict.fromkeys(data.CONFIG, ""), trial_id=seed, seed=seed, message_index=index,
                             coverage=int(bool(time)), t90_ms=time, t99_ms=time, t100_ms=time,
                             datagrams_sent=seed, udp_payload_bytes=64 * seed))
        with TemporaryDirectory() as output:
            result, = plot.summarize(rows, Path(output))
            trials = list(data.read_csv(Path(output) / "trials.csv"))
        self.assertEqual(len(trials), 5)
        self.assertEqual(trials[0]["t90_ms_success"], "0.2")
        self.assertEqual(trials[2]["t90_ms_mean"], "")
        self.assertEqual((result["runs"], result["messages"]), (5, 25))
        self.assertEqual(result["t100_ms_runs"], 2)
        self.assertEqual(result["t90_ms_mean"], 20)
        self.assertEqual(result["t100_ms_success"], 6 / 25)
        self.assertEqual(result["coverage_median"], 0)
        self.assertEqual(result["coverage_q3"], .2)
        self.assertEqual(result["datagrams_sent_mean"], 3)
        curves = figures.coverage_curve([dict(seed=r["seed"], deadline=2000, eligible=1,
                                             times=[0, r["t90_ms"] or None]) for r in rows])[1]
        self.assertEqual(set(curves), {"mean", "min", "max"})
        self.assertEqual(curves["min"][-1], 0)
        self.assertEqual(curves["max"][-1], 100)
        self.assertEqual(curves["mean"][-1], 24)

    def test_current_format_and_metadata(self):
        row = dict(dict.fromkeys((*data.SETTINGS, *data.TIMES), ""), **dict.fromkeys(data.COUNTERS, "0"),
                   run_id="1", trial_id="1", message_index="1", nodes="2", algorithm="unicast", seed="7",
                   loss="0", failed="0", eligible="1", reached="0", coverage="0", deadline_ms="2000")
        with TemporaryDirectory() as output:
            directory = Path(output)
            for field in ("trial_id", "message_index"):
                with self.subTest(field=field), self.assertRaisesRegex(ValueError, "Несовместимый формат"):
                    data.read_runs(directory, [{k: v for k, v in row.items() if k != field}])
            metadata = directory / "environment.txt"
            for contents, error in (("planned_runs=1", "Несовместимый формат"),
                                    ("planned_runs=1\nplanned_messages=2", "не завершена"),
                                    ("planned_runs=2\nplanned_messages=1", "Число прогонов")):
                metadata.write_text(contents, encoding="utf-8")
                with self.subTest(contents=contents), self.assertRaisesRegex(ValueError, error):
                    data.read_runs(directory, [row])
            metadata.write_text("planned_runs=1\nplanned_messages=1", encoding="utf-8")
            self.assertEqual(data.read_runs(directory, [row])[1]["message_index"], 1)

    def test_single_run_layout(self):
        with TemporaryDirectory() as output:
            series = Path(output)
            raw = series / "raw"
            raw.mkdir()
            (series / "environment.txt").write_text("planned_messages=1\nplanned_runs=1\n", encoding="utf-8")
            row = dict(dict.fromkeys(data.CONFIG, ""), **dict.fromkeys(data.COUNTERS, 0))
            row.update(run_id=1, trial_id=1, message_index=1, nodes=2, seed=7, algorithm="unicast",
                       passes=1, pass_interval_ms=20, deadline_ms=2000, loss=0, failed=0,
                       eligible=1, reached=1, coverage=1, t90_ms=5, t99_ms=5, t100_ms=5,
                       datagrams_sent=1, data_sent=1, udp_payload_bytes=64, received_copies=1)
            data.write_csv(raw / "runs.csv", [row])
            data.write_csv(raw / "arrivals.csv", [
                dict(run_id=1, node_id=1, first_received_ms=5, status="received")])
            data.write_csv(raw / "traffic.csv", [
                dict(run_id=1, node_id=0, data_sent=1, pull_sent=0, outgoing_bytes=64, received_copies=0, incoming_bytes=0),
                dict(run_id=1, node_id=1, data_sent=0, pull_sent=0, outgoing_bytes=0, received_copies=1, incoming_bytes=64)])
            charts = series / "custom charts"
            with patch("sys.argv", ["plot.py", str(series), "--figures", "--out", str(charts)]):
                plot.main()
            self.assertTrue((charts / "traffic.png").is_file())
            self.assertFalse((series / "processed").exists())
            with patch("sys.argv", ["plot.py", str(series)]):
                plot.main()
            self.assertEqual({p.name for p in raw.iterdir()}, {"runs.csv", "arrivals.csv", "traffic.csv"})
            self.assertEqual({p.name for p in (series / "processed").iterdir()}, {"trials.csv", "summary.csv"})
            self.assertFalse((series / "figures").exists())
            self.assertEqual(data.load_runs(series)[1]["times"], [0, 5])


class SummaryTest(unittest.TestCase):
    def test_quartiles_are_calculated_across_trials(self):
        rows = []
        for seed in range(1, 6):
            for index in range(1, 6):
                sent = 10 * seed + index
                rows.append(dict(dict.fromkeys(data.CONFIG, ""), trial_id=seed, seed=seed,
                                 message_index=index, coverage=0.9 if seed > 3 else 0,
                                 t90_ms=seed if seed > 3 else "", t99_ms="", t100_ms="",
                                 datagrams_sent=sent, udp_payload_bytes=64 * sent))
        with TemporaryDirectory() as output:
            row, = plot.summarize(rows, Path(output))
        self.assertEqual(row["datagrams_sent_q1"], 23)
        self.assertEqual(row["datagrams_sent_q3"], 43)
        self.assertEqual(row["datagrams_sent_iqr"], 20)
        self.assertEqual(row["t90_ms_iqr"], 0.5)
        self.assertEqual(row["t90_ms_success"], 2 / 5)
        self.assertEqual(row["t90_ms_median"], 4.5)
        self.assertEqual(row["t90_ms_range"], 1)
        self.assertEqual(row["t100_ms_success"], 0)
        for field in ("iqr", "median", "mean", "range"):
            self.assertEqual(row["t100_ms_" + field], "")

    def test_single_publication(self):
        row = dict(dict.fromkeys(data.CONFIG, ""), trial_id=1, seed="7", message_index=1,
                   coverage=1, t90_ms=42, t99_ms=42, t100_ms=42, datagrams_sent=1, udp_payload_bytes=64)
        with TemporaryDirectory() as output:
            summary, = plot.summarize([row], Path(output))
            trial, = data.read_csv(Path(output) / "trials.csv")
        self.assertEqual((summary["runs"], summary["messages"]), (1, 1))
        self.assertEqual(trial["seed"], "7")
        self.assertEqual(summary["t90_ms_mean"], 42)
        self.assertEqual(summary["t90_ms_iqr"], 0)
        self.assertEqual(summary["t90_ms_success"], 1)
