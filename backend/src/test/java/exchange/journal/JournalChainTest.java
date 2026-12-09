package exchange.journal;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.zip.CRC32;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class JournalChainTest {
    @Test
    void theLinkIsCrc32OfThePreviousLinkThenTheLine() {
        String line = "ENTER 7:BTC-USD BUY LIMIT GTC 100 1 - -";
        CRC32 crc = new CRC32();
        crc.update(new byte[] {0, 0, 0, 0});
        crc.update(line.getBytes(StandardCharsets.UTF_8));
        assertEquals((int) crc.getValue(), JournalChain.link(JournalChain.GENESIS, line));
        assertEquals(String.format("%08x", crc.getValue()), JournalChain.hex(JournalChain.link(0, line)));
    }

    @Test
    void aLaterLinkMixesInTheEarlierOne() {
        int first = JournalChain.link(JournalChain.GENESIS, "CANCEL 1");
        CRC32 crc = new CRC32();
        crc.update(new byte[] {
                (byte) (first >>> 24),
                (byte) (first >>> 16),
                (byte) (first >>> 8),
                (byte) first
        });
        crc.update("CANCEL 2".getBytes(StandardCharsets.UTF_8));
        assertEquals((int) crc.getValue(), JournalChain.link(first, "CANCEL 2"));
    }

    @Test
    void orderAndPreviousLinkBothChangeTheChain() {
        int left = JournalChain.link(JournalChain.link(0, "A"), "B");
        int right = JournalChain.link(JournalChain.link(0, "B"), "A");
        assertNotEquals(left, right);
        assertNotEquals(JournalChain.link(1, "A"), JournalChain.link(2, "A"));
    }

    @Test
    void hexRendersTheHighBit() {
        assertEquals("00000000", JournalChain.hex(0));
        assertEquals("ffffffff", JournalChain.hex(-1));
        assertEquals("80000000", JournalChain.hex(Integer.MIN_VALUE));
    }
}
