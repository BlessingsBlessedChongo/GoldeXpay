package app.goldexpay.ledger;

/** A request the ledger refuses. The kind decides the HTTP status. */
public class LedgerException extends RuntimeException {

    public enum Kind { INVALID, NOT_FOUND, CONFLICT }

    private final Kind kind;

    public LedgerException(Kind kind, String message) {
        super(message);
        this.kind = kind;
    }

    public Kind kind() {
        return kind;
    }

    public static LedgerException invalid(String message) {
        return new LedgerException(Kind.INVALID, message);
    }

    public static LedgerException notFound(String message) {
        return new LedgerException(Kind.NOT_FOUND, message);
    }

    public static LedgerException conflict(String message) {
        return new LedgerException(Kind.CONFLICT, message);
    }
}
