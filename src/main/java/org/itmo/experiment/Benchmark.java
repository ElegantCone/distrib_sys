package org.itmo.experiment;

import org.itmo.network.Cluster;
import org.itmo.network.ControlChannel.Config;
import org.itmo.network.DeliveryObserver;
import org.itmo.network.UdpNetwork;
import org.itmo.results.CsvResults;
import org.itmo.results.RunResult;

import java.io.IOException;
import java.net.InetAddress;
import java.util.List;
import java.util.concurrent.TimeUnit;

public final class Benchmark implements AutoCloseable {
    private final Cluster cluster;
    public final int timeoutMs;
    private long runId;

    public Benchmark(InetAddress address, int count, int timeoutMs) throws IOException {
        cluster = new Cluster(address, count);
        this.timeoutMs = timeoutMs;
    }

    RunResult run(Scenario scenario) throws IOException {
        boolean[] live = scenario.liveNodes();
        var config = new Config(++runId, scenario, timeoutMs);
        cluster.configureNodes(config);
        cluster.awaitReady();

        // Только источник получает команду публикации и фиксирует фактический старт.
        long start = cluster.publish(runId);
        long deadline = start + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        var observer = new DeliveryObserver(live);
        var reports = cluster.startReaders(runId, observer);
        try {
            observer.awaitFullCoverage(deadline);
            cluster.finish(live, runId, start);
            var byNode = cluster.collectReports(reports);
            return RunResult.summarize(start, live, byNode);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new IOException("Benchmark interrupted", error);
        }
    }

    public void runSeries(List<Experiment> experiments, CsvResults output) throws IOException, InterruptedException {
        int total = experiments.size();
        long previousEnd = 0;
        for (int id = 1; id <= total; id++) {
            Experiment experiment = experiments.get(id - 1);
            long slept = waitBeforeRun(experiment.pauseBeforeMs());
            RunResult result = run(experiment.scenario());
            long ended = UdpNetwork.now();

            // Разрыв включает запись предыдущего результата, паузу и подготовку сокетов.
            long gap = previousEnd == 0 ? -1 : result.start() - previousEnd;
            output.writeRun(id, experiment, result, slept, gap);
            previousEnd = ended;
            if (id == total || experiments.get(id).trialId() != experiment.trialId()) {
                output.flush();
                System.out.printf("%d trials, %d/%d messages complete%n", experiment.trialId(), id, total);
            }
        }
    }

    private static long waitBeforeRun(int delayMs) throws InterruptedException {
        if (delayMs == 0) return 0;
        long before = System.nanoTime();
        Thread.sleep(delayMs);
        return System.nanoTime() - before;
    }

    @Override
    public void close() throws IOException {
        cluster.close();
    }
}
