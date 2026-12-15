package exchange.perf;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LatencyHistogramTest {
    @Test
    void aConstantSampleKeepsExactEndsAndInterpolatesInsideItsBucket() {
        LatencyHistogram histogram = new LatencyHistogram();
        for (int i = 0; i < 100; i++) {
            histogram.record(2048);
        }

        assertEquals(100, histogram.count());
        assertEquals(2048L * 100, histogram.sum());
        assertEquals(2048, histogram.min());
        assertEquals(2048, histogram.max());
        assertEquals(2048, histogram.mean());
        assertEquals(2048.0, histogram.percentile(0.0), 0.0);
        assertEquals(2048.0, histogram.percentile(0.50), 0.0);
        assertEquals(2048.0, histogram.percentile(1.0), 0.0);

        // 2048 is 2^11, sub-bucket 0. The bucket is [2048, 2112). Rank 50 of 100
        // sits at fraction 0.495 of that width: 2048 + 0.495 * 64.
        assertEquals(2079.68, histogram.interpolate(0.50), 1e-9);
        assertEquals(2111.04, histogram.interpolate(0.99), 1e-9);

        List<LatencyBucket> buckets = histogram.buckets();
        assertEquals(1, buckets.size());
        assertEquals(2048, buckets.get(0).lowerNanos());
        assertEquals(2112, buckets.get(0).upperNanos());
        assertEquals(100, buckets.get(0).count());
        assertEquals(100, histogram.countAt(LatencyHistogram.indexOf(2048)));
    }

    @Test
    void twoClustersSeparateAtTheMedianAndTheUpperTail() {
        LatencyHistogram histogram = new LatencyHistogram();
        for (int i = 0; i < 50; i++) {
            histogram.record(2048);
            histogram.record(1L << 20);
        }

        assertEquals(100, histogram.count());
        assertEquals(2048, histogram.min());
        assertEquals(1L << 20, histogram.max());
        assertTrue(histogram.mean() > 2048);
        assertTrue(histogram.mean() < (1L << 20));

        // The 50th rank is still in the low bucket, near its top.
        double median = histogram.interpolate(0.50);
        assertEquals(2111.36, median, 1e-9);
        assertEquals(median, histogram.percentile(0.50), 0.0);

        // Rank 90 is the 40th sample of the high bucket [2^20, 2^20 + 2^20/32).
        // Every high sample sits on the bucket floor, so the raw interpolation
        // runs past the exact maximum. The published percentile is clamped back.
        double p90 = histogram.interpolate(0.90);
        assertEquals(1_074_462.72, p90, 1e-6);
        assertTrue(p90 > histogram.max());
        assertEquals((double) histogram.max(), histogram.percentile(0.90), 0.0);
        assertTrue(histogram.percentile(0.50) < histogram.percentile(0.90));
        assertTrue(histogram.percentile(0.90) <= histogram.percentile(0.99));
        assertTrue(histogram.percentile(0.99) <= histogram.percentile(1.0));

        List<LatencyBucket> buckets = histogram.buckets();
        assertEquals(2, buckets.size());
        assertEquals(50, buckets.get(0).count());
        assertEquals(50, buckets.get(1).count());
        assertTrue(buckets.get(0).upperNanos() <= buckets.get(1).lowerNanos());
    }

    @Test
    void percentilesRiseAcrossARampAndStayInsideTheSamples() {
        LatencyHistogram histogram = new LatencyHistogram();
        for (int i = 1; i <= 1000; i++) {
            histogram.record(i * 1_000L);
        }
        double previous = histogram.percentile(0.0);
        assertEquals(1_000.0, previous, 0.0);
        for (int step = 1; step <= 100; step++) {
            double value = histogram.percentile(step / 100.0);
            assertTrue(value >= previous, "step " + step + " went backwards");
            assertTrue(value >= histogram.min());
            assertTrue(value <= histogram.max());
            previous = value;
        }
        assertEquals(1_000_000.0, histogram.percentile(1.0), 0.0);
    }

    @Test
    void aLargerSampleNeverMovesToAnEarlierBucket() {
        long[] samples = {
                0,
                1,
                2,
                3,
                31,
                32,
                33,
                1_024,
                1_055,
                1_056,
                1_000_000,
                (1L << 40) - 1,
                1L << 40,
                Long.MAX_VALUE
        };
        int previous = -1;
        for (long sample : samples) {
            int index = LatencyHistogram.indexOf(sample);
            assertTrue(index >= previous, sample + " mapped to " + index + " after " + previous);
            assertTrue(sample >= LatencyHistogram.lowerBound(index), "lower " + sample);
            long upper = LatencyHistogram.upperBound(index);
            assertTrue(sample < upper || sample == Long.MAX_VALUE, "upper " + sample);
            previous = index;
        }
        assertEquals(0, LatencyHistogram.indexOf(0));
        assertEquals(LatencyHistogram.SATURATED, LatencyHistogram.indexOf(1L << 40));
        assertEquals(LatencyHistogram.SATURATED, LatencyHistogram.indexOf(Long.MAX_VALUE));
    }

    @Test
    void everyBucketHasAPositiveWidth() {
        for (int index = 0; index < LatencyHistogram.LENGTH; index++) {
            long lower = LatencyHistogram.lowerBound(index);
            long upper = LatencyHistogram.upperBound(index);
            assertTrue(upper > lower, "index " + index + " [" + lower + ", " + upper + ")");
        }
        assertEquals(LatencyHistogram.LENGTH, LatencyHistogram.SATURATED + 1);
    }

    @Test
    void aZeroSampleAndASingleSampleHaveExactPercentiles() {
        LatencyHistogram zeros = new LatencyHistogram();
        zeros.record(0);
        zeros.record(0);
        assertEquals(0, zeros.min());
        assertEquals(0, zeros.max());
        assertEquals(0.0, zeros.percentile(0.50), 0.0);
        assertEquals(0, zeros.buckets().get(0).lowerNanos());
        assertEquals(1, zeros.buckets().get(0).upperNanos());

        LatencyHistogram one = new LatencyHistogram();
        one.record(75);
        assertEquals(75, one.min());
        assertEquals(75, one.max());
        assertEquals(75, one.mean());
        assertEquals(75.0, one.percentile(0.99), 0.0);
        assertEquals(1, one.buckets().size());
    }

    @Test
    void freezeCopiesTheCountsAndLeavesTheOriginalOpen() {
        LatencyHistogram histogram = new LatencyHistogram();
        histogram.record(100);
        histogram.record(300);
        LatencyHistogram frozen = histogram.freeze();
        histogram.record(900);

        assertEquals(2, frozen.count());
        assertEquals(400, frozen.sum());
        assertEquals(100, frozen.min());
        assertEquals(300, frozen.max());
        assertEquals(3, histogram.count());
        assertEquals(900, histogram.max());

        frozen.record(50);
        assertEquals(3, frozen.count());
        assertEquals(50, frozen.min());
        assertEquals(3, histogram.count());
        assertEquals(100, histogram.min());
    }

    @Test
    void emptyAndIllegalQueriesFail() {
        LatencyHistogram histogram = new LatencyHistogram();
        assertTrue(histogram.isEmpty());
        assertEquals(List.of(), histogram.buckets());
        assertThrows(IllegalStateException.class, histogram::min);
        assertThrows(IllegalStateException.class, histogram::max);
        assertThrows(IllegalStateException.class, histogram::mean);
        assertThrows(IllegalStateException.class, () -> histogram.percentile(0.5));
        assertThrows(IllegalArgumentException.class, () -> histogram.record(-1));
        assertThrows(IllegalArgumentException.class, () -> LatencyHistogram.indexOf(-1));
        assertThrows(IllegalArgumentException.class, () -> histogram.percentile(Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> histogram.interpolate(-0.01));
        assertThrows(IllegalArgumentException.class, () -> histogram.interpolate(1.01));
        histogram.record(10);
        assertThrows(IllegalArgumentException.class, () -> histogram.percentile(1.01));
        assertThrows(IllegalArgumentException.class, () -> histogram.countAt(-1));
        assertThrows(IllegalArgumentException.class, () -> histogram.countAt(LatencyHistogram.LENGTH));
        assertThrows(IllegalArgumentException.class, () -> LatencyHistogram.lowerBound(-1));
        assertThrows(IllegalArgumentException.class, () -> new LatencyBucket(5, 5, 1));
        assertThrows(IllegalArgumentException.class, () -> new LatencyBucket(5, 4, 1));
        assertThrows(IllegalArgumentException.class, () -> new LatencyBucket(1, 2, 0));
    }

    @Test
    void theSaturatedTailKeepsTheExactSample() {
        LatencyHistogram histogram = new LatencyHistogram();
        long huge = (1L << 40) + 25;
        histogram.record(huge);
        histogram.record(Long.MAX_VALUE);
        assertEquals(huge, histogram.min());
        assertEquals(Long.MAX_VALUE, histogram.max());
        assertEquals(huge, (long) histogram.percentile(0.0));
        assertEquals(Long.MAX_VALUE, (long) histogram.percentile(1.0));
        assertEquals(1, histogram.buckets().size());
        assertEquals(1L << 40, histogram.buckets().get(0).lowerNanos());
        assertEquals(Long.MAX_VALUE, histogram.buckets().get(0).upperNanos());
        assertEquals(2, histogram.buckets().get(0).count());
        assertTrue(histogram.percentile(0.50) >= histogram.min());
        assertTrue(histogram.percentile(0.50) <= histogram.max());
    }
}
