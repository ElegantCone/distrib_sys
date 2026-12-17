package org.itmo.network;

import lombok.RequiredArgsConstructor;
import org.itmo.experiment.Scenario;
import org.itmo.results.NodeReport;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;

public final class ControlChannel implements Closeable {
    static final int PORT = 24_601;
    private static final int RESPONSE_TIMEOUT_MS = 12_000;

    @RequiredArgsConstructor
    enum Message {
        CONFIG(1), READY(2), ARRIVAL(3), RESULT(4), PUBLISH(7), PUBLISHED(8), FINISH(9);

        final int code;

        static Message fromCode(int code) throws IOException {
            for (Message message : values()) {
                if (message.code == code) return message;
            }
            throw new IOException("Unknown control message: " + code);
        }
    }

    public record Config(long runId, Scenario scenario, int timeoutMs) { }

    private final Socket socket;
    private final DataInputStream in;
    private final DataOutputStream out;

    ControlChannel(Socket socket) throws IOException {
        this.socket = socket;
        socket.setTcpNoDelay(true);
        in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
        out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
    }

    public static ControlChannel connect(InetAddress coordinator) throws IOException, InterruptedException {
        var address = new InetSocketAddress(coordinator, PORT);
        for (int attempt = 0; ; attempt++) {
            Socket socket = new Socket();
            try {
                socket.connect(address, 500);
                return new ControlChannel(socket);
            } catch (IOException error) {
                socket.close();
                if (attempt == 100) throw error;
                Thread.sleep(100);
            }
        }
    }

    public void register(int nodeId) throws IOException {
        out.writeInt(nodeId);
        out.flush();
    }

    int readNodeId() throws IOException {
        socket.setSoTimeout(RESPONSE_TIMEOUT_MS);
        return in.readInt();
    }

    void sendConfig(Config config) throws IOException {
        socket.setSoTimeout(config.timeoutMs() + RESPONSE_TIMEOUT_MS);
        out.writeByte(Message.CONFIG.code);
        out.writeLong(config.runId());
        config.scenario().write(out);
        out.writeInt(config.timeoutMs());
        out.flush();
    }

    public Config nextConfig() throws IOException {
        int code = in.read();
        if (code == -1) return null;
        Message message = Message.fromCode(code);
        if (message != Message.CONFIG) throw new IOException("Expected CONFIG, got " + message);
        return new Config(in.readLong(), Scenario.read(in), in.readInt());
    }

    public void ready() throws IOException {
        send(Message.READY);
    }

    void awaitReady() throws IOException {
        expect(Message.READY);
    }

    long publish(long runId) throws IOException {
        send(Message.PUBLISH, runId);
        expect(Message.PUBLISHED, runId);
        return in.readLong();
    }

    public void awaitPublish(long runId) throws IOException {
        expect(Message.PUBLISH, runId);
    }

    public void published(long runId, long start) throws IOException {
        send(Message.PUBLISHED, runId, start);
    }

    void finish(long runId, long start) throws IOException {
        send(Message.FINISH, runId, start);
    }

    public long awaitFinish(long runId) throws IOException {
        expect(Message.FINISH, runId);
        return in.readLong();
    }

    public void notifyArrival() throws IOException {
        send(Message.ARRIVAL);
    }

    public void sendResult(long runId, NodeReport report) throws IOException {
        out.writeByte(Message.RESULT.code);
        out.writeLong(runId);
        report.write(out);
        out.flush();
    }

    NodeReport readResult(int node, long runId, DeliveryObserver observer) throws IOException {
        Message message = Message.fromCode(in.readUnsignedByte());
        if (message == Message.ARRIVAL) {
            observer.arrival(node);
            expect(Message.RESULT);
        } else if (message != Message.RESULT) {
            throw new IOException("Unexpected node event: " + message);
        }
        long reportedRun = in.readLong();
        if (reportedRun != runId) {
            throw new IOException("Node " + node + " reported run " + reportedRun + ", expected " + runId);
        }
        return NodeReport.read(in);
    }

    private void send(Message message, long... fields) throws IOException {
        out.writeByte(message.code);
        for (long field : fields) out.writeLong(field);
        out.flush();
    }

    private void expect(Message message, long runId) throws IOException {
        expect(message);
        long actual = in.readLong();
        if (actual != runId) throw new IOException("Received run " + actual + ", expected " + runId);
    }

    private void expect(Message expected) throws IOException {
        Message message = Message.fromCode(in.readUnsignedByte());
        if (message != expected) throw new IOException("Expected " + expected + ", got " + message);
    }

    @Override
    public void close() throws IOException {
        socket.close();
    }
}
