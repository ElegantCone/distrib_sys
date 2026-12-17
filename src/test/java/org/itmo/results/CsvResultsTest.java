package org.itmo.results;

import org.itmo.experiment.Experiment;
import org.itmo.experiment.Scenario;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.StringWriter;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.itmo.experiment.Scenario.Algorithm.GOSSIP_PUSH;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CsvResultsTest {
    private final StringWriter runs = new StringWriter();
    private final StringWriter arrivals = new StringWriter();

    private CsvResults output(int timeoutMs) {
        return new CsvResults(new BufferedWriter(runs), new BufferedWriter(arrivals),
                new BufferedWriter(Writer.nullWriter()), timeoutMs);
    }

    @Test
    void rawDirectoryIsReservedOncePerSeries(@TempDir Path temp) throws IOException {
        Path series = temp.resolve("series");
        Path raw = CsvResults.prepareRawDirectory(series);
        assertEquals(series.resolve("raw"), raw);
        Path runs = Files.writeString(raw.resolve("runs.csv"), "original");
        assertThrows(IOException.class, () -> CsvResults.prepareRawDirectory(series));
        assertEquals("original", Files.readString(runs));
        Files.createFile(temp.resolve("environment.txt"));
        assertThrows(IOException.class, () -> CsvResults.prepareRawDirectory(temp));
    }

    @Test
    void messageIdentifiersFollowExistingColumns() throws IOException {
        var csv = output(2000);
        csv.headers();
        csv.flush();
        String[] header = runs.toString().strip().split(",");
        assertEquals(35, header.length);
        assertEquals("run_id", header[0]);
        assertEquals("trial_id", header[33]);
        assertEquals("message_index", header[34]);
    }

    @Test
    void firstDeliveryAndThresholdsUseMillisecondsSincePublication() throws IOException {
        var scenario = Scenario.defaults(GOSSIP_PUSH, 2, 0, 0);
        long start = 1_800_000_000_000_000_000L;
        long end = start + 5_000_000_000L;
        var reports = new NodeReport[]{
                new NodeReport(start, new TrafficStats(), end),
                new NodeReport(start + 106_623_583, new TrafficStats(), end)
        };
        var result = RunResult.summarize(start, scenario.liveNodes(), reports);
        var csv = output(5000);
        var experiment = new Experiment(scenario, 116, 5);
        csv.writeRun(580, experiment, result, 2_000_123_000L, 2_060_000_000L);
        csv.flush();

        assertEquals("580,1,received,106.623583" + System.lineSeparator(), arrivals.toString());
        String[] fields = runs.toString().strip().split(",");
        for (int i = 16; i <= 18; i++) assertEquals("106.623583", fields[i]);
        assertEquals("5000.0", fields[19]);
        assertEquals("2000", fields[30]);
        assertEquals("2000.123", fields[31]);
        assertEquals("2060.0", fields[32]);
        assertEquals("116", fields[33]);
        assertEquals("5", fields[34]);
    }

    @Test
    void missingDeliveriesAndUnusedSettingsKeepTheirColumns() throws IOException {
        var scenario = Scenario.defaults(GOSSIP_PUSH, 2, 0, 0).withSeed(-2);
        var live = scenario.liveNodes();
        var source = new TrafficStats();
        source.dataSent = source.expected = 1;
        long elapsed = 10_000_000;
        NodeReport[] reports = {new NodeReport(0, source, elapsed), new NodeReport(-1, new TrafficStats(), elapsed)};
        var result = RunResult.summarize(0, live, reports);

        var csv = output(10);
        csv.writeRun(1, new Experiment(scenario, 1, 1), result, 0, -1);
        csv.flush();

        assertEquals("1,gossip-push,2,0.0,0.0,0,-2,,,,1,20,10,1,0,0.0,,,,10.0,"
                + "1,0,1,64,1,0,0,1,0,0,0,0.0,,1,1" + System.lineSeparator(), runs.toString());
        assertEquals("1,1,unreached," + System.lineSeparator(), arrivals.toString());
    }
}
