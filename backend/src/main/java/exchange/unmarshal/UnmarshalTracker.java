package exchange.unmarshal;

import java.util.Objects;

/**
 * Counters for the unmarshall stage. The business-logic thread is the only writer.
 * {@link #snapshot()} is a volatile publish, so an HTTP thread can read it without
 * entering the input ring.
 */
public final class UnmarshalTracker {
    private long decoded;
    private long rejected;
    private long malformed;
    private UnmarshalReject lastReject;
    private String lastRejectDetail;
    private long lastRejectIndex;
    private DecodedCommand command;
    private volatile UnmarshalStatus snapshot = UnmarshalStatus.empty();

    public void accepted(DecodedCommand command) {
        Objects.requireNonNull(command, "command");
        decoded++;
        this.command = command;
        publish();
    }

    public void rejected(UnmarshalException error) {
        Objects.requireNonNull(error, "error");
        rejected++;
        if (error.reason() == UnmarshalReject.LINE) {
            malformed++;
        }
        lastReject = error.reason();
        String detail = error.getMessage();
        lastRejectDetail = detail == null || detail.isBlank() ? error.reason().name() : detail;
        lastRejectIndex = error.index();
        publish();
    }

    public UnmarshalStatus snapshot() {
        return snapshot;
    }

    private void publish() {
        snapshot = new UnmarshalStatus(
                decoded,
                rejected,
                malformed,
                lastReject,
                lastRejectDetail,
                lastRejectIndex,
                command
        );
    }
}
