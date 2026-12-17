package org.itmo;

import org.itmo.cli.RunOptions;
import org.itmo.experiment.Benchmark;
import org.itmo.experiment.Experiment;
import org.itmo.experiment.Scenario;
import org.itmo.experiment.Verification;
import org.itmo.node.Worker;
import org.itmo.results.CsvResults;
import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Spec;

import java.io.IOException;
import java.net.InetAddress;
import java.nio.file.Path;
import java.util.List;

import static picocli.CommandLine.ScopeType.INHERIT;

@Command(name = "./bench.sh")
public final class Main implements Runnable {
    @Spec CommandSpec spec;
    @Option(names = {"-h", "--help"}, usageHelp = true, scope = INHERIT, description = "Показать справку")
    boolean help;

    @Option(names = "count", hidden = true) boolean countOnly;
    @Option(names = "--coordinator", hidden = true, scope = INHERIT) String coordinator;

    static void main(String[] args) {
        System.exit(cli().execute(args));
    }

    static CommandLine cli() {
        return new CommandLine(new Main())
                .registerConverter(Scenario.Algorithm.class, Scenario.Algorithm::parse)
                .setCaseInsensitiveEnumValuesAllowed(true)
                .setExpandAtFiles(false)
                .setUnmatchedOptionsAllowedAsOptionParameters(false)
                .setParameterExceptionHandler((error, args) -> {
                    error.getCommandLine().getErr().println(error.getMessage());
                    return 1;
                })
                .setExecutionExceptionHandler((error, command, result) -> {
                    if (error instanceof InterruptedException) Thread.currentThread().interrupt();
                    command.getErr().println("Error: " + error.getMessage());
                    return 1;
                });
    }

    @Override
    @Command(name = "help", hidden = true)
    public void run() {
        if (countOnly) throw new IllegalArgumentException("Expected a benchmark command");
        spec.commandLine().usage(spec.commandLine().getOut());
    }

    @Command(name = "run", description = "Один эксперимент")
    void runOnce(@Mixin RunOptions options) throws IOException, InterruptedException {
        measure(options.output(), options.timeoutMs(), List.of(new Experiment(options.scenario(), 1, 1)));
    }

    @Command(name = "suite", description = "Comparison на 100 узлах, 5 seed по 5 сообщений на конфигурацию")
    void suite(@Option(names = "--out", defaultValue = "results/suite", description = "Каталог результатов") Path output)
            throws IOException, InterruptedException {
        measure(output, RunOptions.TIMEOUT_MS, Experiment.comparison());
    }

    private void measure(Path output, int timeout, List<Experiment> experiments) throws IOException, InterruptedException {
        int nodes = experiments.getFirst().scenario().nodes();
        if (reportCount(nodes)) return;
        try (var benchmark = new Benchmark(address(), nodes, timeout)) {
            CsvResults.write(output, experiments, benchmark);
        }
    }

    @Command(name = "verify", description = "Проверка стенда и всех пяти алгоритмов")
    void verify(@Option(names = "--nodes", defaultValue = "4", paramLabel = "<nodes>",
            description = "От 4 до 500 узлов (по умолчанию 4)") int nodes)
            throws IOException {
        if (nodes < 4 || nodes > 500) throw new IllegalArgumentException("verify --nodes must be between 4 and 500");
        if (reportCount(nodes)) return;
        try (var benchmark = new Benchmark(address(), nodes, RunOptions.TIMEOUT_MS)) {
            Verification.run(benchmark, nodes);
        }
    }

    @Command(name = "worker", hidden = true)
    void worker(@Option(names = "--id", required = true, paramLabel = "<id>") int id,
                @Option(names = "--interface", defaultValue = "eth0", paramLabel = "<device>") String device)
            throws IOException, InterruptedException {
        if (countOnly) throw new IllegalArgumentException("Expected run, suite or verify");
        new Worker(id, address(), device).run();
    }

    private boolean reportCount(int nodes) {
        if (countOnly) spec.commandLine().getOut().println(nodes);
        return countOnly;
    }

    private InetAddress address() throws IOException {
        if (coordinator == null) throw new IllegalArgumentException("Use ./bench.sh to start the Docker cluster");
        return InetAddress.getByName(coordinator);
    }
}
