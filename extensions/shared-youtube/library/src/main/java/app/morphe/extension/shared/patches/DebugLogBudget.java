/* Copyright 2026 Morphe. See NOTICE for GPLv3 Section 7 terms. */
package app.morphe.extension.shared.patches;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/** Fixed, allocation-free budgets for repetitive diagnostics, not renderer/filter behavior. */
public final class DebugLogBudget {
    static final class Gate {
        final long interval;
        final AtomicLong last;
        final AtomicInteger suppressed = new AtomicInteger();
        Gate(long interval) { this.interval = interval; last = new AtomicLong(-interval); }
        int take(long now) {
            long previous = last.get();
            if (now - previous < interval || !last.compareAndSet(previous, now)) {
                suppressed.incrementAndGet();
                return -1;
            }
            return suppressed.getAndSet(0);
        }
        void reset() { last.set(-interval); suppressed.set(0); }
    }
    private static final Gate stacks = new Gate(5000);
    private static final Gate searches = new Gate(500);
    private static final Gate matches = new Gate(500);
    public static boolean stack(long now) { return stacks.take(now) >= 0; }
    public static int renderer(boolean searching, long now) { return (searching ? searches : matches).take(now); }
    public static void reset() { stacks.reset(); searches.reset(); matches.reset(); }
    private DebugLogBudget() {}
}
