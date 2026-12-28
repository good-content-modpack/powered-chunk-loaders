package com.goodcontent.poweredchunkloaders.blockentity;

/** Final visible segment changes, rate-limited independently of saving exact charge. */
public final class ChargeIndicatorSync {
    private static final long MIN_INTERVAL = 20;
    private int lastSegments = -1;
    private long lastTick;

    public boolean due(long tick, int segments) {
        return segments != lastSegments && (lastSegments < 0 || tick < lastTick || tick - lastTick >= MIN_INTERVAL);
    }

    public void sent(long tick, int segments) {
        lastTick = tick;
        lastSegments = segments;
    }
}
