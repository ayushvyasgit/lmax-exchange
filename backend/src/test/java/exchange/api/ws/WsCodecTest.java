package exchange.api.ws;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WsCodecTest {
    private static final byte[] MASK = {0x01, 0x02, 0x03, 0x04};

    @Test
    void theAcceptKeyMatchesTheRfcSample() {
        assertEquals("s3pPLMBiTxaQ9kYGzzhZRbK+xOo=", WsCodec.acceptKey("dGhlIHNhbXBsZSBub25jZQ=="));
    }

    @Test
    void aMaskedTextFrameRoundTripsAndAShortFrameCanArriveInPieces() {
        byte[] encoded = WsCodec.encodeClient(new WsCodec.Frame(true, WsCodec.OP_TEXT, bytes("hello")), MASK);
        WsCodec.Decoder decoder = new WsCodec.Decoder();
        decoder.append(encoded, 0, 1);
        assertTrue(decoder.drain().isEmpty());
        decoder.append(encoded, 1, encoded.length - 1);
        List<WsCodec.Frame> frames = decoder.drain();
        assertEquals(1, frames.size());
        assertEquals("hello", new String(frames.get(0).payload(), StandardCharsets.UTF_8));
        assertEquals(WsCodec.OP_TEXT, frames.get(0).opcode());
        assertTrue(frames.get(0).fin());
    }

    @Test
    void aWideLengthAndAFragmentedMessageReassembleAroundAPing() {
        byte[] payload = new byte[200];
        for (int i = 0; i < payload.length; i++) {
            payload[i] = (byte) ('a' + (i % 26));
        }
        byte[] wide = WsCodec.encodeClient(new WsCodec.Frame(true, WsCodec.OP_TEXT, payload), MASK);
        assertEquals(126, wide[1] & 0x7F);

        WsCodec.Decoder decoder = new WsCodec.Decoder();
        decoder.append(wide, 0, wide.length);
        assertEquals(200, decoder.drain().get(0).payload().length);

        feed(decoder, WsCodec.encodeClient(new WsCodec.Frame(false, WsCodec.OP_TEXT, bytes("hel")), MASK));
        feed(decoder, WsCodec.encodeClient(new WsCodec.Frame(true, WsCodec.OP_PING, bytes("z")), MASK));
        feed(decoder, WsCodec.encodeClient(new WsCodec.Frame(true, WsCodec.OP_CONTINUATION, bytes("lo")), MASK));
        List<WsCodec.Frame> frames = decoder.drain();
        assertEquals(WsCodec.OP_PING, frames.get(0).opcode());
        assertEquals("z", new String(frames.get(0).payload(), StandardCharsets.UTF_8));
        assertEquals("hello", new String(frames.get(1).payload(), StandardCharsets.UTF_8));
        assertEquals(WsCodec.OP_TEXT, frames.get(1).opcode());
    }

    @Test
    void anUnmaskedFrameReservedBitsAndAStrayContinuationAreRejected() {
        byte[] server = WsCodec.encodeServer(new WsCodec.Frame(true, WsCodec.OP_TEXT, bytes("x")));
        WsCodec.Decoder decoder = new WsCodec.Decoder();
        decoder.append(server, 0, server.length);
        assertThrows(WsProtocolException.class, decoder::drain);

        byte[] masked = WsCodec.encodeClient(new WsCodec.Frame(true, WsCodec.OP_TEXT, bytes("x")), MASK);
        masked[0] = (byte) (masked[0] | 0x40);
        WsCodec.Decoder reserved = new WsCodec.Decoder();
        reserved.append(masked, 0, masked.length);
        assertThrows(WsProtocolException.class, reserved::drain);

        byte[] continuation = WsCodec.encodeClient(new WsCodec.Frame(true, WsCodec.OP_CONTINUATION, bytes("x")), MASK);
        WsCodec.Decoder stray = new WsCodec.Decoder();
        stray.append(continuation, 0, continuation.length);
        assertThrows(WsProtocolException.class, stray::drain);
    }

    @Test
    void aCloseFrameCarriesItsCode() {
        WsCodec.Frame close = WsCodec.close(1000, "bye");
        assertEquals(1000, WsCodec.closeCode(close));
        assertArrayEquals(new byte[]{(byte) 0x03, (byte) 0xE8, 'b', 'y', 'e'}, close.payload());
        byte[] encoded = WsCodec.encodeServer(close);
        assertEquals(0x88, encoded[0] & 0xFF);
        assertEquals(0, encoded[1] & 0x80);
    }

    private static void feed(WsCodec.Decoder decoder, byte[] encoded) {
        decoder.append(encoded, 0, encoded.length);
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }
}
