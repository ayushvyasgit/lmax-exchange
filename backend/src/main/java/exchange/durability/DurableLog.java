package exchange.durability;

import exchange.journal.JournalChain;
import exchange.journal.JournalRecord;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;

/**
 * Append-only file of sealed journal frames. The business-logic thread is the
 * only writer. A crash can tear the last line; that fragment is discarded on
 * open and the sealed prefix stays. A complete line that does not link is
 * left on disk and open fails, so a bad checksum is not silently dropped.
 * {@link #dropThrough} rewrites the file without the prefix a snapshot has
 * replaced. The command inside each frame is still the journal line.
 */
public final class DurableLog implements AutoCloseable {
    private final Path file;
    private final Object lock = new Object();
    private FileChannel channel;
    private volatile View view;
    private boolean closed;

    private DurableLog(Path file, FileChannel channel, View view) {
        this.file = file;
        this.channel = channel;
        this.view = view;
    }

    public static DurableLog open(Path file) {
        if (file == null) {
            throw new DurableException("journal file is required");
        }
        try {
            Path parent = file.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            byte[] raw = Files.exists(file) ? Files.readAllBytes(file) : new byte[0];
            Cut cut = cutTornTail(raw);
            if (cut.end == 0) {
                if (raw.length > 0 && !headerFragment(raw)) {
                    throw new DurableException("journal header is torn");
                }
                byte[] header = header(0, JournalChain.GENESIS, List.of());
                Files.write(file, header);
                force(file);
                FileChannel channel = appendChannel(file);
                return new DurableLog(file, channel, new View(List.of(), 0, JournalChain.GENESIS, header.length, raw.length));
            }
            View parsed = parse(raw, cut.end, cut.torn);
            if (cut.torn > 0) {
                try (FileChannel truncating = FileChannel.open(file, StandardOpenOption.WRITE)) {
                    truncating.truncate(cut.end);
                    truncating.force(true);
                }
            }
            return new DurableLog(file, appendChannel(file), parsed);
        } catch (DurableException ex) {
            throw ex;
        } catch (IOException ex) {
            throw new DurableException("could not open " + file.getFileName(), ex);
        }
    }

    public void append(JournalRecord record) {
        if (record == null) {
            throw new DurableException("record is required");
        }
        if (record.open()) {
            throw new DurableException("an open record is not durable");
        }
        if (JournalChain.link(record.previousChain(), record.line()) != record.chain()) {
            throw new DurableException("checksum does not match the line");
        }
        String frame = DurableFrame.encode(record);
        byte[] bytes = (frame + "\n").getBytes(StandardCharsets.UTF_8);
        synchronized (lock) {
            ensureOpen();
            View current = view;
            long expected = current.sealed() + 1;
            if (record.index() != expected) {
                throw new DurableException("expected index " + expected + " and received " + record.index());
            }
            if (record.previousChain() != current.chain) {
                throw new DurableException(
                        "previous link " + JournalChain.hex(record.previousChain())
                                + " does not follow " + JournalChain.hex(current.chain)
                );
            }
            try {
                writeFully(bytes);
                channel.force(true);
            } catch (IOException ex) {
                throw new DurableException("could not append journal index " + record.index(), ex);
            }
            List<JournalRecord> next = new ArrayList<>(current.records.size() + 1);
            next.addAll(current.records);
            next.add(record);
            view = new View(List.copyOf(next), current.dropped, record.chain(), current.bytes + bytes.length, current.torn);
        }
    }

    /**
     * Drops every retained line at or before {@code index} and remembers the
     * chain those lines ended on. A later append continues at {@code index + 1}.
     * The index has to be a line still in the file. Dropping the tip leaves
     * the prefix header and no frames.
     */
    public void dropThrough(long index) {
        synchronized (lock) {
            ensureOpen();
            View current = view;
            if (index < 0 || index > current.sealed()) {
                throw new DurableException("index " + index + " is outside the log");
            }
            if (current.records.isEmpty() || index < current.records.get(0).index()) {
                if (index != current.dropped) {
                    throw new DurableException("index " + index + " is outside the log");
                }
                return;
            }
            List<JournalRecord> kept = new ArrayList<>();
            int prefixChain = current.chain;
            boolean found = false;
            for (JournalRecord record : current.records) {
                if (record.index() == index) {
                    prefixChain = record.chain();
                    found = true;
                } else if (record.index() > index) {
                    kept.add(record);
                }
            }
            if (!found) {
                throw new DurableException("index " + index + " is outside the log");
            }
            int tip = kept.isEmpty() ? prefixChain : kept.get(kept.size() - 1).chain();
            byte[] body = header(index, prefixChain, kept);
            rewrite(body);
            view = new View(List.copyOf(kept), index, tip, body.length, current.torn);
        }
    }

    public List<JournalRecord> records() {
        return view.records;
    }

    /** Lines that fell out of the file. Zero when the file still starts at the first command. */
    public long dropped() {
        return view.dropped;
    }

    /** The newest sealed index, or {@link #dropped()} when the file holds no lines. */
    public long sealed() {
        return view.sealed();
    }

    /** The chain the next line must follow. The genesis value when the log is empty and nothing has been dropped. */
    public int chain() {
        return view.chain;
    }

    public long bytes() {
        return view.bytes;
    }

    /** Bytes discarded from a torn tail the last time this file was opened. */
    public long tornBytes() {
        return view.torn;
    }

    public Path file() {
        return file;
    }

    @Override
    public void close() {
        synchronized (lock) {
            if (closed) {
                return;
            }
            closed = true;
            if (channel != null) {
                try {
                    channel.close();
                } catch (IOException ex) {
                    throw new DurableException("could not close the journal", ex);
                } finally {
                    channel = null;
                }
            }
        }
    }

    private void rewrite(byte[] body) {
        Path tmp = file.resolveSibling(file.getFileName().toString() + ".tmp");
        try {
            Files.write(tmp, body);
            force(tmp);
            channel.close();
            channel = null;
            try {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            }
            channel = appendChannel(file);
        } catch (IOException ex) {
            try {
                if (channel == null || !channel.isOpen()) {
                    channel = appendChannel(file);
                }
            } catch (IOException reopen) {
                throw new DurableException("could not rewrite the journal", ex);
            }
            throw new DurableException("could not rewrite the journal", ex);
        }
    }

    private void writeFully(byte[] bytes) throws IOException {
        ByteBuffer buffer = ByteBuffer.wrap(bytes);
        while (buffer.hasRemaining()) {
            channel.write(buffer);
        }
    }

    private void ensureOpen() {
        if (closed || channel == null || !channel.isOpen()) {
            throw new DurableException("journal file is closed");
        }
    }

    private static View parse(byte[] raw, int end, long torn) {
        String text = new String(raw, 0, end, StandardCharsets.UTF_8);
        String[] lines = text.split("\n", -1);
        if (lines.length < 2 || !lines[lines.length - 1].isEmpty()) {
            throw new DurableException("journal line is not terminated");
        }
        if (!lines[0].equals("DURABLE 1")) {
            throw new DurableException("unknown journal header");
        }
        int cursor = 1;
        long dropped = 0;
        int chain = JournalChain.GENESIS;
        if (lines[cursor].startsWith("PREFIX ")) {
            Prefix prefix = prefix(lines[cursor]);
            dropped = prefix.dropped;
            chain = prefix.chain;
            cursor++;
        }
        List<JournalRecord> records = new ArrayList<>();
        long expect = dropped + 1;
        while (cursor < lines.length - 1) {
            String line = lines[cursor++];
            if (line.isEmpty()) {
                throw new DurableException("journal line is blank");
            }
            JournalRecord record = DurableFrame.decode(line);
            if (record.index() != expect) {
                throw new DurableException("expected index " + expect + " and read " + record.index());
            }
            if (record.previousChain() != chain) {
                throw new DurableException(
                        "previous link " + JournalChain.hex(record.previousChain())
                                + " does not follow " + JournalChain.hex(chain)
                );
            }
            chain = record.chain();
            records.add(record);
            expect++;
        }
        return new View(List.copyOf(records), dropped, chain, end, torn);
    }

    private static Prefix prefix(String line) {
        String[] parts = line.split(" ");
        if (parts.length != 3 || !parts[0].equals("PREFIX")) {
            throw new DurableException("prefix header is not canonical");
        }
        long dropped;
        try {
            if (parts[1].length() > 1 && parts[1].charAt(0) == '0') {
                throw new DurableException("prefix header is not canonical");
            }
            dropped = Long.parseLong(parts[1]);
        } catch (NumberFormatException ex) {
            throw new DurableException("prefix header is not canonical");
        }
        if (dropped <= 0) {
            throw new DurableException("prefix header is not canonical");
        }
        if (parts[2].length() != 8) {
            throw new DurableException("prefix header is not canonical");
        }
        for (int i = 0; i < parts[2].length(); i++) {
            char c = parts[2].charAt(i);
            boolean hex = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f');
            if (!hex) {
                throw new DurableException("prefix header is not canonical");
            }
        }
        return new Prefix(dropped, (int) Long.parseLong(parts[2], 16));
    }

    private static byte[] header(long dropped, int prefixChain, List<JournalRecord> records) {
        StringBuilder body = new StringBuilder();
        body.append("DURABLE 1\n");
        if (dropped > 0) {
            body.append("PREFIX ").append(dropped).append(' ').append(JournalChain.hex(prefixChain)).append('\n');
        }
        for (JournalRecord record : records) {
            body.append(DurableFrame.encode(record)).append('\n');
        }
        return body.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static boolean headerFragment(byte[] raw) {
        String fragment = new String(raw, StandardCharsets.UTF_8);
        return "DURABLE 1".startsWith(fragment);
    }

    private static Cut cutTornTail(byte[] raw) {
        if (raw.length == 0 || raw[raw.length - 1] == '\n') {
            return new Cut(raw.length, 0);
        }
        int mark = raw.length - 1;
        while (mark >= 0 && raw[mark] != '\n') {
            mark--;
        }
        return new Cut(mark + 1, raw.length - mark - 1);
    }

    private static FileChannel appendChannel(Path file) throws IOException {
        FileChannel channel = FileChannel.open(file, StandardOpenOption.READ, StandardOpenOption.WRITE);
        channel.position(channel.size());
        return channel;
    }

    private static void force(Path file) throws IOException {
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.WRITE)) {
            channel.force(true);
        }
    }

    private record Prefix(long dropped, int chain) {
    }

    private record Cut(int end, long torn) {
    }

    private record View(List<JournalRecord> records, long dropped, int chain, long bytes, long torn) {
        private View {
            records = List.copyOf(records);
            if (dropped < 0 || bytes < 0 || torn < 0) {
                throw new DurableException("journal counts must be non-negative");
            }
        }

        private long sealed() {
            return records.isEmpty() ? dropped : records.get(records.size() - 1).index();
        }
    }
}
