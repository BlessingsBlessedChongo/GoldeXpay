package app.goldexpay.payments;

/**
 * Where a payment is in its life.
 *
 * <pre>
 *   CREATED ──► PENDING ──► SUCCEEDED
 *      │           │  └───► FAILED
 *      │           └──────► EXPIRED ──► SUCCEEDED (a late confirmation: the money did move)
 *      └──────────────────► FAILED   (the network refused, or was never reached)
 * </pre>
 *
 * SUCCEEDED and FAILED are final. EXPIRED is not quite: if the network later
 * proves the customer paid, the payment is recorded as SUCCEEDED, because the
 * books must follow the money.
 */
public enum PaymentStatus {
    /** Saved by us; not yet known to have reached the network. */
    CREATED,
    /** With the network, waiting for the customer to approve. */
    PENDING,
    /** The customer paid, and the ledger says so. */
    SUCCEEDED,
    /** The customer did not pay. */
    FAILED,
    /** No answer came in time. */
    EXPIRED;

    public boolean isOpen() {
        return this == CREATED || this == PENDING;
    }
}
