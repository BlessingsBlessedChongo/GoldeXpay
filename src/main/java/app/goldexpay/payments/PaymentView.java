package app.goldexpay.payments;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** A payment as the outside world sees it, with its story. */
public record PaymentView(UUID id, String reference, String payer, long amount, String currency, String description,
                          PaymentStatus status, String providerRef, String failureReason, Instant createdAt,
                          Instant updatedAt, Instant expiresAt, List<Event> events) {

    public record Event(Instant at, String kind, String detail) {
    }

    static PaymentView of(Payment payment, List<PaymentEvent> events) {
        return new PaymentView(payment.getId(), payment.getReference(), payment.getPayer(), payment.getAmount(),
                payment.getCurrency(), payment.getDescription(), payment.getStatus(), payment.getProviderRef(),
                payment.getFailureReason(), payment.getCreatedAt(), payment.getUpdatedAt(), payment.getExpiresAt(),
                events.stream().map(event -> new Event(event.getAt(), event.getKind(), event.getDetail())).toList());
    }
}
