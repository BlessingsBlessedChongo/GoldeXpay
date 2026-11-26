package app.goldexpay.ledger;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/** One side of a journal entry: an amount debited or credited to one account. */
@Entity
@Table(name = "posting")
public class Posting {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "entry_id", nullable = false, updatable = false)
    private JournalEntry entry;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "account_id", nullable = false, updatable = false)
    private Account account;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false)
    private Direction direction;

    /** In minor units: 150000 is K1,500.00. */
    @Column(nullable = false, updatable = false)
    private long amount;

    protected Posting() {
        // for JPA
    }

    Posting(JournalEntry entry, Account account, Direction direction, long amount) {
        this.entry = entry;
        this.account = account;
        this.direction = direction;
        this.amount = amount;
    }

    public Long getId() { return id; }
    public Account getAccount() { return account; }
    public Direction getDirection() { return direction; }
    public long getAmount() { return amount; }
}
