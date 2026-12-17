package org.itmo;

import org.itmo.cli.RunOptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.PrintWriter;
import java.io.StringWriter;

import static org.junit.jupiter.api.Assertions.*;

class MainTest {
    private final StringWriter output = new StringWriter();
    private final StringWriter errors = new StringWriter();

    private int execute(String... args) {
        return Main.cli().setOut(new PrintWriter(output, true))
                .setErr(new PrintWriter(errors, true)).execute(args);
    }

    @Test
    void defaultWindowIsTwoSeconds() {
        assertEquals(2000, new RunOptions().timeoutMs());
    }

    @Test
    void countPrintsOnlyTheNumberUsedByCompose() {
        assertEquals(0, execute("count", "run", "--algorithm", "gossip-push", "--nodes", "128",
                "--contacts", "3", "--seed", "-2", "--timeout-ms", "2000"));
        assertEquals("128", output.toString().strip());
        assertTrue(errors.toString().isBlank());
    }

    @Test
    void verifyUsesFourNodesByDefault() {
        assertEquals(0, execute("count", "verify"));
        assertEquals("4", output.toString().strip());
    }

    @Test
    void suiteAlwaysUsesOneHundredNodes() {
        assertEquals(0, execute("count", "suite", "--out", "results/comparison-100"));
        assertEquals("100", output.toString().strip());
        assertTrue(errors.toString().isBlank());
    }

    @Test
    void helpShowsOnlyOptionsForThisCommand() {
        assertEquals(0, execute("run", "--help"));
        String help = output.toString();
        assertTrue(help.contains("--algorithm"));
        assertTrue(help.contains("--timeout-ms"));
        assertFalse(help.contains("--coordinator"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "run", "run --algorithm unknown", "run --algorithm unicast --nodes 4 --nodes 5",
            "run --algorithm gossip-push --passes 1", "run --algorithm multicast --contacts 1",
            "run --algorithm broadcast --groups 1", "run --algorithm unicast --loss 1.1",
            "run --algorithm unicast --out --unknown",
            "run --algorithm unicast --timeout 1 --timeout-ms 1000", "run --algorithm unicast --timeout 2147483647",
            "suite --unknown", "suite --nodes 128", "suite --timeout-ms 0", "verify --timeout 1"
    })
    void invalidOptionsFailBeforeDocker(String options) {
        assertEquals(1, execute(("count " + options).split(" ")));
        assertTrue(output.toString().isBlank());
        assertFalse(errors.toString().isBlank());
    }
}
