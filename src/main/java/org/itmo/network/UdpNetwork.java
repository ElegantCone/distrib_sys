package org.itmo.network;

import org.itmo.experiment.Scenario;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.nio.ByteBuffer;
import java.nio.channels.DatagramChannel;
import java.nio.channels.Selector;
import java.time.Instant;

import static java.net.StandardProtocolFamily.INET;
import static java.net.StandardSocketOptions.*;

public final class UdpNetwork implements AutoCloseable {
    static final int PORT = 24_600;
    public static final int PACKET_BYTES = 64;

    public enum PacketType {
        DATA(1), PULL(2);

        private static final PacketType[] TYPES = values();
        final byte code;

        PacketType(int code) {
            this.code = (byte) code;
        }

        static PacketType fromCode(byte code) {
            for (PacketType type : TYPES) {
                if (type.code == code) return type;
            }
            return null;
        }
    }

    public record Packet(int sender, int sequence, PacketType type, long timestamp, long at) { }

    private final long runId;
    private final int node;
    private final InetSocketAddress[] peers;
    private final DatagramChannel channel;
    private final Selector selector;
    private final ByteBuffer sendBuffer = ByteBuffer.allocate(PACKET_BYTES);
    private final ByteBuffer receiveBuffer = ByteBuffer.allocate(PACKET_BYTES + 1);
    public final InetSocketAddress broadcast;

    public UdpNetwork(ControlChannel.Config config, int node, InetAddress coordinator, String interfaceName)
            throws IOException {
        this.runId = config.runId();
        this.node = node;
        Scenario scenario = config.scenario();
        peers = new InetSocketAddress[scenario.nodes()];
        for (int id = 0; id < peers.length; id++) {
            peers[id] = peer(coordinator, id);
        }
        var nic = NetworkInterface.getByName(interfaceName);
        if (nic == null || !nic.isUp()) {
            throw new IOException("Missing or down interface: " + interfaceName);
        }
        InetAddress broadcastAddress = nic.getInterfaceAddresses().stream()
                .filter(address -> address.getAddress() instanceof Inet4Address)
                .findFirst().orElseThrow(() -> new IOException("No IPv4 address on " + interfaceName))
                .getBroadcast();
        broadcast = broadcastAddress == null ? null : new InetSocketAddress(broadcastAddress, PORT);

        channel = DatagramChannel.open(INET);
        Selector openedSelector = null;
        try {
            channel.setOption(SO_RCVBUF, 256 * 1024);
            channel.bind(new InetSocketAddress(PORT));
            channel.configureBlocking(false);
            if (scenario.algorithm() == Scenario.Algorithm.BROADCAST && node == Scenario.SOURCE) {
                if (broadcast == null) {
                    throw new IOException("No broadcast address on " + interfaceName);
                }
                channel.setOption(SO_BROADCAST, true);
            }
            if (scenario.algorithm() == Scenario.Algorithm.MULTICAST) {
                channel.setOption(IP_MULTICAST_IF, nic).setOption(IP_MULTICAST_TTL, 1);
                if (node != Scenario.SOURCE) {
                    channel.join(group(node % scenario.groups()).getAddress(), nic);
                }
            }
            openedSelector = Selector.open();
            channel.register(openedSelector, java.nio.channels.SelectionKey.OP_READ);
        } catch (IOException | RuntimeException error) {
            channel.close();
            if (openedSelector != null) {
                openedSelector.close();
            }
            throw error;
        }
        selector = openedSelector;
    }

    public static InetSocketAddress group(int group) throws IOException {
        byte[] address = {(byte) 239, (byte) 255, (byte) (42 + (group / 256)), (byte) group};
        return new InetSocketAddress(InetAddress.getByAddress(address), PORT);
    }

    static InetSocketAddress peer(InetAddress coordinator, int node) throws IOException {
        byte[] address = coordinator.getAddress();
        int offset = node + 3;
        address[2] = (byte) (offset / 256);
        address[3] = (byte) offset;
        return new InetSocketAddress(InetAddress.getByAddress(address), PORT);
    }

    public InetSocketAddress peer(int id) {
        return peers[id];
    }

    public static long now() {
        Instant instant = Instant.now();
        return instant.getEpochSecond() * 1_000_000_000L + instant.getNano();
    }

    public boolean send(int sequence, PacketType type, long timestamp, InetSocketAddress target) throws IOException {
        sendBuffer.clear();
        sendBuffer.putLong(runId).putInt(node).putInt(sequence).put(type.code).putLong(timestamp);
        sendBuffer.rewind();
        return channel.send(sendBuffer, target) == PACKET_BYTES;
    }

    public Packet read() throws IOException {
        while (true) {
            receiveBuffer.clear();
            var remote = (InetSocketAddress) channel.receive(receiveBuffer);
            if (remote == null) return null;
            receiveBuffer.flip();
            if (receiveBuffer.remaining() != PACKET_BYTES || receiveBuffer.getLong() != runId) continue;
            int sender = receiveBuffer.getInt();
            int sequence = receiveBuffer.getInt();
            PacketType type = PacketType.fromCode(receiveBuffer.get());
            if (type == null) continue;
            long timestamp = receiveBuffer.getLong();
            long receivedAt = now();
            if (sender < 0 || sender >= peers.length || sender == node || !peers[sender].equals(remote)) continue;
            return new Packet(sender, sequence, type, timestamp, receivedAt);
        }
    }

    public void waitUntil(long time) throws IOException {
        long left = time - now();
        if (left <= 0) return;
        // До первой DATA получателя могут разбудить сокет или команда по TCP.
        if (time == Long.MAX_VALUE) selector.select();
        else selector.select(Math.ceilDiv(left, 1_000_000));
        selector.selectedKeys().clear();
    }

    public void wakeUp() {
        selector.wakeup();
    }

    @Override
    public void close() throws IOException {
        try {
            channel.close();
        } finally {
            selector.close();
        }
    }
}
