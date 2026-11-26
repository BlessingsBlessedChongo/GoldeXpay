package app.goldexpay.payments;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ProviderEventRepository extends JpaRepository<ProviderEvent, Long> {

    boolean existsByEventId(String eventId);
}
