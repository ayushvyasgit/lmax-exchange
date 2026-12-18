package exchange.unmarshal;

import exchange.domain.NewOrder;
import exchange.domain.OrderType;
import exchange.domain.Price;
import exchange.domain.SelfTradeMode;
import exchange.domain.Side;
import exchange.domain.TimeInForce;
import exchange.ingress.IngressEvent;
import exchange.journal.JournalCodec;
import exchange.journal.JournalKind;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UnmarshallerTest {
    @Test
    void aRoundTripAgreesFieldForField() {
        NewOrder order = order(Side.BUY, OrderType.LIMIT, TimeInForce.GTC, 6_500_000L, 2, "take 1", "TAKER");
        DecodedCommand decoded = decode(order);
        Unmarshaller.requireAgrees(enter(order), decoded);
        assertEquals(JournalKind.ENTER, decoded.kind());
        assertEquals(0L, decoded.cancelOrderId());
        assertEquals(order, decoded.order());
        assertEquals(order.symbol(), decoded.order().symbol());
        assertEquals(order.side(), decoded.order().side());
        assertEquals(order.type(), decoded.order().type());
        assertEquals(order.timeInForce(), decoded.order().timeInForce());
        assertEquals(order.priceTicks(), decoded.order().priceTicks());
        assertEquals(order.quantity(), decoded.order().quantity());
        assertEquals(order.clientOrderId(), decoded.order().clientOrderId());
        assertEquals(order.accountId(), decoded.order().accountId());
        assertEquals(JournalCodec.encodeEnter(order), decoded.line());
        assertNull(Unmarshaller.disagreement(enter(order), decoded));
    }

    @Test
    void aMarketOrderWithNoClientIdAndNoAccountRoundTrips() {
        NewOrder order = new NewOrder("ETH-USD", Side.SELL, OrderType.MARKET, TimeInForce.IOC, null, 4, null, null);
        DecodedCommand decoded = decode(order);
        Unmarshaller.requireAgrees(enter(order), decoded);
        assertNull(decoded.order().priceTicks());
        assertNull(decoded.order().clientOrderId());
        assertNull(decoded.order().accountId());
        assertTrue(decoded.line().contains(" - "));
        assertTrue(decoded.line().endsWith(" - -"));
    }

    @Test
    void anEmptyClientOrderIdStaysEmpty() {
        NewOrder order = order(Side.BUY, OrderType.LIMIT, TimeInForce.FOK, 100L, 1, "", "DESK");
        DecodedCommand decoded = decode(order);
        Unmarshaller.requireAgrees(enter(order), decoded);
        assertEquals("", decoded.order().clientOrderId());
        assertTrue(decoded.line().contains(" 0:"));
    }

    @Test
    void aSymbolWithASpaceRoundTrips() {
        NewOrder order = new NewOrder("BTC USD", Side.BUY, OrderType.LIMIT, TimeInForce.GTC, 10L, 1, "id 2", "DESK");
        DecodedCommand decoded = decode(order);
        Unmarshaller.requireAgrees(enter(order), decoded);
        assertEquals("BTC USD", decoded.order().symbol());
        assertEquals("id 2", decoded.order().clientOrderId());
    }

    @Test
    void aCancelRoundTrips() {
        String line = JournalCodec.encodeCancel(15);
        DecodedCommand decoded = Unmarshaller.decode(4, line);
        IngressEvent event = new IngressEvent();
        event.prepare(9);
        event.cancel(15);
        Unmarshaller.requireAgrees(event, decoded);
        assertEquals(JournalKind.CANCEL, decoded.kind());
        assertEquals(15L, decoded.cancelOrderId());
        assertNull(decoded.order());
        assertEquals("CANCEL 15", decoded.line());
        assertEquals(4L, decoded.index());
    }

    @Test
    void theFirstDifferingFieldIsNamedAndTheLaterOnesAreIgnored() {
        NewOrder claim = order(Side.BUY, OrderType.LIMIT, TimeInForce.GTC, 10_000L, 1, "mine", "DESK");
        NewOrder line = order(Side.SELL, OrderType.MARKET, TimeInForce.IOC, 50_000L, 9, "other", "TAKER");
        line = new NewOrder("ETH-USD", line.side(), line.type(), line.timeInForce(), line.priceTicks(), line.quantity(), line.clientOrderId(), line.accountId());
        DecodedCommand decoded = decoded(line);
        UnmarshalException error = assertThrows(UnmarshalException.class, () -> Unmarshaller.requireAgrees(enter(claim), decoded));
        assertEquals(UnmarshalReject.SYMBOL, error.reason());
        assertEquals(3L, error.index());
        assertEquals("symbol ETH-USD does not match the command BTC-USD", error.getMessage());
    }

    @Test
    void sideTypeTimeInForcePriceQuantityClientAndAccountEachNameThemselves() {
        NewOrder claim = order(Side.BUY, OrderType.LIMIT, TimeInForce.GTC, 10_000L, 1, "mine", "DESK");
        assertField(claim, retouch(Side.SELL, claim.type(), claim.timeInForce(), claim.priceTicks(), claim.quantity(), claim.clientOrderId(), claim.accountId(), claim.symbol()), UnmarshalReject.SIDE, "side SELL does not match the command BUY");
        assertField(claim, retouch(claim.side(), OrderType.MARKET, claim.timeInForce(), null, claim.quantity(), claim.clientOrderId(), claim.accountId(), claim.symbol()), UnmarshalReject.TYPE, "type MARKET does not match the command LIMIT");
        assertField(claim, retouch(claim.side(), claim.type(), TimeInForce.IOC, claim.priceTicks(), claim.quantity(), claim.clientOrderId(), claim.accountId(), claim.symbol()), UnmarshalReject.TIME_IN_FORCE, "time in force IOC does not match the command GTC");
        assertField(claim, retouch(claim.side(), claim.type(), claim.timeInForce(), 10_010L, claim.quantity(), claim.clientOrderId(), claim.accountId(), claim.symbol()), UnmarshalReject.PRICE, "price 10010 does not match the command 10000");
        assertField(claim, retouch(claim.side(), claim.type(), claim.timeInForce(), null, claim.quantity(), claim.clientOrderId(), claim.accountId(), claim.symbol()), UnmarshalReject.PRICE, "price - does not match the command 10000");
        assertField(claim, retouch(claim.side(), claim.type(), claim.timeInForce(), claim.priceTicks(), 8, claim.clientOrderId(), claim.accountId(), claim.symbol()), UnmarshalReject.QUANTITY, "quantity 8 does not match the command 1");
        assertField(claim, retouch(claim.side(), claim.type(), claim.timeInForce(), claim.priceTicks(), claim.quantity(), "other", claim.accountId(), claim.symbol()), UnmarshalReject.CLIENT_ORDER_ID, "client order id other does not match the command mine");
        assertField(claim, retouch(claim.side(), claim.type(), claim.timeInForce(), claim.priceTicks(), claim.quantity(), null, claim.accountId(), claim.symbol()), UnmarshalReject.CLIENT_ORDER_ID, "client order id - does not match the command mine");
        assertField(claim, retouch(claim.side(), claim.type(), claim.timeInForce(), claim.priceTicks(), claim.quantity(), "", claim.accountId(), claim.symbol()), UnmarshalReject.CLIENT_ORDER_ID, "client order id  does not match the command mine");
        assertField(claim, retouch(claim.side(), claim.type(), claim.timeInForce(), claim.priceTicks(), claim.quantity(), claim.clientOrderId(), "TAKER", claim.symbol()), UnmarshalReject.ACCOUNT, "account TAKER does not match the command DESK");
        assertField(claim, retouch(claim.side(), claim.type(), claim.timeInForce(), claim.priceTicks(), claim.quantity(), claim.clientOrderId(), null, claim.symbol()), UnmarshalReject.ACCOUNT, "account - does not match the command DESK");
    }

    @Test
    void preventionIsNamedAfterTheAccountAndAnOlderLineAllowsTheTrade() {
        NewOrder claim = order(Side.BUY, OrderType.LIMIT, TimeInForce.GTC, 10_000L, 1, "mine", "DESK");
        assertEquals(SelfTradeMode.ALLOW, claim.prevention());
        Unmarshaller.requireAgrees(enter(claim), decode(claim));

        NewOrder decrement = new NewOrder(
                claim.symbol(), claim.side(), claim.type(), claim.timeInForce(), claim.priceTicks(),
                claim.quantity(), claim.clientOrderId(), claim.accountId(), SelfTradeMode.DECREMENT
        );
        Unmarshaller.requireAgrees(enter(decrement), decode(decrement));
        assertTrue(JournalCodec.encodeEnter(decrement).endsWith(" DECREMENT"));
        assertField(
                claim,
                decrement,
                UnmarshalReject.PREVENTION,
                "prevention DECREMENT does not match the command ALLOW"
        );
        assertField(
                decrement,
                claim,
                UnmarshalReject.PREVENTION,
                "prevention ALLOW does not match the command DECREMENT"
        );
    }

    @Test
    void kindAndCancelIdAreNamed() {
        NewOrder claim = order(Side.BUY, OrderType.LIMIT, TimeInForce.GTC, 10_000L, 1, "mine", "DESK");
        DecodedCommand cancel = Unmarshaller.decode(2, "CANCEL 4");
        UnmarshalException kind = assertThrows(UnmarshalException.class, () -> Unmarshaller.requireAgrees(enter(claim), cancel));
        assertEquals(UnmarshalReject.KIND, kind.reason());
        assertEquals("kind CANCEL does not match the command ENTER", kind.getMessage());

        IngressEvent event = new IngressEvent();
        event.prepare(1);
        event.cancel(4);
        UnmarshalException swapped = assertThrows(
                UnmarshalException.class,
                () -> Unmarshaller.requireAgrees(event, decode(claim))
        );
        assertEquals(UnmarshalReject.KIND, swapped.reason());
        assertEquals("kind ENTER does not match the command CANCEL", swapped.getMessage());

        IngressEvent wrongId = new IngressEvent();
        wrongId.prepare(1);
        wrongId.cancel(9);
        UnmarshalException id = assertThrows(UnmarshalException.class, () -> Unmarshaller.requireAgrees(wrongId, cancel));
        assertEquals(UnmarshalReject.ORDER_ID, id.reason());
        assertEquals("order id 4 does not match the command 9", id.getMessage());
        assertEquals(2L, id.index());
    }

    @Test
    void anUnarmedSlotIsAKindFault() {
        IngressEvent event = new IngressEvent();
        event.prepare(1);
        NewOrder claim = order(Side.BUY, OrderType.LIMIT, TimeInForce.GTC, 10_000L, 1, "mine", "DESK");
        UnmarshalException error = assertThrows(
                UnmarshalException.class,
                () -> Unmarshaller.requireAgrees(event, decode(claim))
        );
        assertEquals(UnmarshalReject.KIND, error.reason());
        assertEquals("kind ENTER does not match the command NONE", error.getMessage());
    }

    @Test
    void aBrokenLineIsRejectedBeforeACommandExists() {
        UnmarshalException empty = assertThrows(UnmarshalException.class, () -> Unmarshaller.decode(6, ""));
        assertEquals(UnmarshalReject.LINE, empty.reason());
        assertEquals(6L, empty.index());
        assertTrue(empty.getMessage().startsWith("line is not a command"));

        UnmarshalException kind = assertThrows(UnmarshalException.class, () -> Unmarshaller.decode(6, "AMEND 1"));
        assertEquals(UnmarshalReject.LINE, kind.reason());
        assertTrue(kind.getMessage().contains("unknown journal kind"));

        UnmarshalException zero = assertThrows(UnmarshalException.class, () -> Unmarshaller.decode(6, "CANCEL 0"));
        assertEquals(UnmarshalReject.LINE, zero.reason());
        assertTrue(zero.getMessage().contains("order id must be positive"));

        UnmarshalException truncated = assertThrows(UnmarshalException.class, () -> Unmarshaller.decode(6, "ENTER 7:BTC"));
        assertEquals(UnmarshalReject.LINE, truncated.reason());
        assertTrue(truncated.getMessage().contains("truncated"));

        UnmarshalException account = assertThrows(
                UnmarshalException.class,
                () -> Unmarshaller.decode(6, "ENTER 7:BTC-USD BUY LIMIT GTC 100 1 4:mine 18:NOT_A_REAL_ACCOUNT")
        );
        assertEquals(UnmarshalReject.LINE, account.reason());
        assertTrue(account.getMessage().contains("account id is too long"));

        assertThrows(IllegalArgumentException.class, () -> Unmarshaller.decode(0, "CANCEL 1"));
        assertThrows(IllegalArgumentException.class, () -> new DecodedCommand(0, JournalKind.CANCEL, null, 1, "CANCEL 1"));
        assertThrows(IllegalArgumentException.class, () -> new DecodedCommand(1, JournalKind.ENTER, null, 0, "ENTER"));
        assertThrows(IllegalArgumentException.class, () -> new UnmarshalException(null, 1, "detail"));
        assertThrows(IllegalArgumentException.class, () -> new UnmarshalException(UnmarshalReject.LINE, 0, "detail"));
        assertThrows(IllegalArgumentException.class, () -> new UnmarshalException(UnmarshalReject.LINE, 1, " "));
    }

    @Test
    void aReadIsNotACommand() {
        IngressEvent event = new IngressEvent();
        event.prepare(1);
        event.apply(engine -> null);
        NewOrder claim = order(Side.BUY, OrderType.LIMIT, TimeInForce.GTC, 10_000L, 1, "mine", "DESK");
        UnmarshalException error = assertThrows(
                UnmarshalException.class,
                () -> Unmarshaller.requireAgrees(event, decode(claim))
        );
        assertEquals(UnmarshalReject.KIND, error.reason());
        assertEquals("kind ENTER does not match the command APPLY", error.getMessage());
    }

    private static void assertField(NewOrder claim, NewOrder line, UnmarshalReject reason, String message) {
        DecodedCommand decoded = decoded(line);
        UnmarshalException error = assertThrows(UnmarshalException.class, () -> Unmarshaller.requireAgrees(enter(claim), decoded));
        assertEquals(reason, error.reason());
        assertEquals(message, error.getMessage());
        assertEquals(reason, Unmarshaller.disagreement(enter(claim), decoded));
    }

    private static DecodedCommand decode(NewOrder order) {
        return Unmarshaller.decode(3, JournalCodec.encodeEnter(order));
    }

    private static DecodedCommand decoded(NewOrder order) {
        return new DecodedCommand(3, JournalKind.ENTER, order, 0L, JournalCodec.encodeEnter(order));
    }

    private static IngressEvent enter(NewOrder order) {
        IngressEvent event = new IngressEvent();
        event.prepare(1);
        event.enter(order);
        return event;
    }

    private static NewOrder order(
            Side side,
            OrderType type,
            TimeInForce timeInForce,
            long priceTicks,
            long quantity,
            String clientOrderId,
            String accountId
    ) {
        return new NewOrder("BTC-USD", side, type, timeInForce, priceTicks, quantity, clientOrderId, accountId);
    }

    private static NewOrder retouch(
            Side side,
            OrderType type,
            TimeInForce timeInForce,
            Long priceTicks,
            long quantity,
            String clientOrderId,
            String accountId,
            String symbol
    ) {
        return new NewOrder(symbol, side, type, timeInForce, priceTicks, quantity, clientOrderId, accountId);
    }

    @Test
    void priceParseAgreesWithTheTicksOnTheLine() {
        long ticks = Price.parse("65000.00", 2);
        NewOrder order = order(Side.BUY, OrderType.LIMIT, TimeInForce.GTC, ticks, 1, "desk", "desk");
        DecodedCommand decoded = decode(order);
        Unmarshaller.requireAgrees(enter(order), decoded);
        assertEquals(6_500_000L, decoded.order().priceTicks());
        assertEquals("DESK", decoded.order().accountId());
    }
}
