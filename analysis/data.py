import csv
import math
from collections import defaultdict
from itertools import product
from statistics import fmean, quantiles

DIRECT = ("unicast", "multicast", "broadcast")
ALGORITHMS = (*DIRECT, "gossip-push", "gossip-push-pull")
LOSSES = (0, .15, .30)
FAILURES = (0, .25, .50)
MODES = (1, 3)
DEFAULT_GROUPS = 4
DEFAULT_GOSSIP_MS = 20
DEFAULT_PASS_MS = 20
SETTINGS = ("groups", "passes", "pass_interval_ms", "contacts", "gossip_interval_ms")
COUNTERS = ("datagrams_sent", "duplicate_data", "injected_drops", "unobserved_copies",
            "data_sent", "pull_sent", "udp_payload_bytes", "received_copies")
TIMES = ("t90_ms", "t99_ms", "t100_ms")
CONFIG = ("algorithm", "nodes", "loss", "failed", *SETTINGS, "deadline_ms")
MEASUREMENTS = (*TIMES, "coverage", "datagrams_sent", "udp_payload_bytes")
PACKET_BYTES = 64  # UdpNetwork.PACKET_BYTES, без заголовков UDP и IP


def distribution(values):
    if not values:
        return dict.fromkeys(("median", "mean", "q1", "q3", "iqr", "min", "max", "range"), "")
    if len(values) == 1:
        q1 = median = q3 = values[0]
    else:
        q1, median, q3 = quantiles(values, n=4, method="inclusive")
    low, high = min(values), max(values)
    return {"median": median, "mean": fmean(values), "q1": q1, "q3": q3, "iqr": q3 - q1,
            "min": low, "max": high, "range": high - low}


def read_csv(path):
    with path.open(newline="", encoding="utf-8") as file:
        yield from csv.DictReader(file)


def write_csv(path, rows):
    with path.open("w", newline="", encoding="utf-8") as file:
        writer = csv.DictWriter(file, fieldnames=rows[0].keys(), lineterminator="\n")
        writer.writeheader()
        writer.writerows(rows)


def failed_nodes(run):
    return tuple(node for node, time in enumerate(run["times"]) if time == -1)


def delivery_times(run):
    # ID 0 — источник. У отключённых узлов время равно -1, у ожидающих — None.
    return sorted(t for t in run["times"][1:] if t is not None and t >= 0)


def read_runs(directory, rows):
    runs = {}
    for row in rows:
        if not row.get("trial_id") or not row.get("message_index"):
            raise ValueError("Несовместимый формат runs.csv. Для run и suite нужны trial_id и message_index")
        run_id = int(row["run_id"])
        if run_id in runs:
            raise ValueError(f"Повтор номера сообщения {run_id}")
        eligible, reached = int(row["eligible"]), int(row["reached"])
        if eligible <= 0 or not math.isclose(float(row["coverage"]), reached / eligible):
            raise ValueError(f"Сообщение {run_id}, охват не совпадает с числом получателей")
        runs[run_id] = {
            "id": run_id,
            "trial_id": int(row["trial_id"]),
            "message_index": int(row["message_index"]),
            "algorithm": row["algorithm"],
            "nodes": int(row["nodes"]),
            "seed": row["seed"],  # 64-битный seed может превышать точность Number в браузере.
            "loss": float(row["loss"]),
            "failed": float(row["failed"]),
            "deadline": int(row["deadline_ms"]),
            "eligible": eligible,
            "reached": reached,
            "thresholds": [float(row[key]) if row[key] else None for key in TIMES],
            **{key: int(row[key]) for key in SETTINGS if row[key]},
            **{key: int(row[key]) for key in COUNTERS},
        }
    if not runs:
        raise ValueError("В runs.csv нет сообщений")
    environment = directory / "environment.txt"
    if environment.is_file():
        metadata = dict(line.split("=", 1) for line in environment.read_text(encoding="utf-8").splitlines()
                        if "=" in line)
        if not metadata.get("planned_messages") or not metadata.get("planned_runs"):
            raise ValueError("Несовместимый формат environment.txt. Нужны planned_messages и planned_runs")
        planned = int(metadata["planned_messages"])
        if len(runs) != planned:
            raise ValueError(f"Серия не завершена, в runs.csv {len(runs)} из {planned} сообщений")
        if len({r["trial_id"] for r in runs.values()}) != int(metadata["planned_runs"]):
            raise ValueError("Число прогонов расходится с environment.txt")
    return runs


def add_arrivals(directory, runs):
    missing = object()  # Отсутствие строки в CSV отличается от статуса unreached.
    for run in runs.values():
        run["times"] = [0] + [missing] * (run["nodes"] - 1)
    for row in read_csv(directory / "arrivals.csv"):
        run_id, node = int(row["run_id"]), int(row["node_id"])
        run = runs[run_id]
        if not 0 < node < run["nodes"] or run["times"][node] is not missing:
            raise ValueError(f"Сообщение {run_id}, неверный или повторный ID узла {node}")
        status = row["status"]
        if status == "received":
            time = float(row["first_received_ms"])
            if not 0 <= time <= run["deadline"]:
                raise ValueError(f"Сообщение {run_id}, время получения вне окна измерения")
        elif status in ("failed", "unreached") and not row["first_received_ms"]:
            time = -1 if status == "failed" else None
        else:
            raise ValueError(f"Сообщение {run_id}, неверное состояние узла {node}")
        run["times"][node] = time

    for run_id, run in runs.items():
        if missing in run["times"]:
            raise ValueError(f"Сообщение {run_id}, неполный журнал получателей")
        validate_arrivals(run)


def validate_arrivals(run):
    run_id = run["id"]
    first = delivery_times(run)
    eligible = run["nodes"] - 1 - len(failed_nodes(run))
    if eligible != run["eligible"] or len(first) != run["reached"] or not eligible:
        raise ValueError(f"Сообщение {run_id}, числа получателей в журналах расходятся")
    for percent, reported in zip((90, 99, 100), run["thresholds"]):
        required = math.ceil(eligible * percent / 100)
        actual = first[required - 1] if len(first) >= required else None
        if actual != reported:
            raise ValueError(f"Сообщение {run_id}, T{percent} расходится с журналом доставок")


def add_traffic(directory, runs):
    for run in runs.values():
        run["outgoing"] = [None] * run["nodes"]
        run["incoming"] = [None] * run["nodes"]
    for row in read_csv(directory / "traffic.csv"):
        run_id, node = int(row["run_id"]), int(row["node_id"])
        run = runs[run_id]
        if not 0 <= node < run["nodes"] or run["outgoing"][node] is not None:
            raise ValueError(f"Сообщение {run_id}, неверный или повторный ID узла {node} в traffic.csv")
        data, pull, received = (int(row[key]) for key in ("data_sent", "pull_sent", "received_copies"))
        outgoing, incoming = int(row["outgoing_bytes"]), int(row["incoming_bytes"])
        if (min(data, pull, received) < 0 or outgoing != (data + pull) * PACKET_BYTES
                or incoming != received * PACKET_BYTES):
            raise ValueError(f"Сообщение {run_id}, неверный объём трафика узла {node}")
        if run["times"][node] == -1 and (outgoing or incoming):
            raise ValueError(f"Сообщение {run_id}, у отключённого узла {node} есть трафик")
        run["outgoing"][node] = data + pull
        run["incoming"][node] = received
        if pull:
            run.setdefault("requests", {})[node] = pull

    for run in runs.values():
        validate_traffic(run)


def validate_traffic(run):
    run_id = run["id"]
    if None in run["outgoing"]:
        raise ValueError(f"Сообщение {run_id}, неполный журнал трафика")
    sent = sum(run["outgoing"])
    pulls = sum(run.get("requests", {}).values())
    totals = {
        "udp_payload_bytes": sent * PACKET_BYTES,
        "datagrams_sent": sent,
        "pull_sent": pulls,
        "data_sent": sent - pulls,
        "received_copies": sum(run["incoming"]),
    }
    if any(run[key] != value for key, value in totals.items()):
        raise ValueError(f"Сообщение {run_id}, счётчики traffic.csv и runs.csv расходятся")


def run_rows(directory):
    path = directory / "raw" / "runs.csv"
    if not path.is_file():
        raise ValueError(f"Нужен каталог серии run или suite с raw/runs.csv. Файл не найден: {path}")
    return read_csv(path)


def load_runs(directory, rows=None):
    if rows is None:
        rows = run_rows(directory)
    runs = read_runs(directory, rows)
    add_arrivals(directory / "raw", runs)
    add_traffic(directory / "raw", runs)
    return runs


def mode(row):
    value = row.get("passes") or row.get("contacts")
    if not value:
        raise ValueError("Не задано число проходов или контактов")
    return int(value)


def comparison_key(row):
    return mode(row), int(row["nodes"]), float(row["loss"]), float(row["failed"]), row["algorithm"]


def group_comparison(runs):
    groups = defaultdict(dict)
    masks = {}
    required = set(product(MODES, [100], LOSSES, FAILURES, ALGORITHMS))
    for expected_id, run in enumerate(runs, 1):
        settings = comparison_key(run)
        count, size, _, failed, algorithm = settings
        seed = int(run["seed"])
        trial, offset = divmod(expected_id - 1, 5)
        if offset == 0:
            first = settings
        if (run["id"] != expected_id or run["trial_id"] != trial + 1
                or run["message_index"] != offset + 1 or seed != trial // len(required) + 1
                or settings != first):
            raise ValueError(f'Нарушена последовательность пятёрок у сообщения №{run["id"]}')
        gossip = algorithm.startswith("gossip")
        expected = ({"contacts": count, "gossip_interval_ms": DEFAULT_GOSSIP_MS} if gossip else
                    {"passes": count, "pass_interval_ms": DEFAULT_PASS_MS})
        if algorithm == "multicast":
            expected["groups"] = DEFAULT_GROUPS
        if run["deadline"] != 2000 or any(run.get(k) != expected.get(k) for k in SETTINGS):
            raise ValueError(f'Параметры сообщения №{run["id"]} не соответствуют comparison')
        disabled = failed_nodes(run)
        if len(disabled) != round(size * failed) or masks.setdefault((failed, seed), disabled) != disabled:
            raise ValueError(f'Неверный набор отключённых узлов у сообщения №{run["id"]}')
        group = groups[settings]
        index = seed, offset + 1
        if index in group:
            raise ValueError(f'Повтор сообщения для тех же параметров и seed у №{run["id"]}')
        group[index] = run

    indices = set(product(range(1, 6), repeat=2))
    if groups.keys() != required or any(group.keys() != indices for group in groups.values()):
        raise ValueError("Для сравнения нужны 90 конфигураций по 5 seed и 5 сообщений")
    return groups


def trial_rows(rows):
    by_trial = defaultdict(list)
    for row in rows:
        by_trial[int(row["trial_id"])].append(row)
    for trial_id, messages in sorted(by_trial.items()):
        first = messages[0]
        trial = {key: first[key] for key in CONFIG}
        trial.update(trial_id=trial_id, seed=first["seed"], messages=len(messages))
        for key in MEASUREMENTS:
            values = [float(m[key]) for m in messages if m[key] != ""]
            if key in TIMES:
                trial[key + "_success"] = len(values) / len(messages)
            trial[key + "_mean"] = fmean(values) if values else ""
        yield trial


def summary_rows(trials):
    groups = defaultdict(list)
    for trial in trials:
        groups[tuple(trial[k] for k in CONFIG)].append(trial)

    for settings, samples in sorted(groups.items()):
        row = dict(zip(CONFIG, settings))
        row["messages"] = sum(t["messages"] for t in samples)
        row["runs"] = len(samples)
        for key in MEASUREMENTS:
            field = key + "_mean"
            values = [t[field] for t in samples if t[field] != ""]
            if key in TIMES:
                success = key + "_success"
                rates = distribution([t[success] for t in samples])
                row[success] = rates["mean"]
                row.update({f"{success}_{name}": v for name, v in rates.items()})
                row[key + "_runs"] = len(values)
            for name, value in distribution(values).items():
                row[f"{key}_{name}"] = value
        yield row
