package exchange.api.dto;

import exchange.perf.ProbePlan;

/**
 * A request to time a private book. Missing fields use the probe defaults.
 * This does not name an order on the live book.
 */
public record ProbeRequest(Integer iterations, Integer warmup, String symbol) {
    public ProbePlan plan() {
        String chosen = symbol == null || symbol.isBlank() ? ProbePlan.DEFAULT_SYMBOL : symbol;
        int warm = warmup == null ? ProbePlan.DEFAULT_WARMUP : warmup;
        int count = iterations == null ? ProbePlan.DEFAULT_ITERATIONS : iterations;
        return new ProbePlan(chosen, warm, count);
    }
}
