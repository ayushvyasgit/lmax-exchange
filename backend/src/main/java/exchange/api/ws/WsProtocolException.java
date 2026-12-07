package exchange.api.ws;

/** A WebSocket frame or handshake the server will not accept. */
public final class WsProtocolException extends RuntimeException {
    public WsProtocolException(String message) {
        super(message);
    }
}
