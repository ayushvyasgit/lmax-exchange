package exchange.api.ws;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** The HTTP/1.1 upgrade that opens a market-data socket. */
public final class WsHandshake {
    public static final String PATH = "/ws/v1/market";

    private WsHandshake() {
    }

    public record Request(String method, String path, Map<String, String> headers) {
        public String header(String name) {
            return headers.get(name.toLowerCase(Locale.ROOT));
        }
    }

    public static Request parse(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new WsProtocolException("handshake is empty");
        }
        String[] lines = raw.split("\r\n", -1);
        if (lines.length == 0 || lines[0].isBlank()) {
            throw new WsProtocolException("handshake is missing a request line");
        }
        String[] request = lines[0].split(" ");
        if (request.length < 3 || !request[2].startsWith("HTTP/")) {
            throw new WsProtocolException("handshake request line is invalid");
        }
        String target = request[1];
        int query = target.indexOf('?');
        String path = query < 0 ? target : target.substring(0, query);
        Map<String, String> headers = new LinkedHashMap<>();
        for (int i = 1; i < lines.length; i++) {
            String line = lines[i];
            if (line.isEmpty()) {
                break;
            }
            int colon = line.indexOf(':');
            if (colon <= 0) {
                throw new WsProtocolException("handshake header is invalid");
            }
            String name = line.substring(0, colon).trim().toLowerCase(Locale.ROOT);
            String value = line.substring(colon + 1).trim();
            headers.merge(name, value, (left, right) -> left + ", " + right);
        }
        return new Request(request[0], path, headers);
    }

    public static byte[] response(Request request) {
        if (!"GET".equals(request.method())) {
            return http(405, "method is not allowed");
        }
        if (!PATH.equals(request.path())) {
            return http(404, "no such route");
        }
        if (!containsToken(request.header("upgrade"), "websocket")
                || !containsToken(request.header("connection"), "upgrade")) {
            return http(400, "expected a websocket upgrade");
        }
        String version = request.header("sec-websocket-version");
        if (!"13".equals(version)) {
            return http(400, "unsupported websocket version");
        }
        String key = request.header("sec-websocket-key");
        if (!validKey(key)) {
            return http(400, "websocket key is invalid");
        }
        String accept = WsCodec.acceptKey(key);
        String body = "HTTP/1.1 101 Switching Protocols\r\n"
                + "Upgrade: websocket\r\n"
                + "Connection: Upgrade\r\n"
                + "Sec-WebSocket-Accept: " + accept + "\r\n"
                + "\r\n";
        return body.getBytes(StandardCharsets.US_ASCII);
    }

    public static boolean accepted(byte[] response) {
        String text = new String(response, StandardCharsets.US_ASCII);
        return text.startsWith("HTTP/1.1 101 ");
    }

    private static boolean validKey(String key) {
        if (key == null || key.isBlank()) {
            return false;
        }
        try {
            byte[] decoded = Base64.getDecoder().decode(key.trim());
            return decoded.length == 16;
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    private static boolean containsToken(String header, String token) {
        if (header == null) {
            return false;
        }
        for (String part : header.split(",")) {
            if (part.trim().equalsIgnoreCase(token)) {
                return true;
            }
        }
        return false;
    }

    private static byte[] http(int status, String message) {
        byte[] body = message.getBytes(StandardCharsets.UTF_8);
        String head = "HTTP/1.1 " + status + " " + reason(status) + "\r\n"
                + "Content-Type: text/plain; charset=utf-8\r\n"
                + "Content-Length: " + body.length + "\r\n"
                + "Connection: close\r\n"
                + "\r\n";
        byte[] header = head.getBytes(StandardCharsets.US_ASCII);
        byte[] out = new byte[header.length + body.length];
        System.arraycopy(header, 0, out, 0, header.length);
        System.arraycopy(body, 0, out, header.length, body.length);
        return out;
    }

    private static String reason(int status) {
        return switch (status) {
            case 400 -> "Bad Request";
            case 404 -> "Not Found";
            case 405 -> "Method Not Allowed";
            default -> "Error";
        };
    }
}
