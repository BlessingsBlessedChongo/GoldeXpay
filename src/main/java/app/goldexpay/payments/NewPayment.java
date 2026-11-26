package app.goldexpay.payments;

/**
 * A request to collect money.
 *
 * @param reference   the calling app's own name for this payment, such as an invoice number
 * @param payer       the customer's mobile money number
 * @param amount      in minor units: 150000 is K1,500.00
 * @param description shown to support staff, such as "November rent, Room 4"
 */
public record NewPayment(String reference, String payer, long amount, String description) {
}
