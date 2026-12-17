package org.itmo.node;

import java.util.SplittableRandom;

public final class PeerSampler {
    private final int[] peers;
    private final SplittableRandom random;

    public PeerSampler(int excluded, int nodes, SplittableRandom random) {
        this.random = random;
        peers = new int[nodes - 1];
        for (int i = 0; i < peers.length; i++) {
            peers[i] = i < excluded ? i : i + 1;
        }
    }

    public int pick(int index) {
        // В начале массива уже выбранные узлы. Выбираем только из оставшейся части.
        int pick = random.nextInt(index, peers.length);
        int peer = peers[pick];
        peers[pick] = peers[index];
        peers[index] = peer;
        return peer;
    }
}
