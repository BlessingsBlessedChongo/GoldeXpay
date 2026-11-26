package app.goldexpay.payments;

import app.goldexpay.ledger.AccountType;
import app.goldexpay.ledger.LedgerService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * The three accounts every payment touches.
 *
 * <p>When a customer pays K100 with a 1% fee, the entry is:
 * <pre>
 *   debit   MOMO_FLOAT         K100   money now sitting with the network, owed to us
 *   credit  MERCHANT_PAYABLE    K99   what we in turn owe the merchant
 *   credit  FEE_REVENUE          K1   what we keep
 * </pre>
 */
@Component
public class SystemAccounts implements ApplicationRunner {

    public static final String MOMO_FLOAT = "MOMO_FLOAT";
    public static final String MERCHANT_PAYABLE = "MERCHANT_PAYABLE";
    public static final String FEE_REVENUE = "FEE_REVENUE";

    private final LedgerService ledger;
    private final String currency;

    public SystemAccounts(LedgerService ledger, @Value("${goldexpay.currency}") String currency) {
        this.ledger = ledger;
        this.currency = currency;
    }

    @Override
    public void run(ApplicationArguments args) {
        ensure();
    }

    public void ensure() {
        ledger.ensureAccount(MOMO_FLOAT, "Money held at the mobile money network", AccountType.ASSET, currency);
        ledger.ensureAccount(MERCHANT_PAYABLE, "Owed to the merchant", AccountType.LIABILITY, currency);
        ledger.ensureAccount(FEE_REVENUE, "Fees earned", AccountType.REVENUE, currency);
    }
}
