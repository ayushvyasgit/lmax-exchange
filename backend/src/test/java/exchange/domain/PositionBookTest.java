package exchange.domain;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PositionBookTest {
    private final PositionBook book = new PositionBook();

    @Test
    void aBuyOpensALongAtThatPrice() {
        Position position = book.apply("desk", "btc-usd", Side.BUY, 6_500_000, 2, 4);

        assertEquals("DESK", position.accountId());
        assertEquals("BTC-USD", position.symbol());
        assertEquals(2, position.netQuantity());
        assertEquals(13_000_000, position.openCostTicks());
        assertEquals(6_500_000, position.averagePriceTicks());
        assertEquals(0, position.realizedPnlTicks());
        assertEquals(2, position.buyQuantity());
        assertEquals(0, position.sellQuantity());
        assertEquals(1, position.tradeCount());
        assertEquals("LONG", position.exposure());
        assertEquals(position, book.find("DESK", "BTC-USD").orElseThrow());
    }

    @Test
    void addingToALongReweightsTheAverageAndKeepsTheResidualCost() {
        book.apply("TAKER", "ETH-USD", Side.BUY, 100, 1, 1);
        Position position = book.apply("TAKER", "ETH-USD", Side.BUY, 103, 1, 2);

        assertEquals(2, position.netQuantity());
        assertEquals(203, position.openCostTicks());
        assertEquals(101, position.averagePriceTicks());
        assertEquals(0, position.realizedPnlTicks());
    }

    @Test
    void closingPartOfALongRealizesPnlAndLeavesTheResidualCost() {
        book.apply("TAKER", "BTC-USD", Side.BUY, 100, 1, 1);
        book.apply("TAKER", "BTC-USD", Side.BUY, 103, 1, 2);

        Position position = book.apply("TAKER", "BTC-USD", Side.SELL, 110, 1, 3);

        assertEquals(1, position.netQuantity());
        assertEquals(102, position.openCostTicks());
        assertEquals(102, position.averagePriceTicks());
        assertEquals(9, position.realizedPnlTicks());
        assertEquals(2, position.buyQuantity());
        assertEquals(1, position.sellQuantity());
        assertEquals(3, position.tradeCount());
    }

    @Test
    void closingALongFlatClearsTheCost() {
        book.apply("DESK", "BTC-USD", Side.BUY, 10_000, 4, 1);
        Position flat = book.apply("DESK", "BTC-USD", Side.SELL, 10_050, 4, 2);

        assertTrue(flat.isFlat());
        assertEquals(0, flat.openCostTicks());
        assertEquals(0, flat.averagePriceTicks());
        assertEquals(200, flat.realizedPnlTicks());
        assertEquals("FLAT", flat.exposure());
        assertEquals(List.of(flat), book.forAccount("desk"));
    }

    @Test
    void aSellPastFlatFlipsThePositionAndRealizesOnlyTheClosedSlice() {
        book.apply("TAKER", "BTC-USD", Side.BUY, 100, 5, 1);
        Position flipped = book.apply("TAKER", "BTC-USD", Side.SELL, 110, 8, 2);

        assertEquals(-3, flipped.netQuantity());
        assertEquals(330, flipped.openCostTicks());
        assertEquals(110, flipped.averagePriceTicks());
        assertEquals(50, flipped.realizedPnlTicks());
        assertEquals("SHORT", flipped.exposure());
        assertEquals(3, flipped.absQuantity());
    }

    @Test
    void coveringAShortRealizesTheDifferenceAndAFurtherSellExtendsIt() {
        book.apply("TAKER", "XAU-USD", Side.SELL, 200, 2, 1);
        Position covered = book.apply("TAKER", "XAU-USD", Side.BUY, 180, 2, 2);
        assertTrue(covered.isFlat());
        assertEquals(40, covered.realizedPnlTicks());

        book.apply("PROP", "BTC-USD", Side.SELL, 50, 1, 1);
        Position more = book.apply("PROP", "BTC-USD", Side.SELL, 70, 1, 2);
        assertEquals(-2, more.netQuantity());
        assertEquals(120, more.openCostTicks());
        assertEquals(60, more.averagePriceTicks());

        Position partialCover = book.apply("PROP", "BTC-USD", Side.BUY, 40, 1, 3);
        assertEquals(-1, partialCover.netQuantity());
        assertEquals(60, partialCover.openCostTicks());
        assertEquals(20, partialCover.realizedPnlTicks());
        assertEquals(List.of("PROP", "TAKER"), book.all().stream().map(Position::accountId).distinct().toList());
    }

    @Test
    void accountsStaySeparateAndALosingShortIsNegativePnl() {
        book.apply("DESK", "BTC-USD", Side.SELL, 100, 2, 1);
        book.apply("TAKER", "BTC-USD", Side.BUY, 100, 2, 1);

        Position desk = book.apply("DESK", "BTC-USD", Side.BUY, 130, 2, 2);
        Position taker = book.find("TAKER", "BTC-USD").orElseThrow();

        assertEquals(-60, desk.realizedPnlTicks());
        assertTrue(desk.isFlat());
        assertEquals(2, taker.netQuantity());
        assertEquals(200, taker.openCostTicks());
        assertEquals(List.of("DESK", "TAKER"), book.all().stream().map(Position::accountId).toList());
    }

    @Test
    void rejectsABlankFillAndASequenceThatDoesNotAdvance() {
        book.apply("DESK", "BTC-USD", Side.BUY, 10, 1, 5);
        Position secondLeg = book.apply("DESK", "BTC-USD", Side.SELL, 10, 1, 5);
        assertTrue(secondLeg.isFlat());
        assertEquals(0, secondLeg.realizedPnlTicks());
        assertThrows(IllegalArgumentException.class, () -> book.apply("DESK", "BTC-USD", Side.BUY, 10, 1, 4));
        assertThrows(IllegalArgumentException.class, () -> book.apply(" ", "BTC-USD", Side.BUY, 10, 1, 6));
        assertThrows(IllegalArgumentException.class, () -> book.apply("DESK", "BTC-USD", null, 10, 1, 6));
        assertThrows(IllegalArgumentException.class, () -> book.apply("DESK", "BTC-USD", Side.BUY, 0, 1, 6));
        assertThrows(IllegalArgumentException.class, () -> book.apply("DESK", "BTC-USD", Side.BUY, 10, 0, 6));
        assertEquals(2, book.find("DESK", "BTC-USD").orElseThrow().tradeCount());
    }

    @Test
    void aConstructedPositionMustAgreeWithItsAverage() {
        assertThrows(IllegalArgumentException.class, () -> new Position(
                "DESK", "BTC-USD", 2, 203, 100, 0, 2, 0, 2, 1));
        assertThrows(IllegalArgumentException.class, () -> new Position(
                "DESK", "BTC-USD", 0, 1, 0, 0, 0, 0, 0, 1));
    }
}
