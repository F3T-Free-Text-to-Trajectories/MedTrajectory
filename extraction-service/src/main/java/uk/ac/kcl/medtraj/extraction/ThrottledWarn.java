package uk.ac.kcl.medtraj.extraction;

import org.slf4j.Logger;

import java.util.concurrent.atomic.AtomicLong;

/**
 * Logs a warning at most once per interval, with how many were suppressed in between, so an unreachable service
 * does not write one line per note.
 */
public final class ThrottledWarn {

    private final Logger log;
    private final long intervalMs;
    private final AtomicLong last = new AtomicLong(0);
    private final AtomicLong suppressed = new AtomicLong(0);

    public ThrottledWarn(Logger log, long intervalMs) {
        this.log = log;
        this.intervalMs = intervalMs;
    }

    public void warn(String format, Object... args) {
        long now = System.currentTimeMillis(), prev = last.get();
        if (now - prev >= intervalMs && last.compareAndSet(prev, now)) {
            long n = suppressed.getAndSet(0);
            log.warn(n > 0 ? format + " [" + n + " similar warnings in the last " + (now - prev) / 1000 + "s not shown]"
                    : format, args);
        } else {
            suppressed.incrementAndGet();
        }
    }
}
