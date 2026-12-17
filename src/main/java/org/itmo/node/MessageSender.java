package org.itmo.node;

import lombok.RequiredArgsConstructor;
import org.itmo.experiment.Scenario;
import org.itmo.network.UdpNetwork;
import org.itmo.network.UdpNetwork.PacketType;

import java.io.IOException;
import java.net.InetSocketAddress;

import static org.itmo.experiment.Scenario.SOURCE;
import static org.itmo.network.UdpNetwork.PacketType.DATA;
import static org.itmo.network.UdpNetwork.PacketType.PULL;
import static org.itmo.network.UdpNetwork.now;

@RequiredArgsConstructor
final class MessageSender {
    private final Scenario scenario;
    private final boolean[] live;
    private final UdpNetwork network;
    private final PeerSampler sampler;
    private final RunWindow window;
    private int sequence;
    private int passesSent;

    void sendMessages() throws IOException {
        switch (scenario.algorithm()) {
            case UNICAST -> sendUnicast();
            case MULTICAST -> sendMulticast();
            case BROADCAST -> send(network.broadcast, DATA, recipients(0, 1));
            case GOSSIP_PUSH, GOSSIP_PUSH_PULL -> gossipCycle();
        }
        if (!scenario.algorithm().gossip()) passesSent++;
    }

    boolean allPassesSent() {
        return passesSent == scenario.passes();
    }

    private void sendUnicast() throws IOException {
        for (int target = 1; target < live.length; target++) {
            sendPeer(target, DATA);
        }
    }

    private void sendMulticast() throws IOException {
        for (int group = 0; group < scenario.groups(); group++) {
            send(UdpNetwork.group(group), DATA, recipients(group, scenario.groups()));
        }
    }

    private int recipients(int group, int groups) {
        int copies = 0;
        for (int id = group; id < live.length; id += groups) {
            if (id != SOURCE && live[id]) copies++;
        }
        return copies;
    }

    private void gossipCycle() throws IOException {
        PacketType type = window.hasMessage() ? DATA : PULL;
        for (int i = 0; i < scenario.contacts(); i++) {
            sendPeer(sampler.pick(i), type);
        }
    }

    void replyTo(int recipient) throws IOException {
        sendPeer(recipient, DATA);
    }

    private void sendPeer(int recipient, PacketType type) throws IOException {
        send(network.peer(recipient), type, live[recipient] ? 1 : 0);
    }

    private void send(InetSocketAddress target, PacketType type, int copies) throws IOException {
        long time = now();
        if (!window.active(time)) return;
        long timestamp = type == DATA ? window.start : time;
        boolean sent = network.send(sequence++, type, timestamp, target);
        window.recordSend(type, time, copies, sent);
    }
}
