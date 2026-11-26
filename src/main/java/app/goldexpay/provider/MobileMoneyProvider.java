package app.goldexpay.provider;

import java.util.List;
import java.util.Optional;

/**
 * Everything GoldeXpay needs from a mobile money network.
 *
 * <p>The rest of the service talks only to this interface. Today the one
 * implementation speaks to the built-in simulator; connecting a real network
 * means writing one more class, not changing the payment logic.
 */
public interface MobileMoneyProvider {

    /**
     * Asks the network to prompt the customer for their PIN.
     *
     * @throws ProviderRefusedException     the network answered and said no
     * @throws ProviderUnreachableException no answer came back, so it is unknown
     *                                      whether the request arrived
     */
    Accepted requestCollection(CollectionRequest request);

    /** What the network knows about one collection, looked up by our own payment id. */
    Optional<ProviderCollection> find(String externalId);

    /** Every collection the network has on record, for reconciliation. */
    List<ProviderCollection> all();

    record CollectionRequest(String externalId, String payer, long amount, String currency, String callbackUrl) {
    }

    record Accepted(String providerRef) {
    }

    record ProviderCollection(String externalId, String providerRef, String payer, long amount, String status,
                              String reason) {

        public static final String PENDING = "PENDING";
        public static final String SUCCESSFUL = "SUCCESSFUL";
        public static final String FAILED = "FAILED";
    }

    class ProviderRefusedException extends RuntimeException {
        public ProviderRefusedException(String message) {
            super(message);
        }
    }

    class ProviderUnreachableException extends RuntimeException {
        public ProviderUnreachableException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
