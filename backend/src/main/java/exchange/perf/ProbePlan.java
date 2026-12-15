package exchange.perf;

/**
 * How many samples a latency probe keeps. Warmup runs the same commands and
 * drops those times, so the first trips through the ring are not in the report.
 * The probe builds its own engine. This plan does not name the live book.
 */
public record ProbePlan(String symbol, int warmup, int iterations) {
    public static final String DEFAULT_SYMBOL = "BTC-USD";
    public static final int DEFAULT_WARMUP = 20;
    public static final int DEFAULT_ITERATIONS = 200;
    public static final int MAX_WARMUP = 200;
    public static final int MAX_ITERATIONS = 2_000;

    public ProbePlan {
        if (symbol == null || symbol.isBlank()) {
            throw new IllegalArgumentException("symbol is required");
        }
        symbol = symbol.trim();
        if (warmup < 0 || warmup > MAX_WARMUP) {
            throw new IllegalArgumentException("warmup must be between 0 and " + MAX_WARMUP);
        }
        if (iterations < 1 || iterations > MAX_ITERATIONS) {
            throw new IllegalArgumentException("iterations must be between 1 and " + MAX_ITERATIONS);
        }
    }

    public static ProbePlan defaults() {
        return new ProbePlan(DEFAULT_SYMBOL, DEFAULT_WARMUP, DEFAULT_ITERATIONS);
    }
}
