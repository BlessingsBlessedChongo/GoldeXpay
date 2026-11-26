package app.goldexpay.provider;

/**
 * The network's verdict on one collection, as it arrives in a confirmation.
 *
 * @param eventId    the network's own id for this message; a repeat carries the same id
 * @param externalId our payment id
 * @param status     SUCCESSFUL or FAILED
 * @param amount     in minor units
 */
public record ProviderResult(String eventId, String externalId, String providerRef, String status, String reason,
                             long amount) {
}
