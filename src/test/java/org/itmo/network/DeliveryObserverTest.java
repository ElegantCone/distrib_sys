package org.itmo.network;

import org.junit.jupiter.api.Test;

import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertTrue;

class DeliveryObserverTest {
    @Test
    void fullCoverageNeedsOnlyLiveRecipients() throws InterruptedException {
        var observer = new DeliveryObserver(new boolean[]{true, true, false, true});
        observer.arrival(1);
        observer.arrival(3);
        long deadline = UdpNetwork.now() + TimeUnit.SECONDS.toNanos(1);
        observer.awaitFullCoverage(deadline);
        assertTrue(UdpNetwork.now() < deadline);
    }

    @Test
    void duplicatesDoNotReplaceMissingArrival() throws InterruptedException {
        var observer = new DeliveryObserver(new boolean[]{true, true, false, true});
        observer.arrival(0);
        observer.arrival(2);
        observer.arrival(1);
        observer.arrival(1);
        long deadline = UdpNetwork.now() + TimeUnit.MILLISECONDS.toNanos(30);
        observer.awaitFullCoverage(deadline);
        assertTrue(UdpNetwork.now() >= deadline);
    }
}
