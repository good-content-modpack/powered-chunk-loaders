package com.goodcontent.poweredchunkloaders.nativefixture.glm;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/** JDK-only, read-only public-view projection. Observations are deliberately NOT atomic. */
public record RegistryCallbackSnapshot(int size, boolean empty, int keys, int visitedKeys,
        long collectionSum, boolean truncated, String entries) {
    public static final int MAX_KEYS = 128;

    public static RegistryCallbackSnapshot read(int size, boolean empty,
            Map<?, ? extends Collection<?>> view, Function<Object, String> keyScalar) {
        return measure(size, empty, view).describe(keyScalar);
    }

    private record Sample(Object key, int count) {}
    record Measurement(RegistryCallbackSnapshot counts, List<Sample> samples) {
        RegistryCallbackSnapshot describe(Function<Object, String> keyScalar) {
            StringBuilder entries = new StringBuilder();
            for (var sample : samples) {
                if (!entries.isEmpty()) entries.append(',');
                entries.append(scalar(keyScalar.apply(sample.key()))).append(':').append(sample.count());
            }
            return new RegistryCallbackSnapshot(counts.size(), counts.empty(), counts.keys(), counts.visitedKeys(),
                    counts.collectionSum(), counts.truncated(), entries.toString());
        }
    }

    static Measurement measure(int size, boolean empty, Map<?, ? extends Collection<?>> view) {
        int keys = view.size(), visited = 0;
        long sum = 0;
        List<Sample> samples = new ArrayList<>(8);
        var iterator = view.entrySet().iterator();
        while (visited < MAX_KEYS && iterator.hasNext()) {
            var entry = iterator.next();
            int count = entry.getValue().size();
            if (visited < 8) samples.add(new Sample(entry.getKey(), count));
            sum += count;
            visited++;
        }
        return new Measurement(new RegistryCallbackSnapshot(size, empty, keys, visited, sum,
                iterator.hasNext() || keys > visited, ""), samples);
    }

    public boolean asymmetric() {
        return empty != (keys == 0) || empty != (size == 0) || collectionSum > size
                || (!truncated && collectionSum < size);
    }

    public String fields() {
        return "size=" + size + " empty=" + empty + " keys=" + keys + " visited_keys=" + visitedKeys
            + " collection_sum=" + collectionSum + " truncated=" + truncated
            + " asymmetric=" + asymmetric() + " entries=" + entries;
    }

    public static String scalar(String value) {
        if (value == null) return "null";
        return value.substring(0, Math.min(value.length(), 160)).replaceAll("[^A-Za-z0-9_.$:/@,=+\\-]", "_");
    }
}
