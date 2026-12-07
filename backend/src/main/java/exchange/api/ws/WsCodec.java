package exchange.api.ws;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;

/**
 * RFC 6455 frames. The server writes unmasked frames and only accepts masked
 * client frames. A fragmented data message is reassembled; a control frame may
 * arrive in the middle of it.
 */
public final class WsCodec {
    public static final String GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";
    public static final int OP_CONTINUATION = 0x0;
    public static final int OP_TEXT = 0x1;
    public static final int OP_BINARY = 0x2;
    public static final int OP_CLOSE = 0x8;
    public static final int OP_PING = 0x9;
    public static final int OP_PONG = 0xA;
    public static final int MAX_INBOUND = 65_536;

    private WsCodec() {
    }

    public static String acceptKey(String clientKey) {
        if (clientKey == null || clientKey.isBlank()) {
            throw new WsProtocolException("websocket key is required");
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-1");
            byte[] hash = digest.digest((clientKey.trim() + GUID).getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(hash);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    public record Frame(boolean fin, int opcode, byte[] payload) {
        public Frame {
            payload = payload.clone();
        }

        public boolean control() {
            return opcode >= OP_CLOSE;
        }
    }

    public static byte[] encodeServer(Frame frame) {
        return encode(frame, null);
    }

    public static byte[] encodeClient(Frame frame, byte[] mask) {
        if (mask == null || mask.length != 4) {
            throw new IllegalArgumentException("a client frame needs a 4 byte mask");
        }
        return encode(frame, mask);
    }

    public static Frame close(int code, String reason) {
        byte[] text = reason == null ? new byte[0] : reason.getBytes(StandardCharsets.UTF_8);
        if (text.length > 123) {
            text = Arrays.copyOf(text, 123);
        }
        byte[] payload = new byte[2 + text.length];
        payload[0] = (byte) ((code >>> 8) & 0xFF);
        payload[1] = (byte) (code & 0xFF);
        System.arraycopy(text, 0, payload, 2, text.length);
        return new Frame(true, OP_CLOSE, payload);
    }

    public static int closeCode(Frame frame) {
        if (frame.payload().length < 2) {
            return 1005;
        }
        return ((frame.payload()[0] & 0xFF) << 8) | (frame.payload()[1] & 0xFF);
    }

    private static byte[] encode(Frame frame, byte[] mask) {
        byte[] payload = frame.payload();
        int length = payload.length;
        int extra = length < 126 ? 0 : length <= 65535 ? 2 : 8;
        int maskLen = mask == null ? 0 : 4;
        byte[] out = new byte[2 + extra + maskLen + length];
        out[0] = (byte) ((frame.fin() ? 0x80 : 0x00) | (frame.opcode() & 0x0F));
        int lenByte = length < 126 ? length : length <= 65535 ? 126 : 127;
        out[1] = (byte) ((mask == null ? 0 : 0x80) | lenByte);
        int cursor = 2;
        if (lenByte == 126) {
            out[cursor++] = (byte) ((length >>> 8) & 0xFF);
            out[cursor++] = (byte) (length & 0xFF);
        } else if (lenByte == 127) {
            for (int shift = 56; shift >= 0; shift -= 8) {
                out[cursor++] = (byte) ((length >>> shift) & 0xFF);
            }
        }
        if (mask != null) {
            System.arraycopy(mask, 0, out, cursor, 4);
            cursor += 4;
            for (int i = 0; i < length; i++) {
                out[cursor + i] = (byte) (payload[i] ^ mask[i & 3]);
            }
        } else {
            System.arraycopy(payload, 0, out, cursor, length);
        }
        return out;
    }

    /** Streaming decoder for masked client frames. */
    public static final class Decoder {
        private byte[] data = new byte[256];
        private int length;
        private byte[] fragment = new byte[0];
        private int fragmentOpcode = -1;

        public void append(byte[] chunk, int offset, int count) {
            if (count < 0 || offset < 0 || offset + count > chunk.length) {
                throw new IllegalArgumentException("chunk bounds are invalid");
            }
            ensure(length + count);
            System.arraycopy(chunk, offset, data, length, count);
            length += count;
        }

        public List<Frame> drain() {
            List<Frame> frames = new ArrayList<>();
            int cursor = 0;
            while (true) {
                Parsed parsed = parse(cursor);
                if (parsed == null) {
                    break;
                }
                cursor = parsed.next();
                absorb(frames, parsed.frame());
            }
            if (cursor > 0) {
                System.arraycopy(data, cursor, data, 0, length - cursor);
                length -= cursor;
            }
            if (length > MAX_INBOUND || fragment.length > MAX_INBOUND) {
                throw new WsProtocolException("message is too large");
            }
            return frames;
        }

        private void absorb(List<Frame> frames, Frame frame) {
            if (frame.control()) {
                if (!frame.fin() || frame.payload().length > 125) {
                    throw new WsProtocolException("control frames must be final and short");
                }
                frames.add(frame);
                return;
            }
            if (frame.opcode() == OP_CONTINUATION) {
                if (fragmentOpcode < 0) {
                    throw new WsProtocolException("continuation without a start");
                }
                fragment = concat(fragment, frame.payload());
                if (fragment.length > MAX_INBOUND) {
                    throw new WsProtocolException("message is too large");
                }
                if (frame.fin()) {
                    frames.add(new Frame(true, fragmentOpcode, fragment));
                    fragment = new byte[0];
                    fragmentOpcode = -1;
                }
                return;
            }
            if (frame.opcode() != OP_TEXT && frame.opcode() != OP_BINARY) {
                throw new WsProtocolException("unknown opcode " + frame.opcode());
            }
            if (fragmentOpcode >= 0) {
                throw new WsProtocolException("a data frame arrived before the previous one finished");
            }
            if (frame.fin()) {
                frames.add(frame);
                return;
            }
            fragmentOpcode = frame.opcode();
            fragment = frame.payload();
        }

        private Parsed parse(int cursor) {
            int available = length - cursor;
            if (available < 2) {
                return null;
            }
            int first = data[cursor] & 0xFF;
            int second = data[cursor + 1] & 0xFF;
            if ((first & 0x70) != 0) {
                throw new WsProtocolException("reserved bits must be zero");
            }
            boolean fin = (first & 0x80) != 0;
            int opcode = first & 0x0F;
            boolean masked = (second & 0x80) != 0;
            long payloadLength = second & 0x7F;
            int header = 2;
            if (payloadLength == 126) {
                if (available < 4) {
                    return null;
                }
                payloadLength = ((data[cursor + 2] & 0xFFL) << 8) | (data[cursor + 3] & 0xFFL);
                header = 4;
            } else if (payloadLength == 127) {
                if (available < 10) {
                    return null;
                }
                if ((data[cursor + 2] & 0x80) != 0) {
                    throw new WsProtocolException("payload length is too large");
                }
                payloadLength = 0;
                for (int i = 0; i < 8; i++) {
                    payloadLength = (payloadLength << 8) | (data[cursor + 2 + i] & 0xFFL);
                }
                header = 10;
            }
            if (!masked) {
                throw new WsProtocolException("client frames must be masked");
            }
            if (payloadLength > MAX_INBOUND) {
                throw new WsProtocolException("payload is too large");
            }
            int total = header + 4 + (int) payloadLength;
            if (available < total) {
                return null;
            }
            byte[] payload = new byte[(int) payloadLength];
            int maskAt = cursor + header;
            int payloadAt = maskAt + 4;
            for (int i = 0; i < payload.length; i++) {
                payload[i] = (byte) (data[payloadAt + i] ^ data[maskAt + (i & 3)]);
            }
            return new Parsed(new Frame(fin, opcode, payload), cursor + total);
        }

        private void ensure(int needed) {
            if (needed <= data.length) {
                return;
            }
            int grown = data.length;
            while (grown < needed) {
                grown *= 2;
            }
            data = Arrays.copyOf(data, grown);
        }

        private static byte[] concat(byte[] left, byte[] right) {
            byte[] joined = Arrays.copyOf(left, left.length + right.length);
            System.arraycopy(right, 0, joined, left.length, right.length);
            return joined;
        }

        private record Parsed(Frame frame, int next) {
        }
    }
}
