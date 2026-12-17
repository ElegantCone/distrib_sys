package org.itmo.network;

import org.itmo.experiment.Scenario;

import java.util.BitSet;
import java.util.concurrent.TimeUnit;

public final class DeliveryObserver {
    private final BitSet waiting = new BitSet();

    public DeliveryObserver(boolean[] live) {
        for (int id = 0; id < live.length; id++) {
            if (id != Scenario.SOURCE && live[id]) waiting.set(id);
        }
    }

    synchronized void arrival(int node) {
        waiting.clear(node);
        if (waiting.isEmpty()) notifyAll();
    }

    public synchronized void awaitFullCoverage(long deadline) throws InterruptedException {
        while (!waiting.isEmpty()) {
            long left = deadline - UdpNetwork.now();
            if (left <= 0) return;
            TimeUnit.NANOSECONDS.timedWait(this, left);
        }
    }
}
