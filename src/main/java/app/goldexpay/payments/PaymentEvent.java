package app.goldexpay.payments;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** One line in a payment's story, in plain words. */
@Entity
@Table(name = "payment_event")
public class PaymentEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "payment_id", nullable = false, updatable = false)
    private UUID paymentId;

    @Column(nullable = false, updatable = false)
    private Instant at;

    @Column(nullable = false, updatable = false)
    private String kind;

    @Column(nullable = false, updatable = false)
    private String detail;

    protected PaymentEvent() {
        // for JPA
    }

    PaymentEvent(UUID paymentId, String kind, String detail) {
        this.paymentId = paymentId;
        this.at = Instant.now();
        this.kind = kind;
        this.detail = detail;
    }

    public Long getId() { return id; }
    public UUID getPaymentId() { return paymentId; }
    public Instant getAt() { return at; }
    public String getKind() { return kind; }
    public String getDetail() { return detail; }
}
