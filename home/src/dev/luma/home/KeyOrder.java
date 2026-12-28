package dev.luma.home;

import android.os.SystemClock;

/**
 * Keeps the taps of one phone in order. The phone sends each tap at once on whichever connection is free, so a later one
 * can arrive first. Taps that the Wi-Fi held too long are dropped, so the projector never moves long after the thumb.
 */
final class KeyOrder {
    static final long LATE_MS = 2500;
    private static final long WAIT_MS = 1200;
    final String run;
    private long next = 1;
    private long clock = Long.MAX_VALUE;

    KeyOrder(String run) {
        this.run = run;
    }

    /**
     * Waits for the taps before this one, then does it. Returns null for a repeated request, and "late" for one that is
     * too old. The time is the phone's own clock. Its fastest delivery so far tells how it differs from this one.
     */
    synchronized String inTurn(long number, long at, java.util.function.Supplier<String> press) {
        long arrived = SystemClock.elapsedRealtime();
        clock = Math.min(clock, arrived - at);
        long until = arrived + WAIT_MS;
        while (number > next && SystemClock.elapsedRealtime() < until) {
            try {
                wait(Math.max(1, until - SystemClock.elapsedRealtime()));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return null;
            }
        }
        if (number < next) {
            return null;
        }
        next = number + 1;
        try {
            return SystemClock.elapsedRealtime() - at - clock > LATE_MS ? "late" : press.get();
        } finally {
            notifyAll();
        }
    }
}
