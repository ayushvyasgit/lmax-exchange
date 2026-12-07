package exchange.api.ws;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WsHandshakeTest {
    @Test
    void aVersion13UpgradeOnTheMarketPathIsAccepted() {
        WsHandshake.Request request = WsHandshake.parse(sample("/ws/v1/market?depth=1"));
        assertEquals("GET", request.method());
        assertEquals("/ws/v1/market", request.path());
        assertEquals("websocket", request.header("Upgrade"));
        byte[] response = WsHandshake.response(request);
        assertTrue(WsHandshake.accepted(response));
        String text = new String(response, StandardCharsets.US_ASCII);
        assertTrue(text.contains("Sec-WebSocket-Accept: s3pPLMBiTxaQ9kYGzzhZRbK+xOo="));
    }

    @Test
    void theWrongPathMethodOrKeyIsAnHttpError() {
        assertTrue(status(WsHandshake.response(WsHandshake.parse(sample("/api/v1/orders")))).startsWith("HTTP/1.1 404 "));
        String post = sample("/ws/v1/market").replace("GET ", "POST ");
        assertTrue(status(WsHandshake.response(WsHandshake.parse(post))).startsWith("HTTP/1.1 405 "));
        String badKey = sample("/ws/v1/market").replace("dGhlIHNhbXBsZSBub25jZQ==", "abc");
        assertTrue(status(WsHandshake.response(WsHandshake.parse(badKey))).startsWith("HTTP/1.1 400 "));
        assertThrows(WsProtocolException.class, () -> WsHandshake.parse("not a request"));
    }

    private static String sample(String path) {
        return "GET " + path + " HTTP/1.1\r\n"
                + "Host: localhost\r\n"
                + "Upgrade: websocket\r\n"
                + "Connection: keep-alive, Upgrade\r\n"
                + "Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\n"
                + "Sec-WebSocket-Version: 13\r\n"
                + "\r\n";
    }

    private static String status(byte[] response) {
        String text = new String(response, StandardCharsets.US_ASCII);
        int end = text.indexOf("\r\n");
        return end < 0 ? text : text.substring(0, end);
    }
}
