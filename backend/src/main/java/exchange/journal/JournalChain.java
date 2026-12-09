package exchange.journal;

import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.zip.CRC32;

/**
 * Links each journal line to the line before it. The link is the IEEE CRC-32 of the previous
 * link, written as four big-endian bytes, followed by the UTF-8 bytes of the line. A reader
 * can check a retained window without seeing the records that fell out of it, because each
 * record stores the link it was built from.
 */
public final class JournalChain {
    public static final int GENESIS = 0;

    private JournalChain() {
    }

    public static int link(int previous, String line) {
        Objects.requireNonNull(line, "line");
        CRC32 crc = new CRC32();
        crc.update((previous >>> 24) & 0xff);
        crc.update((previous >>> 16) & 0xff);
        crc.update((previous >>> 8) & 0xff);
        crc.update(previous & 0xff);
        crc.update(line.getBytes(StandardCharsets.UTF_8));
        return (int) crc.getValue();
    }

    public static String hex(int chain) {
        return String.format("%08x", chain & 0xffffffffL);
    }
}
