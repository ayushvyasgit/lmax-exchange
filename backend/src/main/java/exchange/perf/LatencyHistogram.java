package exchange.perf;

import java.util.ArrayList;
import java.util.List;

/**
 * Log-linear histogram of non-negative nanosecond samples. Each power of two
 * is split into {@value #SUB_BUCKETS} sub-buckets, from 1 ns up to 2^40 ns.
 * A zero sample has its own bucket. Anything at or above 2^40 ns shares one
 * saturated tail. The count, the sum, the minimum, and the maximum are exact.
 * A percentile is interpolated inside the bucket that holds that rank, then
 * clamped to the exact minimum and maximum, so a published percentile never
 * sits outside the samples that were recorded.
 * <p>
 * The matching engine does not use this class and does not read a clock.
 * The caller of a command records the round trip after the result has returned.
 */
public final class LatencyHistogram {
    public static final int SUB_BUCKETS = 32;
    /** Magnitudes 0 through 39 cover the half-open range [1, 2^40). */
    public static final int MAGNITUDES = 40;
    /** Zero bucket, then the magnitude grid, then one saturated tail. */
    public static final int LENGTH = 1 + MAGNITUDES * SUB_BUCKETS + 1;
    public static final int SATURATED = LENGTH - 1;

    private final long[] counts;
    private long samples;
    private long sum;
    private long min = Long.MAX_VALUE;
    private long max;

    public LatencyHistogram() {
        this.counts = new long[LENGTH];
    }

    private LatencyHistogram(long[] counts, long samples, long sum, long min, long max) {
        this.counts = counts;
        this.samples = samples;
        this.sum = sum;
        this.min = min;
        this.max = max;
    }

    public void record(long nanos) {
        if (nanos < 0) {
            throw new IllegalArgumentException("latency cannot be negative");
        }
        counts[indexOf(nanos)]++;
        samples++;
        sum += nanos;
        if (nanos < min) {
            min = nanos;
        }
        if (nanos > max) {
            max = nanos;
        }
    }

    /** A snapshot. Later records on either histogram leave the other one alone. */
    public LatencyHistogram freeze() {
        return new LatencyHistogram(counts.clone(), samples, sum, min, max);
    }

    public boolean isEmpty() {
        return samples == 0;
    }

    public long count() {
        return samples;
    }

    public long sum() {
        return sum;
    }

    public long min() {
        requireSamples();
        return min;
    }

    public long max() {
        requireSamples();
        return max;
    }

    /** Integer mean, truncating toward zero. */
    public long mean() {
        requireSamples();
        return sum / samples;
    }

    public long countAt(int index) {
        if (index < 0 || index >= LENGTH) {
            throw new IllegalArgumentException("bucket is out of range");
        }
        return counts[index];
    }

    /**
     * The value at {@code quantile} in {@code [0, 1]}. Rank is
     * {@code ceil(quantile * count)}, counting from 1. Inside that bucket the
     * rank sits halfway through its own share of the bucket. The ends are exact:
     * quantile 0 is the minimum and quantile 1 is the maximum. The result is
     * then clamped to those two samples.
     */
    public double percentile(double quantile) {
        double interpolated = interpolate(quantile);
        long low = min;
        long high = max;
        if (interpolated < low) {
            return low;
        }
        if (interpolated > high) {
            return high;
        }
        return interpolated;
    }

    /**
     * The same rank as {@link #percentile(double)}, before clamping.
     * A constant sample interpolates toward the middle of its bucket, which can
     * sit above every recorded value. Callers that publish a number use
     * {@link #percentile(double)} instead.
     */
    public double interpolate(double quantile) {
        if (Double.isNaN(quantile) || quantile < 0.0 || quantile > 1.0) {
            throw new IllegalArgumentException("quantile must be between 0 and 1");
        }
        requireSamples();
        if (quantile == 0.0) {
            return min;
        }
        if (quantile == 1.0) {
            return max;
        }
        long rank = (long) Math.ceil(quantile * samples);
        if (rank < 1) {
            rank = 1;
        } else if (rank > samples) {
            rank = samples;
        }
        long seen = 0;
        for (int index = 0; index < counts.length; index++) {
            long count = counts[index];
            if (count == 0) {
                continue;
            }
            if (seen + count >= rank) {
                long lower = lowerBound(index);
                long upper = upperBound(index);
                double fraction = (rank - seen - 0.5) / (double) count;
                if (fraction < 0.0) {
                    fraction = 0.0;
                } else if (fraction > 1.0) {
                    fraction = 1.0;
                }
                double span = (double) upper - (double) lower;
                return lower + fraction * span;
            }
            seen += count;
        }
        return max;
    }

    /** Occupied buckets, lowest bound first. */
    public List<LatencyBucket> buckets() {
        List<LatencyBucket> found = new ArrayList<>();
        for (int index = 0; index < counts.length; index++) {
            if (counts[index] > 0) {
                found.add(new LatencyBucket(lowerBound(index), upperBound(index), counts[index]));
            }
        }
        return List.copyOf(found);
    }

    public static int indexOf(long nanos) {
        if (nanos < 0) {
            throw new IllegalArgumentException("latency cannot be negative");
        }
        if (nanos == 0) {
            return 0;
        }
        int magnitude = 63 - Long.numberOfLeadingZeros(nanos);
        if (magnitude >= MAGNITUDES) {
            return SATURATED;
        }
        long base = 1L << magnitude;
        int sub = (int) ((nanos - base) * SUB_BUCKETS / base);
        if (sub < 0) {
            sub = 0;
        } else if (sub >= SUB_BUCKETS) {
            sub = SUB_BUCKETS - 1;
        }
        return 1 + magnitude * SUB_BUCKETS + sub;
    }

    /** Inclusive lower bound of the bucket. */
    public static long lowerBound(int index) {
        checkIndex(index);
        if (index == 0) {
            return 0L;
        }
        if (index == SATURATED) {
            return 1L << MAGNITUDES;
        }
        int slot = index - 1;
        int magnitude = slot / SUB_BUCKETS;
        int sub = slot % SUB_BUCKETS;
        long base = 1L << magnitude;
        return base + (sub * base) / SUB_BUCKETS;
    }

    /**
     * Exclusive upper bound, or {@link Long#MAX_VALUE} for the saturated tail,
     * which is inclusive of that value.
     */
    public static long upperBound(int index) {
        checkIndex(index);
        if (index == SATURATED) {
            return Long.MAX_VALUE;
        }
        long lower = lowerBound(index);
        for (int next = index + 1; next < LENGTH; next++) {
            long candidate = lowerBound(next);
            if (candidate > lower) {
                return candidate;
            }
        }
        return Long.MAX_VALUE;
    }

    private void requireSamples() {
        if (samples == 0) {
            throw new IllegalStateException("histogram is empty");
        }
    }

    private static void checkIndex(int index) {
        if (index < 0 || index >= LENGTH) {
            throw new IllegalArgumentException("bucket is out of range");
        }
    }
}
