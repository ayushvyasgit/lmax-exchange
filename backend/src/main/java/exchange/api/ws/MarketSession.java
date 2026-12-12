package exchange.api.ws;

import com.fasterxml.jackson.core.JsonProcessingException;
import exchange.api.Json;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * One upgraded socket. The reader decodes frames and the writer drains a
 * bounded queue. A slow consumer is closed rather than allowed to stall the book.
 */
public final class MarketSession {
    private static final int QUEUE_CAPACITY = 256;
    private static final byte[] HEADER_END = {'\r', '\n', '\r', '\n'};

    private final long id;
    private final Socket socket;
    private final MarketDataHub hub;
    private final InputStream in;
    private final OutputStream out;
    private final BlockingQueue<String> outbound = new ArrayBlockingQueue<>(QUEUE_CAPACITY);
    private final AtomicBoolean closed = new AtomicBoolean();
    private final Thread reader;
    private final Thread writer;
    private volatile Subscription subscription;
    private volatile boolean upgraded;

    public MarketSession(Socket socket, MarketDataHub hub, int id) throws IOException {
        this.id = id;
        this.socket = socket;
        this.hub = hub;
        this.in = socket.getInputStream();
        this.out = socket.getOutputStream();
        this.reader = new Thread(this::readLoop, "market-read-" + id);
        this.writer = new Thread(this::writeLoop, "market-write-" + id);
        this.reader.setDaemon(true);
        this.writer.setDaemon(true);
    }

    public void start() {
        reader.start();
    }

    public long id() {
        return id;
    }

    public void arm(Subscription subscription) {
        this.subscription = subscription;
    }

    public void disarm() {
        this.subscription = null;
    }

    public Subscription subscription() {
        return subscription;
    }

    public void offer(String json) {
        if (closed.get() || json == null) {
            return;
        }
        if (!outbound.offer(json)) {
            close(1013, "slow consumer");
        }
    }

    public void close(int code, String reason) {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        disarm();
        hub.unregister(this);
        synchronized (out) {
            try {
                if (upgraded) {
                    writeFrameLocked(WsCodec.close(code, reason));
                }
            } catch (IOException ignored) {
                // The peer has already gone.
            }
            try {
                socket.close();
            } catch (IOException ignored) {
                // Already closed.
            }
        }
        writer.interrupt();
    }

    private void readLoop() {
        try {
            if (!handshake()) {
                socket.close();
                return;
            }
            hub.register(this);
            writer.start();
            WsCodec.Decoder decoder = new WsCodec.Decoder();
            byte[] buffer = new byte[4096];
            int read;
            while (!closed.get() && (read = in.read(buffer)) >= 0) {
                decoder.append(buffer, 0, read);
                for (WsCodec.Frame frame : decoder.drain()) {
                    if (!handle(frame)) {
                        return;
                    }
                }
            }
        } catch (WsProtocolException ex) {
            close(1002, ex.getMessage());
            return;
        } catch (RuntimeException ex) {
            close(1011, "unexpected error");
            return;
        } catch (IOException ex) {
            // The socket closed under us.
        } finally {
            close(1000, "bye");
        }
    }

    private boolean handshake() throws IOException {
        ByteArrayOutputStream header = new ByteArrayOutputStream();
        int matched = 0;
        while (header.size() < 8192) {
            int value = in.read();
            if (value < 0) {
                return false;
            }
            header.write(value);
            if (value == HEADER_END[matched]) {
                matched++;
                if (matched == HEADER_END.length) {
                    break;
                }
            } else {
                matched = value == HEADER_END[0] ? 1 : 0;
            }
        }
        if (matched != HEADER_END.length) {
            writeRaw(WsHandshake.response(new WsHandshake.Request("GET", "/too-large", java.util.Map.of())));
            return false;
        }
        byte[] response;
        try {
            response = WsHandshake.response(WsHandshake.parse(header.toString(StandardCharsets.ISO_8859_1)));
        } catch (WsProtocolException ex) {
            response = tooLargeFallback(ex.getMessage());
        }
        writeRaw(response);
        upgraded = WsHandshake.accepted(response);
        return upgraded;
    }

    private boolean handle(WsCodec.Frame frame) throws IOException {
        switch (frame.opcode()) {
            case WsCodec.OP_TEXT -> {
                onText(decodeText(frame.payload()));
                return true;
            }
            case WsCodec.OP_BINARY -> {
                close(1003, "binary frames are not supported");
                return false;
            }
            case WsCodec.OP_PING -> {
                writeFrame(new WsCodec.Frame(true, WsCodec.OP_PONG, frame.payload()));
                return true;
            }
            case WsCodec.OP_PONG -> {
                return true;
            }
            case WsCodec.OP_CLOSE -> {
                close(1000, "bye");
                return false;
            }
            default -> {
                close(1002, "opcode is not supported");
                return false;
            }
        }
    }

    private void onText(String text) {
        ClientCommand command;
        try {
            command = Json.mapper().readValue(text, ClientCommand.class);
        } catch (JsonProcessingException ex) {
            offer(hub.error("BAD_REQUEST", "message is not valid JSON"));
            return;
        }
        if (command == null || command.op() == null || command.op().isBlank()) {
            offer(hub.error("BAD_REQUEST", "op is required"));
            return;
        }
        switch (command.op().trim().toLowerCase(Locale.ROOT)) {
            case "subscribe" -> {
                if (command.symbol() == null || command.symbol().isBlank()) {
                    offer(hub.error("BAD_REQUEST", "symbol is required"));
                    return;
                }
                hub.subscribe(this, command.symbol(), command.account(), command.depth(), command.trades());
            }
            case "unsubscribe" -> hub.unsubscribe(this);
            case "ping" -> offer(hub.pong());
            default -> offer(hub.error("BAD_REQUEST", "unknown op " + command.op()));
        }
    }

    private void writeLoop() {
        try {
            while (!closed.get()) {
                String message = outbound.poll(500, TimeUnit.MILLISECONDS);
                if (message != null) {
                    writeFrame(new WsCodec.Frame(true, WsCodec.OP_TEXT, message.getBytes(StandardCharsets.UTF_8)));
                }
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } catch (IOException ex) {
            close(1011, "write failed");
        }
    }

    private void writeFrame(WsCodec.Frame frame) throws IOException {
        synchronized (out) {
            if (closed.get() && frame.opcode() != WsCodec.OP_CLOSE) {
                return;
            }
            writeFrameLocked(frame);
        }
    }

    private void writeFrameLocked(WsCodec.Frame frame) throws IOException {
        out.write(WsCodec.encodeServer(frame));
        out.flush();
    }

    private void writeRaw(byte[] bytes) throws IOException {
        synchronized (out) {
            out.write(bytes);
            out.flush();
        }
    }

    private static String decodeText(byte[] payload) {
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(payload))
                    .toString();
        } catch (CharacterCodingException ex) {
            throw new WsProtocolException("text is not utf-8");
        }
    }

    private static byte[] tooLargeFallback(String message) {
        String body = "HTTP/1.1 400 Bad Request\r\nContent-Length: " + message.length() + "\r\nConnection: close\r\n\r\n" + message;
        return body.getBytes(StandardCharsets.UTF_8);
    }
}
