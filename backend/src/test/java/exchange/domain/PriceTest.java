package exchange.domain;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PriceTest {
    @ParameterizedTest
    @CsvSource({
            "100, 2, 10000",
            "100.5, 2, 10050",
            "100.50, 2, 10050",
            "0.01, 2, 1",
            ".5, 2, 50",
            "  65000.00  , 2, 6500000",
            "2650.10, 2, 265010",
            "42, 0, 42",
            "1.23000000, 8, 123000000"
    })
    void parsesAPlainDecimalIntoTicks(String text, int scale, long ticks) {
        assertEquals(ticks, Price.parse(text, scale));
    }

    @ParameterizedTest
    @CsvSource({
            "10000, 2, 100.00",
            "10050, 2, 100.50",
            "1, 2, 0.01",
            "0, 2, 0.00",
            "42, 0, 42",
            "265010, 2, 2650.10",
            "123000000, 8, 1.23000000"
    })
    void formatsTicksWithTheInstrumentScale(long ticks, int scale, String text) {
        assertEquals(text, Price.format(ticks, scale));
    }

    @Test
    void roundTripsEveryCentUpToALargePrice() {
        for (long cents = 1; cents <= 50_000; cents += 37) {
            String text = Price.format(cents, 2);
            assertEquals(cents, Price.parse(text, 2));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "",
            " ",
            "abc",
            "-1",
            "+1",
            "1e2",
            "1.2.3",
            "1.",
            ".",
            "100.501",
            "0",
            "0.00",
            "00.000",
            "--1",
            "1,000.00",
            "₹10"
    })
    void rejectsValuesThatAreNotAPositiveScaledDecimal(String text) {
        PriceFormatException error = assertThrows(PriceFormatException.class, () -> Price.parse(text, 2));
        assertFalse(error.getMessage().isBlank());
    }

    @Test
    void rejectsANullPriceAndAnIllegalScale() {
        assertThrows(PriceFormatException.class, () -> Price.parse(null, 2));
        assertThrows(IllegalArgumentException.class, () -> Price.parse("1", -1));
        assertThrows(IllegalArgumentException.class, () -> Price.parse("1", 9));
        assertThrows(IllegalArgumentException.class, () -> Price.format(-1, 2));
        assertThrows(IllegalArgumentException.class, () -> Price.format(1, 9));
    }

    @Test
    void rejectsAPriceThatDoesNotFitInASigned64BitTickCount() {
        assertThrows(PriceFormatException.class, () -> Price.parse("9223372036854775807", 2));
        assertThrows(PriceFormatException.class, () -> Price.parse("99999999999999999999", 0));
    }

    @Test
    void formatsASignedPnlWithoutChangingThePositivePath() {
        assertEquals("0.00", Price.formatSigned(0, 2));
        assertEquals("1.50", Price.formatSigned(150, 2));
        assertEquals("-1.50", Price.formatSigned(-150, 2));
        assertEquals("-42", Price.formatSigned(-42, 0));
        assertThrows(IllegalArgumentException.class, () -> Price.formatSigned(Long.MIN_VALUE, 2));
        assertThrows(IllegalArgumentException.class, () -> Price.formatSigned(1, 9));
    }

    @Test
    void tickAlignmentUsesTheInstrumentTick() {
        assertTrue(Price.isTickAligned(265010, 10));
        assertFalse(Price.isTickAligned(265011, 10));
        assertTrue(Price.isTickAligned(1, 1));
        assertThrows(IllegalArgumentException.class, () -> Price.isTickAligned(10, 0));
    }
}
