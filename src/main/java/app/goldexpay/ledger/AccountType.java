package app.goldexpay.ledger;

/**
 * The five kinds of account in double-entry bookkeeping.
 *
 * <p>Assets and expenses grow with a debit; the other three grow with a credit.
 * That "normal side" decides how an account's balance is worked out.
 */
public enum AccountType {
    ASSET(Direction.DEBIT),
    EXPENSE(Direction.DEBIT),
    LIABILITY(Direction.CREDIT),
    EQUITY(Direction.CREDIT),
    REVENUE(Direction.CREDIT);

    private final Direction normalSide;

    AccountType(Direction normalSide) {
        this.normalSide = normalSide;
    }

    public Direction normalSide() {
        return normalSide;
    }
}
