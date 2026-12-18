package exchange.unmarshal;

import exchange.domain.NewOrder;
import exchange.ingress.IngressEvent;
import exchange.journal.JournalCodec;
import exchange.journal.JournalKind;

import java.util.Objects;

/**
 * Decodes a confirmed journal line and checks it against the command the producer claimed.
 * The line is the source of the command the book will apply. A disagreement is named by the
 * first field that differs, in a fixed order, so a caller can reject before the book changes.
 */
public final class Unmarshaller {
    private Unmarshaller() {
    }

    public static DecodedCommand decode(long index, String line) {
        if (index <= 0) {
            throw new IllegalArgumentException("index must be positive");
        }
        try {
            JournalCodec.Command command = JournalCodec.decode(line);
            return new DecodedCommand(index, command.kind(), command.order(), command.cancelOrderId(), line);
        } catch (IllegalArgumentException ex) {
            String message = ex.getMessage();
            if (message == null || message.isBlank()) {
                message = "line is not a command";
            } else {
                message = "line is not a command: " + message;
            }
            throw new UnmarshalException(UnmarshalReject.LINE, index, message);
        }
    }

    public static void requireAgrees(IngressEvent event, DecodedCommand decoded) {
        Objects.requireNonNull(event, "event");
        Objects.requireNonNull(decoded, "decoded");
        UnmarshalReject field = disagreement(event, decoded);
        if (field != null) {
            throw new UnmarshalException(field, decoded.index(), detail(field, event, decoded));
        }
    }

    static UnmarshalReject disagreement(IngressEvent event, DecodedCommand decoded) {
        boolean enter = event.kind() == IngressEvent.Kind.ENTER;
        boolean cancel = event.kind() == IngressEvent.Kind.CANCEL;
        if (enter) {
            if (decoded.kind() != JournalKind.ENTER || event.order() == null) {
                return UnmarshalReject.KIND;
            }
            NewOrder claim = event.order();
            NewOrder line = decoded.order();
            if (!Objects.equals(claim.symbol(), line.symbol())) {
                return UnmarshalReject.SYMBOL;
            }
            if (claim.side() != line.side()) {
                return UnmarshalReject.SIDE;
            }
            if (claim.type() != line.type()) {
                return UnmarshalReject.TYPE;
            }
            if (claim.timeInForce() != line.timeInForce()) {
                return UnmarshalReject.TIME_IN_FORCE;
            }
            if (!Objects.equals(claim.priceTicks(), line.priceTicks())) {
                return UnmarshalReject.PRICE;
            }
            if (claim.quantity() != line.quantity()) {
                return UnmarshalReject.QUANTITY;
            }
            if (!Objects.equals(claim.clientOrderId(), line.clientOrderId())) {
                return UnmarshalReject.CLIENT_ORDER_ID;
            }
            if (!Objects.equals(claim.accountId(), line.accountId())) {
                return UnmarshalReject.ACCOUNT;
            }
            if (claim.prevention() != line.prevention()) {
                return UnmarshalReject.PREVENTION;
            }
            return null;
        }
        if (cancel) {
            if (decoded.kind() != JournalKind.CANCEL) {
                return UnmarshalReject.KIND;
            }
            if (event.orderId() != decoded.cancelOrderId()) {
                return UnmarshalReject.ORDER_ID;
            }
            return null;
        }
        return UnmarshalReject.KIND;
    }

    private static String detail(UnmarshalReject field, IngressEvent event, DecodedCommand decoded) {
        if (field == UnmarshalReject.KIND && event.kind() == IngressEvent.Kind.ENTER && event.order() == null) {
            return "enter has no order";
        }
        return switch (field) {
            case LINE -> "line is not a command";
            case KIND -> "kind " + text(decoded.kind()) + " does not match the command " + text(event.kind());
            case SYMBOL -> "symbol " + text(decoded.order().symbol())
                    + " does not match the command " + text(event.order().symbol());
            case SIDE -> "side " + text(decoded.order().side())
                    + " does not match the command " + text(event.order().side());
            case TYPE -> "type " + text(decoded.order().type())
                    + " does not match the command " + text(event.order().type());
            case TIME_IN_FORCE -> "time in force " + text(decoded.order().timeInForce())
                    + " does not match the command " + text(event.order().timeInForce());
            case PRICE -> "price " + ticks(decoded.order().priceTicks())
                    + " does not match the command " + ticks(event.order().priceTicks());
            case QUANTITY -> "quantity " + decoded.order().quantity()
                    + " does not match the command " + event.order().quantity();
            case CLIENT_ORDER_ID -> "client order id " + text(decoded.order().clientOrderId())
                    + " does not match the command " + text(event.order().clientOrderId());
            case ACCOUNT -> "account " + text(decoded.order().accountId())
                    + " does not match the command " + text(event.order().accountId());
            case PREVENTION -> "prevention " + text(decoded.order().prevention())
                    + " does not match the command " + text(event.order().prevention());
            case ORDER_ID -> "order id " + decoded.cancelOrderId() + " does not match the command " + event.orderId();
        };
    }

    private static String ticks(Long value) {
        return value == null ? "-" : Long.toString(value);
    }

    private static String text(Object value) {
        return value == null ? "-" : value.toString();
    }
}
