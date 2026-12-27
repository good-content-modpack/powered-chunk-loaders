package com.goodcontent.poweredchunkloaders;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;

/** Index visible columns once per allocation; colocated receivers share one sky projection. */
final class AtmosphericEchoIndex {
    static final int MAX_ECHOES = 16;
    private static final int BUCKET = 128, RADIUS = AethereumAllocation.ECHO_VIEW_DISTANCE;
    record Echo(int x, int z, String state) {}
    private record Ranked(Echo echo, double distance) {}
    private static final Comparator<Ranked> NEAREST = Comparator.comparingDouble(Ranked::distance)
            .thenComparingInt(r -> r.echo.x).thenComparingInt(r -> r.echo.z);
    private final Map<Long,List<Echo>> buckets = new HashMap<>();

    AtmosphericEchoIndex(Collection<Echo> echoes) {
        var columns = new HashMap<Long,Echo>();
        for (var echo : echoes) columns.merge(key(echo.x, echo.z), echo,
                (a,b) -> priority(a.state) >= priority(b.state) ? a : b);
        for (var echo : columns.values()) buckets.computeIfAbsent(key(Math.floorDiv(echo.x,BUCKET),
                Math.floorDiv(echo.z,BUCKET)), unused -> new ArrayList<>()).add(echo);
    }

    List<Echo> nearby(double x, double z) {
        if (!Double.isFinite(x) || !Double.isFinite(z) || Math.abs(x) > Integer.MAX_VALUE || Math.abs(z) > Integer.MAX_VALUE)
            return List.of();
        var best = new PriorityQueue<Ranked>(MAX_ECHOES, NEAREST.reversed());
        int x0=bucket(x-RADIUS), x1=bucket(x+RADIUS), z0=bucket(z-RADIUS), z1=bucket(z+RADIUS);
        for (int bx=x0;bx<=x1;bx++) for (int bz=z0;bz<=z1;bz++) {
            var bucket = buckets.get(key(bx,bz));
            if (bucket == null) continue;
            for (var echo : bucket) {
                double dx=x-echo.x,dz=z-echo.z, distance=dx*dx+dz*dz;
                if (distance >= RADIUS*RADIUS) continue;
                var candidate=new Ranked(echo,distance);
                if (best.size()<MAX_ECHOES) best.add(candidate);
                else if (NEAREST.compare(candidate,best.peek()) < 0) { best.remove();best.add(candidate); }
            }
        }
        return best.stream().sorted(NEAREST).map(Ranked::echo).toList();
    }

    private static int bucket(double value) { return (int)Math.floor(value / BUCKET); }
    private static long key(int x,int z) { return ((long)x<<32) ^ (z&0xffffffffL); }
    private static int priority(String state) {
        return switch (state) {case "SUPPLIED" -> 4;case "STANDBY" -> 3;case "STARVED" -> 2;case "DISCONNECTED" -> 1;default -> 0;};
    }
}
