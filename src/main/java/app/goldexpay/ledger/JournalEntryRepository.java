package app.goldexpay.ledger;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface JournalEntryRepository extends JpaRepository<JournalEntry, UUID> {

    @Query("select e from JournalEntry e left join fetch e.postings p left join fetch p.account where e.reference = :reference")
    Optional<JournalEntry> findByReference(@Param("reference") String reference);

    @Query("select e from JournalEntry e left join fetch e.postings p left join fetch p.account where e.id = :id")
    Optional<JournalEntry> findWithPostings(@Param("id") UUID id);
}
