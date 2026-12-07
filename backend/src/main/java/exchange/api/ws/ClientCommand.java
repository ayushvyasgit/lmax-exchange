package exchange.api.ws;

/** A text frame from the browser. Unknown fields are ignored. */
public record ClientCommand(String op, String symbol, String account, Integer depth, Integer trades) {
}
