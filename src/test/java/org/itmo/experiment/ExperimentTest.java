package org.itmo.experiment;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.itmo.experiment.Scenario.Algorithm.*;
import static org.junit.jupiter.api.Assertions.*;

class ExperimentTest {
    @Test
    void fiveConsecutiveMessagesPerScenarioAndSeed() {
        var plan = Experiment.comparison();
        assertEquals(2250, plan.size());
        assertEquals(plan, Experiment.comparison());
        var trials = new HashSet<Scenario>();
        for (int i = 0; i < plan.size(); i++) {
            var message = plan.get(i);
            assertEquals(i / 5 + 1, message.trialId());
            assertEquals(i % 5 + 1, message.messageIndex());
            assertEquals(i == 0 ? 0 : 2000, message.pauseBeforeMs());
            Scenario s = message.scenario();
            assertEquals(i / 450 + 1, s.seed());
            if (i % 5 != 0) {
                assertEquals(plan.get(i - 1).scenario(), s);
                continue;
            }
            assertTrue(trials.add(s));
            assertEquals(100, s.nodes());
            assertTrue(Set.of(0.0, .15, .30).contains(s.loss()));
            assertTrue(Set.of(0.0, .25, .50).contains(s.failed()));
            assertTrue(Set.of(1, 3).contains(s.algorithm().gossip() ? s.contacts() : s.passes()));
            assertEquals(1, s.algorithm().gossip() ? s.passes() : s.contacts());
            assertEquals(4, s.groups());
            assertEquals(20_000_000L, s.intervalNanos());
            boolean[] live = s.liveNodes();
            assertTrue(live[Scenario.SOURCE]);
            int failed = 0;
            for (boolean active : live) if (!active) failed++;
            assertEquals(Math.round(s.failed() * 100), failed);
            assertArrayEquals(Scenario.defaults(UNICAST, 100, 0, s.failed()).withSeed(s.seed()).liveNodes(), live);
        }
        assertEquals(450, trials.size());
    }

    @Test
    void sendIntervalFollowsTheAlgorithm() {
        var scenario = Scenario.defaults(UNICAST, 4, 0, 0)
                .withPassIntervalMs(25).withGossipIntervalMs(5);
        assertEquals(25_000_000L, scenario.intervalNanos());
        assertEquals(25_000_000L, scenario.withAlgorithm(MULTICAST).intervalNanos());
        assertEquals(25_000_000L, scenario.withAlgorithm(BROADCAST).intervalNanos());
        assertEquals(5_000_000L, scenario.withAlgorithm(GOSSIP_PUSH).intervalNanos());
        assertEquals(5_000_000L, scenario.withAlgorithm(GOSSIP_PUSH_PULL).intervalNanos());
    }
}
