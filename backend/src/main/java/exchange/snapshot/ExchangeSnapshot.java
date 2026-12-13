package exchange.snapshot;

import exchange.journal.JournalChain;

import java.util.Objects;

/**
 * A book image anchored at a sealed journal index.
 * Index 0 is the origin: the chain is the genesis value and the book is empty.
 * A later index is the appended count at the moment the image was taken.
 */
public record ExchangeSnapshot(long id, long journalIndex, int journalChain, BookImage image) {
    public ExchangeSnapshot {
        if (id <= 0) {
            throw new IllegalArgumentException("snapshot id must be positive");
        }
        if (journalIndex < 0) {
            throw new IllegalArgumentException("journal index must not be negative");
        }
        image = Objects.requireNonNull(image, "image");
        if (journalIndex == 0 && journalChain != JournalChain.GENESIS) {
            throw new IllegalArgumentException("an empty journal has no chain");
        }
        if (journalIndex == 0 && !image.isEmpty()) {
            throw new IllegalArgumentException("an empty journal has an empty book");
        }
    }
}
