package org.itmo.network;

import org.itmo.experiment.Scenario;
import org.itmo.results.NodeReport;
import org.itmo.results.TrafficStats;
import org.junit.jupiter.api.Test;

import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.List;
import java.util.concurrent.Executors;

import static org.itmo.experiment.Scenario.Algorithm.*;
import static org.itmo.network.ControlChannel.Message.*;
import static org.itmo.network.UdpNetwork.PacketType.*;
import static org.junit.jupiter.api.Assertions.*;

class ControlChannelTest {
    @Test
    void onlyTheSourceReceivesPublishAndBothNodesReceiveFinish() throws Exception {
        var address = InetAddress.getLoopbackAddress();
        try (var reader = Executors.newSingleThreadExecutor();
             var listener = new ServerSocket(0, 2, address);
             var source = new ControlChannel(new Socket(address, listener.getLocalPort()));
             var sourceSocket = listener.accept();
             var initSource = new ControlChannel(sourceSocket);
             var receiver = new ControlChannel(new Socket(address, listener.getLocalPort()));
             var initReceiver = new ControlChannel(listener.accept())) {
            sourceSocket.setSoTimeout(2000);
            long start = 1_800_000_000_000_000_000L;
            source.ready();
            receiver.ready();
            initSource.awaitReady();
            initReceiver.awaitReady();
            var commands = reader.submit(() -> {
                source.awaitPublish(42);
                source.published(42, start);
                return source.awaitFinish(42);
            });
            assertEquals(start, initSource.publish(42));
            initSource.finish(42, start);
            initReceiver.finish(42, start);
            assertEquals(start, receiver.awaitFinish(42));
            assertEquals(start, commands.get());

            initReceiver.finish(42, start);
            assertThrows(IOException.class, () -> receiver.awaitFinish(43));
        }
    }

    @Test
    void retainedMessageCodesStayStable() throws IOException {
        int code = 1;
        for (var message : List.of(CONFIG, READY, ARRIVAL, RESULT)) {
            assertEquals(message, ControlChannel.Message.fromCode(code++));
        }
        assertThrows(IOException.class, () -> ControlChannel.Message.fromCode(5));
        assertThrows(IOException.class, () -> ControlChannel.Message.fromCode(6));
        code = 0;
        for (var algorithm : List.of(UNICAST, MULTICAST, BROADCAST, GOSSIP_PUSH, GOSSIP_PUSH_PULL)) {
            assertEquals(algorithm, Scenario.Algorithm.fromCode(code++));
        }
        assertEquals(DATA, UdpNetwork.PacketType.fromCode((byte) 1));
        assertEquals(PULL, UdpNetwork.PacketType.fromCode((byte) 2));
        assertNull(UdpNetwork.PacketType.fromCode((byte) 3));
        assertNull(UdpNetwork.PacketType.fromCode((byte) 99));
        assertThrows(IOException.class, () -> ControlChannel.Message.fromCode(0));
        assertThrows(IOException.class, () -> Scenario.Algorithm.fromCode(255));
    }

    @Test
    void consecutiveConfigsAndCleanDisconnect() throws IOException {
        var address = InetAddress.getLoopbackAddress();
        try (var listener = new ServerSocket(0, 1, address);
             var client = new Socket(address, listener.getLocalPort());
             var node = new ControlChannel(client);
             var init = new ControlChannel(listener.accept())) {
            client.setSoTimeout(2000);
            var scenario = Scenario.defaults(GOSSIP_PUSH, 128, .15, .10).toBuilder()
                    .seed(2).contacts(3).gossipIntervalMs(20).build();
            var config = new ControlChannel.Config(580, scenario, 2000);
            var next = new ControlChannel.Config(581, scenario, 5000);
            init.sendConfig(config);
            init.sendConfig(next);
            assertEquals(config, node.nextConfig());
            assertEquals(next, node.nextConfig());
            init.close();
            assertNull(node.nextConfig());
        }
    }

    @Test
    void directResultAndGossipNotificationUseTheSameConnection() throws Exception {
        var address = InetAddress.getLoopbackAddress();
        try (var listener = new ServerSocket(0, 1, address);
             var node = new ControlChannel(new Socket(address, listener.getLocalPort()));
             var socket = listener.accept();
             var init = new ControlChannel(socket)) {
            socket.setSoTimeout(2000);
            var live = new boolean[]{true, true};
            node.sendResult(580, new NodeReport(-1, new TrafficStats(), 5000));
            assertEquals(-1, init.readResult(1, 580, new DeliveryObserver(live)).receivedAt());

            var observer = new DeliveryObserver(live);
            node.notifyArrival();
            node.sendResult(581, new NodeReport(123, new TrafficStats(), 456));
            assertEquals(123, init.readResult(1, 581, observer).receivedAt());
            long deadline = UdpNetwork.now() + 1_000_000_000L;
            observer.awaitFullCoverage(deadline);
            assertTrue(UdpNetwork.now() < deadline);

            node.notifyArrival();
            node.close();
            assertThrows(EOFException.class, () -> init.readResult(1, 582, new DeliveryObserver(live)));
        }
    }

    @Test
    void rejectsReportFromAnotherPublication() throws IOException {
        var address = InetAddress.getLoopbackAddress();
        try (var listener = new ServerSocket(0, 1, address);
             var node = new ControlChannel(new Socket(address, listener.getLocalPort()));
             var init = new ControlChannel(listener.accept())) {
            node.sendResult(580, NodeReport.offline());
            var observer = new DeliveryObserver(new boolean[]{true, false});
            var error = assertThrows(IOException.class, () -> init.readResult(1, 581, observer));
            assertEquals("Node 1 reported run 580, expected 581", error.getMessage());
        }
    }

    @Test
    void truncatedConfigIsAnError() throws IOException {
        var address = InetAddress.getLoopbackAddress();
        try (var listener = new ServerSocket(0, 1, address);
             var client = new Socket(address, listener.getLocalPort());
             var node = new ControlChannel(client);
             var init = listener.accept()) {
            client.setSoTimeout(2000);
            init.getOutputStream().write(CONFIG.code);
            init.shutdownOutput();
            assertThrows(EOFException.class, node::nextConfig);
        }
    }

    @Test
    void resultPreservesFieldOrder() throws IOException {
        var address = InetAddress.getLoopbackAddress();
        try (var listener = new ServerSocket(0, 1, address);
             var node = new ControlChannel(new Socket(address, listener.getLocalPort()));
             var init = listener.accept()) {
            init.setSoTimeout(2000);
            var traffic = new TrafficStats();
            traffic.dataSent = 2;
            traffic.pullSent = 3;
            traffic.expected = 4;
            traffic.received = 5;
            traffic.injectedDrops = 6;
            traffic.sendFailures = 7;
            traffic.duplicates = 8;
            node.sendResult(580, new NodeReport(1, traffic, 9));
            var in = new DataInputStream(init.getInputStream());
            assertEquals(RESULT.code, in.readUnsignedByte());
            assertEquals(580, in.readLong());
            for (int field = 1; field <= 9; field++) assertEquals(field, in.readLong());
        }
    }
}
