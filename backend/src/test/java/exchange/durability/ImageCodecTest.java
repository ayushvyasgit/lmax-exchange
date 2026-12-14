package exchange.durability;

import exchange.domain.NewOrder;
import exchange.domain.Order;
import exchange.domain.OrderStatus;
import exchange.domain.OrderType;
import exchange.domain.Side;
import exchange.domain.TimeInForce;
import exchange.engine.MatchingEngine;
import exchange.snapshot.BookImage;
import exchange.snapshot.SymbolBook;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ImageCodecTest {
    @Test
    void anEmptyImageRoundTrips() {
        String text = ImageCodec.encode(BookImage.empty());
        assertEquals("IMAGE 1\nCURSORS 1 1 1\nEND\n", text);
        assertEquals(BookImage.empty(), ImageCodec.decode(text));
    }

    @Test
    void aClientOrderIdWithASpaceStaysInTheOrder() {
        Order order = new Order(
                1, "desk bid", "BTC-USD", Side.BUY, OrderType.LIMIT, TimeInForce.GTC,
                6_500_000L, 2, 0, OrderStatus.NEW, null, 1, "DESK"
        );
        BookImage image = new BookImage(2, 1, 2, List.of(order), List.of(), List.of(
                new SymbolBook("BTC-USD", 1, List.of(1L), List.of())
        ));
        String text = ImageCodec.encode(image);
        assertTrue(text.contains("8:desk bid"));
        assertEquals(image, ImageCodec.decode(text));
        assertEquals("desk bid", ImageCodec.decode(text).order(1).clientOrderId());
    }

    @Test
    void aLiveBookRoundTripsAndInstalls() {
        MatchingEngine engine = MatchingEngine.withDefaults();
        engine.submit(new NewOrder(
                "BTC-USD", Side.SELL, OrderType.LIMIT, TimeInForce.GTC, 6_500_000L, 4, "maker", "DESK"
        ));
        engine.submit(new NewOrder(
                "BTC-USD", Side.BUY, OrderType.LIMIT, TimeInForce.GTC, 6_500_000L, 1, "taker", "TAKER"
        ));
        engine.submit(new NewOrder(
                "ETH-USD", Side.BUY, OrderType.LIMIT, TimeInForce.GTC, 350_000L, 2, "ether", "DESK"
        ));
        engine.submit(new NewOrder(
                "XAU-USD", Side.BUY, OrderType.MARKET, TimeInForce.IOC, null, 1, "empty", "TAKER"
        ));
        engine.cancel(3);

        BookImage image = engine.image();
        assertEquals(OrderStatus.PARTIALLY_FILLED, image.order(1).status());
        assertEquals(OrderStatus.FILLED, image.order(2).status());
        assertEquals(OrderStatus.CANCELLED, image.order(3).status());
        assertEquals(OrderStatus.REJECTED, image.order(4).status());
        assertEquals(null, image.order(4).priceTicks());
        assertTrue(image.tradeCount() >= 1);
        assertTrue(image.positions().size() >= 2);

        String text = ImageCodec.encode(image);
        BookImage decoded = ImageCodec.decode(text);
        assertEquals(image, decoded);

        MatchingEngine restored = MatchingEngine.withDefaults();
        restored.install(decoded);
        assertEquals(image, restored.image());
        assertEquals(image.depth("BTC-USD"), restored.depth("BTC-USD", 10));
    }

    @Test
    void aTornImageAndALineOutOfOrderAreRejected() {
        assertThrows(DurableException.class, () -> ImageCodec.decode("IMAGE 1\nCURSORS 1 1 1\n"));
        assertThrows(DurableException.class, () -> ImageCodec.decode(""));
        assertThrows(DurableException.class, () -> ImageCodec.decode("IMAGE 1\nCURSORS 01 1 1\nEND\n"));
        String swapped = """
                IMAGE 1
                CURSORS 2 1 2
                BOOK 7:BTC-USD 1 1 1
                ORDER 1 - 7:BTC-USD BUY LIMIT GTC 100 1 0 NEW - 1 4:DESK
                END
                """;
        DurableException error = assertThrows(DurableException.class, () -> ImageCodec.decode(swapped));
        assertEquals("order follows a book", error.getMessage());
    }

    @Test
    void aTradeWithoutABookIsRejected() {
        String text = """
                IMAGE 1
                CURSORS 3 2 4
                TRADE 1 7:BTC-USD 100 1 2 1 BUY 3
                END
                """;
        DurableException error = assertThrows(DurableException.class, () -> ImageCodec.decode(text));
        assertEquals("trade is outside a book", error.getMessage());
    }
}
