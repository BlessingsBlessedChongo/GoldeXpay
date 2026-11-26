package app.goldexpay.ledger;

/**
 * The whole ledger added up. In healthy books total debits equal total credits,
 * always, to the last ngwee.
 */
public record TrialBalance(long debits, long credits, boolean balanced) {

    public TrialBalance(long debits, long credits) {
        this(debits, credits, debits == credits);
    }
}
