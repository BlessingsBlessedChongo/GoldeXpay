package app.goldexpay.payments;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PaymentRepository extends JpaRepository<Payment, UUID> {

    Optional<Payment> findByIdempotencyKey(String idempotencyKey);

    /**
     * Reads the payment and holds its row until the transaction ends (SELECT ... FOR UPDATE).
     * Two confirmations for the same payment therefore queue up and are handled one after the other.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Payment p where p.id = :id")
    Optional<Payment> lockById(@Param("id") UUID id);

    @Query("select p.id from Payment p where p.status in :statuses and p.updatedAt < :before order by p.createdAt")
    List<UUID> idsNeedingACheck(@Param("statuses") Collection<PaymentStatus> statuses, @Param("before") Instant before);

    List<Payment> findTop50ByOrderByCreatedAtDesc();
}
