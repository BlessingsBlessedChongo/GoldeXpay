package app.goldexpay.ledger;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PostingRepository extends JpaRepository<Posting, Long> {

    /** Everything ever posted to one account on one side, in minor units. */
    @Query("select coalesce(sum(p.amount), 0) from Posting p where p.account.id = :accountId and p.direction = :direction")
    long totalFor(@Param("accountId") UUID accountId, @Param("direction") Direction direction);

    /** Everything ever posted on one side across the whole ledger, in minor units. */
    @Query("select coalesce(sum(p.amount), 0) from Posting p where p.direction = :direction")
    long total(@Param("direction") Direction direction);
}
