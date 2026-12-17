package org.itmo.results;

import org.itmo.experiment.Scenario;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public record DeliveryStats(int eligible, int reached, long t90, long t99, long t100) {
    public double coverage() {
        return (double) reached / eligible;
    }

    public static DeliveryStats calculate(boolean[] live, long[] delays) {
        int eligible = 0;
        List<Long> arrivals = new ArrayList<>();
        for (int id = 0; id < live.length; id++) {
            if (id == Scenario.SOURCE || !live[id]) continue;
            eligible++;
            long time = delays[id];
            if (time >= 0) arrivals.add(time);
        }
        Collections.sort(arrivals);
        return new DeliveryStats(eligible, arrivals.size(), threshold(arrivals, eligible, 90),
                threshold(arrivals, eligible, 99), threshold(arrivals, eligible, 100));
    }

    private static long threshold(List<Long> arrivals, int eligible, int percent) {
        int required = Math.ceilDiv(percent * eligible, 100);
        return arrivals.size() >= required ? arrivals.get(required - 1) : -1;
    }
}
