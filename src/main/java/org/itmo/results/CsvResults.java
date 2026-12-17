package org.itmo.results;

import org.apache.commons.csv.CSVFormat;
import org.itmo.experiment.Benchmark;
import org.itmo.experiment.Experiment;
import org.itmo.experiment.Scenario;
import org.itmo.network.UdpNetwork;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static java.nio.file.StandardOpenOption.CREATE_NEW;
import static java.nio.file.StandardOpenOption.WRITE;

public record CsvResults(BufferedWriter runs, BufferedWriter arrivals, BufferedWriter traffic,
                         int timeoutMs) {
    private static final CSVFormat CSV = CSVFormat.DEFAULT.builder()
            .setRecordSeparator(System.lineSeparator()).get();

    static Path prepareRawDirectory(Path directory) throws IOException {
        Files.createDirectories(directory);
        for (String name : List.of("raw", "environment.txt", "runs.csv", "arrivals.csv", "traffic.csv")) {
            if (Files.exists(directory.resolve(name))) {
                throw new IOException("Output already exists. Select a new --out directory: " + directory);
            }
        }
        return Files.createDirectory(directory.resolve("raw"));
    }

    public static void write(Path directory, List<Experiment> experiments, Benchmark benchmark)
            throws IOException, InterruptedException {
        int total = experiments.size();
        Path raw = prepareRawDirectory(directory);
        Path environment = directory.resolve("environment.txt");
        try (var runs = Files.newBufferedWriter(raw.resolve("runs.csv"), CREATE_NEW, WRITE);
             var arrivals = Files.newBufferedWriter(raw.resolve("arrivals.csv"), CREATE_NEW, WRITE);
             var traffic = Files.newBufferedWriter(raw.resolve("traffic.csv"), CREATE_NEW, WRITE)) {
            Files.writeString(environment, String.join("\n",
                    "java.runtime.version=" + System.getProperty("java.runtime.version"),
                    "os.name=" + System.getProperty("os.name"),
                    "os.version=" + System.getProperty("os.version"),
                    "os.arch=" + System.getProperty("os.arch"),
                    "available_processors=" + Runtime.getRuntime().availableProcessors(),
                    "timeout_ms=" + benchmark.timeoutMs,
                    "deployment=one-container-per-node", "planned_runs=" + experiments.getLast().trialId(),
                    "planned_messages=" + total, ""), CREATE_NEW, WRITE);
            var output = new CsvResults(runs, arrivals, traffic, benchmark.timeoutMs);
            output.headers();
            benchmark.runSeries(experiments, output);
        }
    }

    public void flush() throws IOException {
        runs.flush();
        arrivals.flush();
        traffic.flush();
    }

    void headers() throws IOException {
        CSV.printRecord(runs, "run_id", "algorithm", "nodes", "loss", "failed", "failed_nodes", "seed",
                "groups", "passes", "pass_interval_ms", "contacts", "gossip_interval_ms", "deadline_ms",
                "eligible", "reached", "coverage", "t90_ms", "t99_ms", "t100_ms", "elapsed_ms",
                "data_sent", "pull_sent", "datagrams_sent", "udp_payload_bytes", "expected_copies",
                "received_copies", "injected_drops", "unobserved_copies", "send_failures", "duplicate_data",
                "pause_ms", "slept_ms", "gap_ms", "trial_id", "message_index");
        CSV.printRecord(arrivals, "run_id", "node_id", "status", "first_received_ms");
        CSV.printRecord(traffic, "run_id", "node_id", "data_sent", "pull_sent", "outgoing_bytes",
                "received_copies", "incoming_bytes");
    }

    public void writeRun(int id, Experiment experiment, RunResult r, long slept, long gap) throws IOException {
        Scenario s = experiment.scenario();
        DeliveryStats delivery = r.delivery();
        TrafficStats totals = r.traffic();
        boolean gossip = s.algorithm().gossip();
        CSV.printRecord(runs, id, s.algorithm().name, s.nodes(), s.loss(), s.failed(),
                s.nodes() - 1 - delivery.eligible(), s.seed(), s.algorithm() == Scenario.Algorithm.MULTICAST ? s.groups() : "",
                gossip ? "" : s.passes(), gossip ? "" : s.passIntervalMs(),
                gossip ? s.contacts() : "", gossip ? s.gossipIntervalMs() : "", timeoutMs,
                delivery.eligible(), delivery.reached(), delivery.coverage(),
                millis(delivery.t90()), millis(delivery.t99()), millis(delivery.t100()), millis(r.elapsed()),
                totals.dataSent, totals.pullSent, totals.sent(), totals.sent() * UdpNetwork.PACKET_BYTES,
                totals.expected, totals.received, totals.injectedDrops, totals.unobserved(),
                totals.sendFailures, totals.duplicates, experiment.pauseBeforeMs(), millis(slept), millis(gap),
                experiment.trialId(), experiment.messageIndex());
        writeNodes(id, r);
    }

    private void writeNodes(int id, RunResult r) throws IOException {
        for (int node = 0; node < r.byNode().length; node++) {
            NodeReport report = r.byNode()[node];
            TrafficStats counts = report.traffic();
            CSV.printRecord(traffic, id, node, counts.dataSent, counts.pullSent,
                    counts.sent() * UdpNetwork.PACKET_BYTES, counts.received, counts.received * UdpNetwork.PACKET_BYTES);
            if (node == Scenario.SOURCE) {
                continue;
            }
            long delay = r.delays()[node];
            String status = "failed";
            if (r.live()[node]) {
                status = delay < 0 ? "unreached" : "received";
            }
            CSV.printRecord(arrivals, id, node, status, millis(delay));
        }
    }

    private static Object millis(long nanos) {
        return nanos < 0 ? "" : nanos / 1_000_000.0;
    }
}
