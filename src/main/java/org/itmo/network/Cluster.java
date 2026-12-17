package org.itmo.network;

import org.apache.commons.io.IOUtils;
import org.itmo.experiment.Scenario;
import org.itmo.results.NodeReport;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public final class Cluster implements AutoCloseable {
    private final InetAddress address;
    private final ControlChannel[] workers;
    private final ExecutorService readers;
    private List<ControlChannel> participants = List.of();

    public Cluster(InetAddress address, int count) throws IOException {
        this.address = address;
        workers = new ControlChannel[count];
        try (var listener = new ServerSocket()) {
            listener.bind(new InetSocketAddress(address, ControlChannel.PORT), 512);
            listener.setSoTimeout(240_000);
            for (int connected = 0; connected < count; connected++) {
                register(listener.accept());
            }
        } catch (IOException | RuntimeException error) {
            try {
                IOUtils.close(workers);
            } catch (IOException closeError) {
                error.addSuppressed(closeError);
            }
            throw error;
        }
        readers = Executors.newFixedThreadPool(count);
        System.out.printf("%d Docker nodes connected%n", count);
    }

    private void register(Socket socket) throws IOException {
        try {
            var worker = new ControlChannel(socket);
            int id = worker.readNodeId();
            if (id < 0 || id >= workers.length || workers[id] != null
                    || !socket.getInetAddress().equals(UdpNetwork.peer(address, id).getAddress())) {
                throw new IOException("Invalid node registration: " + id);
            }
            workers[id] = worker;
        } catch (IOException | RuntimeException error) {
            socket.close();
            throw error;
        }
    }

    public void configureNodes(ControlChannel.Config config) throws IOException {
        int count = config.scenario().nodes();
        if (count > workers.length) {
            throw new IllegalArgumentException("The scenario exceeds the number of containers");
        }
        participants = Arrays.asList(workers).subList(0, count);
        for (var worker : participants) worker.sendConfig(config);
    }

    public void awaitReady() throws IOException {
        for (var worker : participants) worker.awaitReady();
    }

    public List<Future<NodeReport>> startReaders(long runId, DeliveryObserver observer) {
        List<Future<NodeReport>> reports = new ArrayList<>(participants.size());
        for (int node = 0; node < participants.size(); node++) {
            int id = node;
            var worker = participants.get(id);
            reports.add(readers.submit(() -> worker.readResult(id, runId, observer)));
        }
        return reports;
    }

    public long publish(long runId) throws IOException {
        return participants.get(Scenario.SOURCE).publish(runId);
    }

    public void finish(boolean[] live, long runId, long start) throws IOException {
        for (int id = 0; id < live.length; id++) {
            if (live[id]) participants.get(id).finish(runId, start);
        }
    }

    public NodeReport[] collectReports(List<Future<NodeReport>> reports) throws IOException, InterruptedException {
        NodeReport[] byNode = new NodeReport[reports.size()];
        try {
            for (int id = 0; id < reports.size(); id++) {
                byNode[id] = reports.get(id).get();
            }
        } catch (ExecutionException error) {
            throw new IOException("Could not read worker report: " + error.getCause().getMessage(), error.getCause());
        }
        return byNode;
    }

    @Override
    public void close() throws IOException {
        readers.shutdownNow();
        IOUtils.close(workers);
    }
}
