package app.goldexpay.payments;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** A confirmation from the network, kept so that a repeat of it can be recognised. */
@Entity
@Table(name = "provider_event")
public class ProviderEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "event_id", nullable = false, unique = true, updatable = false)
    private String eventId;

    @Column(name = "payment_id", nullable = false, updatable = false)
    private UUID paymentId;

    @Column(nullable = false, updatable = false)
    private String status;

    @Column(updatable = false)
    private String reason;

    @Column(nullable = false, updatable = false)
    private String outcome;

    @Column(name = "received_at", nullable = false, updatable = false)
    private Instant receivedAt;

    protected ProviderEvent() {
        // for JPA
    }

    ProviderEvent(String eventId, UUID paymentId, String status, String reason, String outcome) {
        this.eventId = eventId;
        this.paymentId = paymentId;
        this.status = status;
        this.reason = reason;
        this.outcome = outcome;
        this.receivedAt = Instant.now();
    }

    public String getEventId() { return eventId; }
    public String getOutcome() { return outcome; }
}
