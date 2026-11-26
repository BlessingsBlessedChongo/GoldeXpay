package app.goldexpay.ledger;

/**
 * What an account holds.
 *
 * @param debits  everything ever debited, in minor units
 * @param credits everything ever credited, in minor units
 * @param balance the amount on the account's normal side: debits minus credits for
 *                assets and expenses, credits minus debits for the rest
 */
public record Balance(String accountCode, String currency, long debits, long credits, long balance) {
}
