package app.goldexpay.ledger;

/** One requested posting: debit or credit this account by this many minor units. */
public record Line(String accountCode, Direction direction, long amount) {

    public static Line debit(String accountCode, long amount) {
        return new Line(accountCode, Direction.DEBIT, amount);
    }

    public static Line credit(String accountCode, long amount) {
        return new Line(accountCode, Direction.CREDIT, amount);
    }
}
