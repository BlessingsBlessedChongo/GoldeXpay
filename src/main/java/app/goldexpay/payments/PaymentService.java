package app.goldexpay.payments;

import app.goldexpay.ledger.LedgerService;
import app.goldexpay.ledger.Line;
import app.goldexpay.provider.MobileMoneyProvider;
import app.goldexpay.provider.MobileMoneyProvider.Accepted;
import app.goldexpay.provider.MobileMoneyProvider.CollectionRequest;
import app.goldexpay.provider.MobileMoneyProvider.ProviderCollection;
import app.goldexpay.provider.MobileMoneyProvider.ProviderRefusedException;
import app.goldexpay.provider.MobileMoneyProvider.ProviderUnreachableException;
import app.goldexpay.provider.ProviderResult;
import app.goldexpay.provider.SelfUrl;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Takes a payment from request to a final answer.
 *
 * <p>The hard part of payments is that the network is another computer, and it
 * can be slow, repeat itself, stay silent, or answer after we gave up. Each of
 * those is handled here, and each has a test in PaymentFlowTests:
 * <ul>
 *   <li>the app sends the same request twice: one payment, the customer is asked once;</li>
 *   <li>the network confirms twice: the ledger is written once;</li>
 *   <li>the confirmation never arrives: we ask the network ourselves;</li>
 *   <li>the network is unreachable: the payment is not marked failed until we know;</li>
 *   <li>the customer pays after the payment expired: the money is still recorded.</li>
 * </ul>
 */
@Service
public class PaymentService {

    /** What became of a confirmation from the network. */
    public enum Applied {
        /** It changed the payment. */
        APPLIED,
        /** The very same message had arrived before. Nothing was done. */
        DUPLICATE,
        /** The payment already had this final answer. Nothing was done. */
        ALREADY_FINAL,
        /** It contradicts what is on record. Nothing was changed; a person must look. */
        NEEDS_REVIEW,
        /** It names a payment we do not have. */
        UNKNOWN_PAYMENT
    }

    private static final String PAYER_PATTERN = "^(?:\\+?260|0)([79]\\d{8})$";

    private final PaymentRepository payments;
    private final PaymentEventRepository events;
    private final ProviderEventRepository providerEvents;
    private final LedgerService ledger;
    private final MobileMoneyProvider provider;
    private final SelfUrl selfUrl;
    private final TransactionTemplate transaction;
    private final String currency;
    private final long feeBasisPoints;
    private final Duration expireAfter;
    private final Duration checkAfter;

    @PersistenceContext
    private EntityManager entityManager;

    public PaymentService(PaymentRepository payments, PaymentEventRepository events,
                          ProviderEventRepository providerEvents, LedgerService ledger, MobileMoneyProvider provider,
                          SelfUrl selfUrl, PlatformTransactionManager transactionManager,
                          @Value("${goldexpay.currency}") String currency,
                          @Value("${goldexpay.fee-basis-points}") long feeBasisPoints,
                          @Value("${goldexpay.payments.expire-after}") Duration expireAfter,
                          @Value("${goldexpay.payments.check-after}") Duration checkAfter) {
        this.payments = payments;
        this.events = events;
        this.providerEvents = providerEvents;
        this.ledger = ledger;
        this.provider = provider;
        this.selfUrl = selfUrl;
        this.transaction = new TransactionTemplate(transactionManager);
        this.currency = currency;
        this.feeBasisPoints = feeBasisPoints;
        this.expireAfter = expireAfter;
        this.checkAfter = checkAfter;
    }

    // ---------------------------------------------------------------- creating

    /**
     * Starts a payment, or returns the one already started with this key.
     *
     * <p>The key is what makes a retry safe. An app whose request timed out cannot
     * know whether it arrived, so it sends it again with the same key; it gets the
     * same payment back and the customer is prompted only once.
     */
    public PaymentView create(String idempotencyKey, NewPayment request) {
        if (idempotencyKey == null || idempotencyKey.isBlank() || idempotencyKey.length() > 120) {
            throw PaymentException.invalid("Send an Idempotency-Key header of up to 120 characters.");
        }
        if (request == null || request.reference() == null || request.reference().isBlank()) {
            throw PaymentException.invalid("Give the payment a reference.");
        }
        if (request.amount() <= 0) {
            throw PaymentException.invalid("The amount must be more than zero, in ngwee: 150000 is K1,500.00.");
        }
        String payer = normalisePayer(request.payer());
        String description = request.description() == null || request.description().isBlank()
                ? "Payment " + request.reference().trim() : request.description().trim();
        String fingerprint = request.reference().trim() + "|" + payer + "|" + request.amount();
        String key = idempotencyKey.trim();

        Started started;
        try {
            started = transaction.execute(status -> findOrStart(key, fingerprint, request.reference().trim(), payer,
                    request.amount(), description));
        } catch (DataIntegrityViolationException | ConstraintViolationException raced) {
            // Two requests with the same key arrived together and the database let one in.
            started = transaction.execute(status -> findOrStart(key, fingerprint, null, null, 0, null));
        }
        if (started.isNew()) {
            send(started.id());
        }
        return get(started.id());
    }

    private record Started(UUID id, boolean isNew) {
    }

    private Started findOrStart(String key, String fingerprint, String reference, String payer, long amount,
                                String description) {
        Optional<Payment> existing = payments.findByIdempotencyKey(key);
        if (existing.isPresent()) {
            if (!existing.get().getFingerprint().equals(fingerprint)) {
                throw PaymentException.conflict("This Idempotency-Key was already used for a different payment.");
            }
            return new Started(existing.get().getId(), false);
        }
        Payment payment = new Payment(key, fingerprint, reference, payer, amount, currency, description, expireAfter);
        entityManager.persist(payment);
        entityManager.flush();
        note(payment, "CREATED", "Payment of " + kwacha(amount) + " requested from " + payer + ".");
        return new Started(payment.getId(), true);
    }

    /**
     * Hands the payment to the network. Done outside any database transaction,
     * so a slow network never holds a database lock.
     */
    private void send(UUID id) {
        Payment payment = payments.findById(id).orElseThrow();
        CollectionRequest request = new CollectionRequest(id.toString(), payment.getPayer(), payment.getAmount(),
                payment.getCurrency(), selfUrl.webhook());
        try {
            Accepted accepted = provider.requestCollection(request);
            transaction.executeWithoutResult(status -> {
                Payment locked = payments.lockById(id).orElseThrow();
                locked.rememberProviderRef(accepted.providerRef());
                // A very fast confirmation may already have finished the payment; then there is nothing to do.
                if (locked.getStatus() == PaymentStatus.CREATED) {
                    locked.moveTo(PaymentStatus.PENDING, null);
                    note(locked, "SENT", "Sent to the network (" + accepted.providerRef() + "). Waiting for the customer to approve.");
                }
            });
        } catch (ProviderRefusedException refused) {
            // The network answered "no", so we know the customer was never asked.
            transaction.executeWithoutResult(status -> {
                Payment locked = payments.lockById(id).orElseThrow();
                if (locked.getStatus() == PaymentStatus.CREATED) {
                    locked.moveTo(PaymentStatus.FAILED, "The mobile money network refused the request.");
                    note(locked, "FAILED", refused.getMessage() + " The customer was not asked to pay.");
                }
            });
        } catch (ProviderUnreachableException unknown) {
            // No answer: the request may or may not have arrived. Leave the payment open
            // and let the background check find out, rather than guess.
            transaction.executeWithoutResult(status -> {
                Payment locked = payments.lockById(id).orElseThrow();
                note(locked, "UNSURE", "The network did not answer. It will be asked again shortly.");
            });
        }
    }

    // ------------------------------------------------------------ confirmations

    /**
     * Applies the network's verdict. Safe to call any number of times, from the
     * webhook and from the background check at once, in any order.
     */
    public Applied apply(ProviderResult result) {
        UUID id;
        try {
            id = UUID.fromString(result.externalId());
        } catch (RuntimeException notOurs) {
            return Applied.UNKNOWN_PAYMENT;
        }
        boolean paid = ProviderCollection.SUCCESSFUL.equals(result.status());
        if (!paid && !ProviderCollection.FAILED.equals(result.status())) {
            throw PaymentException.invalid("A confirmation must say SUCCESSFUL or FAILED.");
        }
        if (result.eventId() == null || result.eventId().isBlank()) {
            throw PaymentException.invalid("A confirmation must carry an event id.");
        }

        return transaction.execute(status -> {
            // Holding the row means confirmations for one payment are handled one at a time.
            Payment payment = payments.lockById(id).orElse(null);
            if (payment == null) {
                return Applied.UNKNOWN_PAYMENT;
            }
            // First defence against repeats: have we seen this exact message?
            if (providerEvents.existsByEventId(result.eventId())) {
                note(payment, "REPEAT", "The network sent a confirmation it had already sent. Ignored.");
                return Applied.DUPLICATE;
            }
            payment.rememberProviderRef(result.providerRef());

            Applied outcome;
            PaymentStatus now = payment.getStatus();
            if (paid && result.amount() != payment.getAmount()) {
                outcome = Applied.NEEDS_REVIEW;
                note(payment, "REVIEW", "The network reports " + kwacha(result.amount()) + " paid, but "
                        + kwacha(payment.getAmount()) + " was requested. Nothing was recorded.");
            } else if (paid && (now.isOpen() || now == PaymentStatus.EXPIRED)) {
                succeed(payment, now == PaymentStatus.EXPIRED);
                outcome = Applied.APPLIED;
            } else if (!paid && (now.isOpen() || now == PaymentStatus.EXPIRED)) {
                String reason = result.reason() == null ? "The customer did not pay." : result.reason();
                payment.moveTo(PaymentStatus.FAILED, reason);
                note(payment, "FAILED", reason);
                outcome = Applied.APPLIED;
            } else if ((paid && now == PaymentStatus.SUCCEEDED) || (!paid && now == PaymentStatus.FAILED)) {
                // Second defence: a different message saying what we already know.
                outcome = Applied.ALREADY_FINAL;
                note(payment, "REPEAT", "The network confirmed again what was already recorded. Ignored.");
            } else {
                outcome = Applied.NEEDS_REVIEW;
                note(payment, "REVIEW", "The network now says " + result.status() + " but the payment is recorded as "
                        + now + ". Nothing was changed.");
            }
            providerEvents.save(new ProviderEvent(result.eventId(), id, result.status(), result.reason(), outcome.name()));
            return outcome;
        });
    }

    /**
     * Marks the payment paid and writes the ledger entry in the same transaction:
     * both happen or neither does. The entry's reference is the payment id, so even
     * if this code somehow ran twice, the ledger would hold one entry (third defence).
     */
    private void succeed(Payment payment, boolean late) {
        long fee = payment.getAmount() * feeBasisPoints / 10_000;
        List<Line> lines = new ArrayList<>();
        lines.add(Line.debit(SystemAccounts.MOMO_FLOAT, payment.getAmount()));
        lines.add(Line.credit(SystemAccounts.MERCHANT_PAYABLE, payment.getAmount() - fee));
        if (fee > 0) {
            lines.add(Line.credit(SystemAccounts.FEE_REVENUE, fee));
        }
        ledger.post("payment:" + payment.getId(), "Payment " + payment.getReference() + " from " + payment.getPayer(), lines);
        payment.moveTo(PaymentStatus.SUCCEEDED, null);
        note(payment, "SUCCEEDED", (late ? "The customer paid after the payment had expired. " : "The customer paid. ")
                + kwacha(payment.getAmount()) + " recorded in the ledger, fee " + kwacha(fee) + ".");
    }

    // --------------------------------------------------------- background check

    /**
     * Asks the network about payments that have gone quiet, and expires the ones
     * the customer never answered.
     *
     * @param everything true to check every open payment now, however recent
     * @return how many payments changed
     */
    public int checkOpen(boolean everything) {
        Instant before = everything ? Instant.now().plusSeconds(1) : Instant.now().minus(checkAfter);
        List<UUID> ids = payments.idsNeedingACheck(List.of(PaymentStatus.CREATED, PaymentStatus.PENDING), before);
        int changed = 0;
        for (UUID id : ids) {
            Optional<ProviderCollection> known;
            try {
                known = provider.find(id.toString());
            } catch (ProviderUnreachableException stillDown) {
                continue; // try again on the next run
            }
            if (known.isPresent() && !ProviderCollection.PENDING.equals(known.get().status())) {
                ProviderCollection found = known.get();
                // Same event id the network itself would use, so a late webhook is recognised as a repeat.
                Applied applied = apply(new ProviderResult(found.providerRef() + ":" + found.status(), id.toString(),
                        found.providerRef(), found.status(), found.reason(), found.amount()));
                if (applied == Applied.APPLIED) {
                    changed++;
                }
            } else if (settleQuietPayment(id, known)) {
                changed++;
            }
        }
        return changed;
    }

    private boolean settleQuietPayment(UUID id, Optional<ProviderCollection> known) {
        return Boolean.TRUE.equals(transaction.execute(status -> {
            Payment payment = payments.lockById(id).orElseThrow();
            if (!payment.getStatus().isOpen()) {
                return false;
            }
            boolean expired = Instant.now().isAfter(payment.getExpiresAt());
            if (known.isPresent()) {
                payment.rememberProviderRef(known.get().providerRef());
                if (expired) {
                    payment.moveTo(PaymentStatus.EXPIRED, "The customer did not approve in time.");
                    note(payment, "EXPIRED", "No answer from the customer in time. If they pay later, it will still be recorded.");
                    return true;
                }
                if (payment.getStatus() == PaymentStatus.CREATED) {
                    payment.moveTo(PaymentStatus.PENDING, null);
                    note(payment, "SENT", "The network confirms it has the request. Waiting for the customer.");
                    return true;
                }
                return false;
            }
            if (expired) {
                payment.moveTo(PaymentStatus.FAILED, "The request never reached the mobile money network.");
                note(payment, "FAILED", "The network has no record of this payment. The customer was not asked to pay.");
                return true;
            }
            return false;
        }));
    }

    // ------------------------------------------------------------------ reading

    public PaymentView get(UUID id) {
        return transaction.execute(status -> {
            Payment payment = payments.findById(id)
                    .orElseThrow(() -> PaymentException.notFound("There is no payment " + id + "."));
            return PaymentView.of(payment, events.findByPaymentIdOrderById(id));
        });
    }

    public List<PaymentView> recent() {
        return transaction.execute(status -> payments.findTop50ByOrderByCreatedAtDesc().stream()
                .map(payment -> PaymentView.of(payment, events.findByPaymentIdOrderById(payment.getId())))
                .toList());
    }

    // ------------------------------------------------------------------ helpers

    private void note(Payment payment, String kind, String detail) {
        events.save(new PaymentEvent(payment.getId(), kind, detail));
    }

    private static String normalisePayer(String payer) {
        String digits = payer == null ? "" : payer.replaceAll("[\\s-]", "");
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile(PAYER_PATTERN).matcher(digits);
        if (!matcher.matches()) {
            throw PaymentException.invalid("Enter a Zambian mobile number, such as 0977123456.");
        }
        return "260" + matcher.group(1);
    }

    static String kwacha(long ngwee) {
        return String.format("K%,d.%02d", ngwee / 100, ngwee % 100);
    }
}
