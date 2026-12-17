package org.itmo.experiment;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

public record Experiment(Scenario scenario, int trialId, int messageIndex) {
    public int pauseBeforeMs() {
        return trialId == 1 && messageIndex == 1 ? 0 : 2_000;
    }

    public static List<Experiment> comparison() {
        var templates = new ArrayList<Scenario>();
        for (double loss : List.of(0.0, .15, .30)) {
            for (double failed : List.of(0.0, .25, .50)) {
                for (var algorithm : Scenario.Algorithm.values()) {
                    Scenario base = Scenario.defaults(algorithm, 100, loss, failed);
                    templates.add(base);
                    templates.add(algorithm.gossip() ? base.withContacts(3) : base.withPasses(3));
                }
            }
        }

        var messages = new ArrayList<Experiment>();
        int trial = 0;
        for (int seed = 1; seed <= 5; seed++) {
            var order = new ArrayList<>(templates);
            Collections.shuffle(order, new Random(seed));
            for (Scenario template : order) {
                Scenario scenario = template.withSeed(seed);
                trial++;
                for (int index = 1; index <= 5; index++) {
                    messages.add(new Experiment(scenario, trial, index));
                }
            }
        }
        return messages;
    }
}
