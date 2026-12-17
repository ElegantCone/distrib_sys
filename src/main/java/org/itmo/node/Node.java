package org.itmo.node;

import lombok.RequiredArgsConstructor;
import org.itmo.experiment.Scenario;
import org.itmo.network.ControlChannel;
import org.itmo.network.UdpNetwork;
import org.itmo.network.UdpNetwork.Packet;

import java.io.IOException;
import java.util.SplittableRandom;

import static org.itmo.experiment.Scenario.Algorithm.GOSSIP_PUSH;
import static org.itmo.experiment.Scenario.Algorithm.GOSSIP_PUSH_PULL;
import static org.itmo.experiment.Scenario.SOURCE;
import static org.itmo.network.UdpNetwork.PacketType.PULL;
import static org.itmo.network.UdpNetwork.now;

@RequiredArgsConstructor
final class Node {
    private final int id;
    private final Scenario scenario;
    private final UdpNetwork network;
    private final ControlChannel control;
    private final MessageSender sender;
    private final RunWindow window;
    private final long lossSeed;

    private volatile boolean publishRequested;

    private long nextSend = Long.MAX_VALUE;

    void requestPublication() {
        publishRequested = true;
        network.wakeUp();
    }

    void stop() {
        window.stopped = true;
        network.wakeUp();
    }

    long listen(long runId) throws IOException {
        if (scenario.algorithm() == GOSSIP_PUSH_PULL) sendCycle();
        control.ready();
        while (window.active(now())) {
            if (publishRequested) publish(runId);
            if (now() >= nextSend) sendCycle();
            receivePackets();
            if (directComplete()) {
                if (id != SOURCE) control.notifyArrival();
                break;
            }
            network.waitUntil(Math.min(nextSend, window.deadline));
        }
        return now();
    }

    private void publish(long runId) throws IOException {
        publishRequested = false;
        window.publish(now());
        nextSend = window.start;
        control.published(runId, window.start);
    }

    private void sendCycle() throws IOException {
        sender.sendMessages();
        nextSend = now() + scenario.intervalNanos();
    }

    private boolean directComplete() {
        if (scenario.algorithm().gossip()) return false;
        if (id == SOURCE) return sender.allPassesSent();
        return window.hasMessage() && window.traffic.received >= scenario.passes();
    }

    private void receivePackets() throws IOException {
        while (!window.stopped && !publishRequested) {
            Packet packet = network.read();
            if (packet == null || packet.at() >= window.deadline) return;
            onPacket(packet);
        }
    }

    private void onPacket(Packet packet) throws IOException {
        if (packet.type() == PULL && scenario.algorithm() != GOSSIP_PUSH_PULL) return;
        if (!window.accept(packet, drops(packet, scenario, id, lossSeed))) return;
        if (packet.type() == PULL) {
            sender.replyTo(packet.sender());
            return;
        }
        if (scenario.algorithm() == GOSSIP_PUSH) nextSend = window.start + scenario.intervalNanos();
        if (scenario.algorithm().gossip()) control.notifyArrival();
    }

    static boolean drops(Packet packet, Scenario scenario, int id, long lossSeed) {
        long packetId = Integer.toUnsignedLong(packet.sequence()) * scenario.nodes() + packet.sender();
        long copyId = packetId * scenario.nodes() + id;
        return new SplittableRandom(lossSeed + copyId).nextDouble() < scenario.loss();
    }
}
