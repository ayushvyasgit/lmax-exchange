package exchange.durability;

import exchange.journal.JournalChain;
import exchange.snapshot.BookImage;
import exchange.snapshot.ExchangeSnapshot;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * One snapshot file: the journal index and chain, then the book image.
 * The file name is the snapshot id. A file that does not end at {@code END}
 * is torn and is not an image.
 */
public final class SnapshotFile {
    private SnapshotFile() {
    }

    public static String name(long id) {
        if (id <= 0) {
            throw new DurableException("snapshot id must be positive");
        }
        return String.format("%016d.snap", id);
    }

    public static void write(Path file, ExchangeSnapshot shot) {
        if (file == null || shot == null) {
            throw new DurableException("snapshot file is required");
        }
        try {
            Files.writeString(file, encode(shot), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new DurableException("could not write " + file.getFileName(), ex);
        }
    }

    public static ExchangeSnapshot read(Path file) {
        if (file == null) {
            throw new DurableException("snapshot file is required");
        }
        String text;
        try {
            text = Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new DurableException("could not read " + file.getFileName(), ex);
        }
        ExchangeSnapshot shot = decode(text);
        String expected = name(shot.id());
        if (!expected.equals(file.getFileName().toString())) {
            throw new DurableException("snapshot id does not match the file");
        }
        return shot;
    }

    public static String encode(ExchangeSnapshot shot) {
        StringBuilder text = new StringBuilder();
        text.append("SNAP 1\n");
        text.append("ID ").append(shot.id()).append('\n');
        text.append("INDEX ").append(shot.journalIndex()).append('\n');
        text.append("CHAIN ").append(JournalChain.hex(shot.journalChain())).append('\n');
        text.append(ImageCodec.encode(shot.image()));
        return text.toString();
    }

    public static ExchangeSnapshot decode(String text) {
        if (text == null || !text.endsWith("END\n")) {
            throw new DurableException("snapshot is torn");
        }
        int mark = 0;
        long id = 0;
        long index = -1;
        int chain = 0;
        for (int header = 0; header < 4; header++) {
            int next = text.indexOf('\n', mark);
            if (next < 0) {
                throw new DurableException("snapshot is torn");
            }
            String line = text.substring(mark, next);
            switch (header) {
                case 0 -> {
                    if (!line.equals("SNAP 1")) {
                        throw new DurableException("unknown snapshot header");
                    }
                }
                case 1 -> id = headerLong(line, "ID");
                case 2 -> index = headerLong(line, "INDEX");
                case 3 -> chain = headerChain(line);
                default -> throw new DurableException("unknown snapshot header");
            }
            mark = next + 1;
        }
        if (id <= 0) {
            throw new DurableException("snapshot id must be positive");
        }
        if (index < 0) {
            throw new DurableException("journal index must not be negative");
        }
        BookImage book = ImageCodec.decode(text.substring(mark));
        try {
            return new ExchangeSnapshot(id, index, chain, book);
        } catch (RuntimeException ex) {
            throw new DurableException("snapshot is not an image");
        }
    }

    private static long headerLong(String line, String label) {
        String prefix = label + " ";
        if (!line.startsWith(prefix)) {
            throw new DurableException("expected " + label);
        }
        String token = line.substring(prefix.length());
        if (token.isEmpty() || (token.length() > 1 && token.charAt(0) == '0') || token.charAt(0) == '+') {
            throw new DurableException(label + " is not canonical");
        }
        try {
            return Long.parseLong(token);
        } catch (NumberFormatException ex) {
            throw new DurableException(label + " is not canonical");
        }
    }

    private static int headerChain(String line) {
        if (!line.startsWith("CHAIN ")) {
            throw new DurableException("expected CHAIN");
        }
        String token = line.substring("CHAIN ".length());
        if (token.length() != 8) {
            throw new DurableException("chain must be eight hex digits");
        }
        for (int i = 0; i < token.length(); i++) {
            char c = token.charAt(i);
            boolean hex = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f');
            if (!hex) {
                throw new DurableException("chain must be eight hex digits");
            }
        }
        return (int) Long.parseLong(token, 16);
    }
}
