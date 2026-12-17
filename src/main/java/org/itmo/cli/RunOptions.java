package org.itmo.cli;

import lombok.Getter;
import lombok.experimental.Accessors;
import org.itmo.experiment.Scenario;
import picocli.CommandLine.ArgGroup;
import picocli.CommandLine.Option;

import java.nio.file.Path;

@Accessors(fluent = true)
public final class RunOptions {
    public static final int TIMEOUT_MS = 2_000;

    @Option(names = "--nodes", description = "Число узлов (по умолчанию ${DEFAULT-VALUE})")
    private int nodes = 128;

    @Option(names = "--out", defaultValue = "results/${COMMAND-NAME}", description = "Каталог результатов")
    @Getter private Path output;

    @Option(names = "--algorithm", required = true,
            description = "unicast, multicast, broadcast, gossip-push или gossip-push-pull")
    private Scenario.Algorithm algorithm;

    @Option(names = "--loss", description = "Вероятность потери копии от 0 до 1")
    private double loss;

    @Option(names = "--failed", description = "Доля отключённых узлов")
    private double failed;

    @Option(names = "--seed", description = "Начальное значение генератора (по умолчанию ${DEFAULT-VALUE})")
    private long seed = 1;

    @Option(names = "--groups", description = "Число групп multicast")
    private Integer groups;

    @Option(names = "--passes", description = "Число проходов прямой рассылки")
    private Integer passes;

    @Option(names = "--pass-interval-ms", description = "Пауза между проходами в мс")
    private Integer passInterval;

    @Option(names = "--contacts", description = "Число соседей за цикл gossip")
    private Integer contacts;

    @Option(names = "--gossip-interval-ms", description = "Пауза между циклами gossip в мс")
    private Integer gossipInterval;

    @ArgGroup
    private Timeout timeout;

    static final class Timeout {
        @Option(names = "--timeout", description = "Окно наблюдения в секундах (по умолчанию " + TIMEOUT_MS / 1000 + ")")
        Integer seconds;

        @Option(names = "--timeout-ms", description = "Окно наблюдения в миллисекундах")
        int millis;
    }

    public int timeoutMs() {
        if (timeout == null) return TIMEOUT_MS;
        long millis = timeout.seconds == null ? timeout.millis : timeout.seconds * 1000L;
        if (millis < 1 || millis > 3_600_000) {
            throw new IllegalArgumentException("Timeout must be between 1 and 3600000 ms");
        }
        return (int) millis;
    }

    public Scenario scenario() {
        var scenario = Scenario.defaults(algorithm, nodes, loss, failed).toBuilder().seed(seed);
        validateOptions();
        if (groups != null) scenario.groups(groups);
        if (passes != null) scenario.passes(passes);
        if (passInterval != null) scenario.passIntervalMs(passInterval);
        if (contacts != null) scenario.contacts(contacts);
        if (gossipInterval != null) scenario.gossipIntervalMs(gossipInterval);
        return scenario.build();
    }

    private void validateOptions() {
        if (groups != null && algorithm != Scenario.Algorithm.MULTICAST) {
            throw new IllegalArgumentException("--groups is only valid for multicast");
        }
        if (algorithm.gossip() && (passes != null || passInterval != null)) {
            throw new IllegalArgumentException("--passes and --pass-interval-ms are only valid for direct sends");
        }
        if (!algorithm.gossip() && (contacts != null || gossipInterval != null)) {
            throw new IllegalArgumentException("--contacts and --gossip-interval-ms are only valid for gossip");
        }
    }
}
