package uk.ac.kcl.medtraj.extraction.llm;

import lombok.extern.slf4j.Slf4j;

/** Counts model calls and logs a one-line summary at most once a minute while calls are being made. */
@Slf4j
class LlmCallStats {

    private final long intervalMs;
    private long windowStart = System.currentTimeMillis();
    private long ok, failed, totalMs, maxMs, promptTokens, completionTokens;
    private long allOk, allFailed;

    LlmCallStats(long intervalMs) {
        this.intervalMs = intervalMs;
    }

    synchronized void success(long ms, long promptTok, long completionTok) {
        ok++; allOk++; totalMs += ms; maxMs = Math.max(maxMs, ms);
        promptTokens += Math.max(0, promptTok); completionTokens += Math.max(0, completionTok);
        maybeLog();
    }

    synchronized void failure(long ms) {
        failed++; allFailed++; totalMs += ms; maxMs = Math.max(maxMs, ms);
        maybeLog();
    }

    private void maybeLog() {
        long now = System.currentTimeMillis();
        if (now - windowStart < intervalMs) return;
        long n = ok + failed;
        log.info("LLM calls in the last {}s: {} ok, {} failed; mean {} ms, max {} ms; {} prompt + {} completion tokens"
                        + " (since start: {} ok, {} failed)", (now - windowStart) / 1000, ok, failed,
                n == 0 ? 0 : totalMs / n, maxMs, promptTokens, completionTokens, allOk, allFailed);
        windowStart = now; ok = failed = totalMs = maxMs = promptTokens = completionTokens = 0;
    }
}
