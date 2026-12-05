package uk.ac.kcl.medtraj.extraction.llm;

import lombok.extern.slf4j.Slf4j;

/** Counts model calls and logs a one-line summary at most once a minute while calls are being made. */
@Slf4j
class LlmCallStats {

    private final long intervalMs;
    private final String label;
    private long windowStart = System.currentTimeMillis();
    private long ok, failed, totalMs, maxMs, promptTokens, completionTokens;
    private long allOk, allFailed, allPromptTokens, allCompletionTokens;

    LlmCallStats(long intervalMs, String label) {
        this.intervalMs = intervalMs;
        this.label = label;
    }

    synchronized void success(long ms, long promptTok, long completionTok) {
        ok++; allOk++; totalMs += ms; maxMs = Math.max(maxMs, ms);
        promptTokens += Math.max(0, promptTok); completionTokens += Math.max(0, completionTok);
        allPromptTokens += Math.max(0, promptTok); allCompletionTokens += Math.max(0, completionTok);
        maybeLog();
    }

    synchronized void failure(long ms) {
        failed++; allFailed++; totalMs += ms; maxMs = Math.max(maxMs, ms);
        maybeLog();
    }

    /** Totals since start: ok, failed, prompt tokens, completion tokens. */
    synchronized long[] totals() {
        return new long[]{allOk, allFailed, allPromptTokens, allCompletionTokens};
    }

    private void maybeLog() {
        long now = System.currentTimeMillis();
        if (now - windowStart < intervalMs) return;
        long n = ok + failed;
        log.info("LLM calls to {} in the last {}s: {} ok, {} failed; mean {} ms, max {} ms; {} prompt + {} completion tokens"
                        + " (since start: {} ok, {} failed)", label, (now - windowStart) / 1000, ok, failed,
                n == 0 ? 0 : totalMs / n, maxMs, promptTokens, completionTokens, allOk, allFailed);
        windowStart = now; ok = failed = totalMs = maxMs = promptTokens = completionTokens = 0;
    }
}
