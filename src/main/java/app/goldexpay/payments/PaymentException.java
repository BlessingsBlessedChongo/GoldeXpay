package app.goldexpay.payments;

import app.goldexpay.ledger.LedgerException.Kind;

/** A payment request that is refused. The kind decides the HTTP status. */
public class PaymentException extends RuntimeException {

    private final Kind kind;

    public PaymentException(Kind kind, String message) {
        super(message);
        this.kind = kind;
    }

    public Kind kind() {
        return kind;
    }

    public static PaymentException invalid(String message) {
        return new PaymentException(Kind.INVALID, message);
    }

    public static PaymentException notFound(String message) {
        return new PaymentException(Kind.NOT_FOUND, message);
    }

    public static PaymentException conflict(String message) {
        return new PaymentException(Kind.CONFLICT, message);
    }
}
