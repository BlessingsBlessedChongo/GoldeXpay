package app.goldexpay.payments;

import app.goldexpay.ledger.LedgerService;
import app.goldexpay.ledger.TrialBalance;
import app.goldexpay.provider.MobileMoneyProvider;
import app.goldexpay.provider.MobileMoneyProvider.ProviderCollection;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Compares three things that must agree: what the network says was paid, what
 * our payments say, and what the ledger holds. It only reports; it never
 * changes anything.
 */
@Service
public class ReconciliationService {

    private final MobileMoneyProvider provider;
    private final PaymentRepository payments;
    private final LedgerService ledger;

    public ReconciliationService(MobileMoneyProvider provider, PaymentRepository payments, LedgerService ledger) {
        this.provider = provider;
        this.payments = payments;
        this.ledger = ledger;
    }

    public Report run() {
        List<Issue> issues = new ArrayList<>();
        List<ProviderCollection> atNetwork = provider.all();
        Set<String> paidAtNetwork = new HashSet<>();
        long networkTotal = 0;

        for (ProviderCollection collection : atNetwork) {
            if (!ProviderCollection.SUCCESSFUL.equals(collection.status())) {
                continue;
            }
            paidAtNetwork.add(collection.externalId());
            networkTotal += collection.amount();
            Optional<Payment> ours = find(collection.externalId());
            if (ours.isEmpty()) {
                issues.add(new Issue("UNKNOWN_AT_OUR_END", collection.externalId(), collection.amount(),
                        "The network took a payment we have no record of."));
            } else if (ours.get().getStatus() != PaymentStatus.SUCCEEDED) {
                issues.add(new Issue("PAID_BUT_NOT_RECORDED", collection.externalId(), collection.amount(),
                        "The customer paid, but our payment is still " + ours.get().getStatus() + "."));
            }
        }

        for (Payment payment : payments.findAll()) {
            if (payment.getStatus() == PaymentStatus.SUCCEEDED && !paidAtNetwork.contains(payment.getId().toString())) {
                issues.add(new Issue("RECORDED_BUT_NOT_PAID", payment.getId().toString(), payment.getAmount(),
                        "We recorded this as paid, but the network does not show it as paid."));
            }
        }

        long floatBalance = ledger.balance(SystemAccounts.MOMO_FLOAT).balance();
        if (floatBalance != networkTotal) {
            issues.add(new Issue("FLOAT_MISMATCH", SystemAccounts.MOMO_FLOAT, floatBalance - networkTotal,
                    "The ledger holds " + PaymentService.kwacha(floatBalance) + " at the network, but the network collected "
                            + PaymentService.kwacha(networkTotal) + "."));
        }

        TrialBalance books = ledger.trialBalance();
        if (!books.balanced()) {
            issues.add(new Issue("BOOKS_DO_NOT_BALANCE", "LEDGER", books.debits() - books.credits(),
                    "Total debits and total credits differ. This should be impossible."));
        }

        return new Report(Instant.now(), atNetwork.size(), networkTotal, floatBalance, books, issues.isEmpty(), issues);
    }

    private Optional<Payment> find(String externalId) {
        try {
            return payments.findById(UUID.fromString(externalId));
        } catch (IllegalArgumentException notOurs) {
            return Optional.empty();
        }
    }

    public record Issue(String kind, String subject, long amount, String detail) {
    }

    public record Report(Instant checkedAt, int collectionsAtNetwork, long networkTotal, long floatBalance,
                         TrialBalance books, boolean clean, List<Issue> issues) {
    }
}
