package exchange.durability;

import exchange.snapshot.ExchangeSnapshot;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * The snapshot files beside a durable journal. The business-logic thread is
 * the only writer. A torn file is counted and skipped, so one incomplete
 * write does not hide the images that finished.
 */
public final class SnapshotArchive {
    private final Path directory;
    private final List<ExchangeSnapshot> snapshots;
    private int torn;

    private SnapshotArchive(Path directory, List<ExchangeSnapshot> snapshots, int torn) {
        this.directory = directory;
        this.snapshots = snapshots;
        this.torn = torn;
    }

    public static SnapshotArchive open(Path directory) {
        if (directory == null) {
            throw new DurableException("snapshot directory is required");
        }
        try {
            Files.createDirectories(directory);
            List<ExchangeSnapshot> loaded = new ArrayList<>();
            int torn = 0;
            try (DirectoryStream<Path> stream = Files.newDirectoryStream(directory)) {
                for (Path file : stream) {
                    String name = file.getFileName().toString();
                    if (!name.endsWith(".snap") || !Files.isRegularFile(file)) {
                        continue;
                    }
                    try {
                        loaded.add(SnapshotFile.read(file));
                    } catch (DurableException ex) {
                        if ("snapshot id does not match the file".equals(ex.getMessage())) {
                            throw ex;
                        }
                        torn++;
                    }
                }
            }
            loaded.sort(Comparator.comparingLong(ExchangeSnapshot::id));
            long previous = 0;
            for (ExchangeSnapshot shot : loaded) {
                if (shot.id() == previous) {
                    throw new DurableException("snapshot " + shot.id() + " is stored twice");
                }
                previous = shot.id();
            }
            return new SnapshotArchive(directory, loaded, torn);
        } catch (DurableException ex) {
            throw ex;
        } catch (IOException ex) {
            throw new DurableException("could not open the snapshot directory", ex);
        }
    }

    public void save(ExchangeSnapshot shot) {
        if (shot == null) {
            throw new DurableException("snapshot is required");
        }
        for (ExchangeSnapshot existing : snapshots) {
            if (existing.id() == shot.id()) {
                throw new DurableException("snapshot " + shot.id() + " is already stored");
            }
        }
        Path target = directory.resolve(SnapshotFile.name(shot.id()));
        Path tmp = directory.resolve(SnapshotFile.name(shot.id()) + ".tmp");
        try {
            SnapshotFile.write(tmp, shot);
            try (FileChannel channel = FileChannel.open(tmp, StandardOpenOption.WRITE)) {
                channel.force(true);
            }
            try {
                Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (java.nio.file.AtomicMoveNotSupportedException ex) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException ex) {
            throw new DurableException("could not store snapshot " + shot.id(), ex);
        }
        snapshots.add(shot);
        snapshots.sort(Comparator.comparingLong(ExchangeSnapshot::id));
    }

    /** Oldest id first. Torn files are not included. */
    public List<ExchangeSnapshot> snapshots() {
        return List.copyOf(snapshots);
    }

    public int torn() {
        return torn;
    }

    public Path directory() {
        return directory;
    }
}
