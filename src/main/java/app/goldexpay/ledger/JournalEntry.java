package app.goldexpay.ledger;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/** One event in the books, made of two or more postings that balance. */
@Entity
@Table(name = "journal_entry")
public class JournalEntry {

    @Id
    private UUID id;

    @Column(nullable = false, unique = true, updatable = false)
    private String reference;

    @Column(nullable = false, updatable = false)
    private String description;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @OneToMany(mappedBy = "entry", cascade = CascadeType.PERSIST)
    @OrderBy("id")
    private List<Posting> postings = new ArrayList<>();

    protected JournalEntry() {
        // for JPA
    }

    JournalEntry(String reference, String description) {
        this.id = UUID.randomUUID();
        this.reference = reference;
        this.description = description;
        this.createdAt = Instant.now();
    }

    void add(Account account, Direction direction, long amount) {
        postings.add(new Posting(this, account, direction, amount));
    }

    public UUID getId() { return id; }
    public String getReference() { return reference; }
    public String getDescription() { return description; }
    public Instant getCreatedAt() { return createdAt; }
    public List<Posting> getPostings() { return Collections.unmodifiableList(postings); }
}
