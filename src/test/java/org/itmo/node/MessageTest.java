package org.itmo.node;

import org.itmo.experiment.Scenario;
import org.itmo.network.UdpNetwork.Packet;
import org.junit.jupiter.api.Test;

import java.io.IOException;

import static org.itmo.experiment.Scenario.Algorithm.GOSSIP_PUSH_PULL;
import static org.itmo.network.UdpNetwork.PacketType.DATA;
import static org.junit.jupiter.api.Assertions.*;

class MessageTest {
    @Test
    void sameContactsAndLossesWithFreshDeliveryState() throws IOException {
        var scenario = Scenario.defaults(GOSSIP_PUSH_PULL, 100, .30, .25).withContacts(3).withSeed(2);
        int[] contacts = new int[60];
        boolean[] drops = new boolean[60];
        for (int message = 0; message < 5; message++) {
            var random = new Worker.MessageRandom(scenario, 7);
            try (var window = new RunWindow(2000)) {
                assertFalse(window.hasMessage());
                assertEquals(0, window.traffic.received);
                long start = 1000L * (message + 1);
                for (int i = 0; i < contacts.length; i++) {
                    int contact = random.sampler.pick(i % 3);
                    var packet = new Packet(contact, i, DATA, start, start + i);
                    boolean dropped = Node.drops(packet, scenario, 7, random.lossSeed);
                    if (message == 0) {
                        contacts[i] = contact;
                        drops[i] = dropped;
                    }
                    assertNotEquals(7, contact);
                    assertEquals(contacts[i], contact);
                    assertEquals(drops[i], dropped);
                    window.accept(packet, dropped);
                }
                assertTrue(window.hasMessage());
                assertTrue(window.traffic.injectedDrops > 0);
                assertEquals(60, window.traffic.received);
            }
        }
    }
}
